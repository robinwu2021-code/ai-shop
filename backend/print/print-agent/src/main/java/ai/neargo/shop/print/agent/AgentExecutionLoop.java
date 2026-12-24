package ai.neargo.shop.print.agent;

import ai.neargo.shop.print.agent.AgentModels.*;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintProtocolDtos.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * 代理主循环（Pocket《05-打印模块需求与设计》10.3，决定 P1–P3）：心跳（兼续租、带回探测观测）→ 回报结果 → 处理本地未了投递 →
 * 处理取消 → 领取（即受理）→ 执行前 {@code GET /attempts/{no}} 确认。
 */
public final class AgentExecutionLoop implements AutoCloseable {
    private final AgentHttpClient client;
    private final LocalDispatchStore store;
    private final DesktopPrintExecutor executor;
    private final long session;
    private final List<String> printerNos;
    private final List<DiscoveredPrinter> discovery;
    private final AgentJson json = new AgentJson();
    private final ExecutorService spool = Executors.newSingleThreadExecutor();
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();
    /** 上次心跳要求探测、本次心跳带回的观测。 */
    private final List<PrinterObservation> observations = new ArrayList<>();

    public AgentExecutionLoop(
            AgentHttpClient c,
            LocalDispatchStore s,
            DesktopPrintExecutor e,
            long session,
            List<String> printers,
            List<DiscoveredPrinter> discovery) {
        client = c;
        store = s;
        executor = e;
        this.session = session;
        printerNos = List.copyOf(printers);
        this.discovery = List.copyOf(discovery);
    }

    private String id() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private LocalEvent event(String attemptNo, QueueObservation observation) {
        return new LocalEvent(
                "AE" + id(),
                attemptNo,
                store.nextSequence(attemptNo),
                observation.status(),
                observation.evidenceLevel(),
                observation.evidence(),
                Instant.now(),
                null);
    }

    private QueueObservation terminal(ObservedPrintStatus status, String reason) {
        var details = new LinkedHashMap<String, Object>();
        details.put("queueTerminated", true);
        details.put("partialOutput", false);
        if (reason != null) details.put("reason", reason);
        return new QueueObservation(status, null, true, false, PrintEvidenceLevel.NONE, json.freeze(details));
    }

    public void tick(PrintWorkerBudget budget) {
        var sent = List.copyOf(observations);
        var heartbeat =
                client.heartbeat(
                        new DeviceHeartbeatReq(session, sent, store.unresolved(100).size(), discovery));
        if (heartbeat.revoked()) throw new IllegalStateException("AGENT_REVOKED");
        observations.removeAll(sent);
        // 续租并入心跳：服务端顺延的租约记到本地
        for (var grant : heartbeat.leases())
            store.find(grant.attemptNo())
                    .ifPresent(d -> store.applyLease(d.attemptNo(), d.revision(), grant.leaseUntil()));
        for (var probe : heartbeat.probes()) observations.add(probe(probe));
        flushEvents();
        for (var attemptNo : heartbeat.cancelAttemptNos()) cancel(attemptNo);
        for (var d : store.unresolved(Math.min(100, budget.maxItems()))) {
            if (inFlight.contains(d.attemptNo())) continue;
            if (d.status() == ObservedPrintStatus.RECEIVED && d.leaseUntil().isAfter(Instant.now()))
                execute(d);
            else if (d.submittingAt() != null && d.status() != ObservedPrintStatus.UNKNOWN) {
                var observed = executor.query(d);
                store.recordObservationAndAppendEvent(d.attemptNo(), observed, event(d.attemptNo(), observed));
            } else if (d.submittingAt() == null && !d.leaseUntil().isAfter(Instant.now())) {
                var o = terminal(ObservedPrintStatus.NOT_ACCEPTED, null);
                store.recordObservationAndAppendEvent(d.attemptNo(), o, event(d.attemptNo(), o));
            }
        }
        flushEvents();
        drain(Instant.now().plus(budget.timeBudget()));
    }

    /** 逐台领、打、回报，有票就接着领，直到都领空或到时间。分台领取：一台卡着不影响别台。 */
    private void drain(Instant end) {
        var ready = new ArrayList<>(printerNos);
        while (!ready.isEmpty() && Instant.now().isBefore(end)) {
            var running = new ArrayList<Future<?>>();
            ready.removeIf(printerNo -> !claim(printerNo, running));
            for (var task : running) await(task, end);
            flushEvents();
        }
    }

    /** 领到一张没见过的票并交给打印线程才算有进展；已经收过的不再打，由未了投递那一段处理。 */
    private boolean claim(String printerNo, List<Future<?>> running) {
        int before = running.size();
        for (var a : client.claim(new DeviceClaimReq(session, List.of(printerNo), 1, 0)).attempts()) {
            if (!a.executeBefore().isAfter(Instant.now())
                    || a.cancelRequested()
                    || store.find(a.attemptNo()).isPresent()) continue;
            store.receiveAndCommit(a);
            running.add(execute(store.find(a.attemptNo()).orElseThrow()));
        }
        return running.size() > before;
    }

    private static void await(Future<?> task, Instant end) {
        try {
            task.get(Math.max(1, Duration.between(Instant.now(), end).toMillis()), TimeUnit.MILLISECONDS);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException unfinished) {
            // 没打完的留在本地未了投递里，下一轮接着处理
        }
    }

    /** 探测：本机打印队列里有这个队列名即在线；观测带同一连接版本，下次心跳回报。 */
    private PrinterObservation probe(ProbeTarget target) {
        var config = json.tree(target.connection().canonicalJson());
        String name =
                config.has("queueName")
                        ? config.path("queueName").asText()
                        : config.path("config").path("queueName").asText();
        boolean online =
                Arrays.stream(javax.print.PrintServiceLookup.lookupPrintServices(null, null))
                        .anyMatch(p -> p.getName().equals(name));
        return new PrinterObservation(
                target.printerNo(),
                target.connectionRevision(),
                Instant.now(),
                online ? PrinterHealthStatus.ONLINE : PrinterHealthStatus.OFFLINE,
                json.freeze(Map.of()));
    }

    /**
     * 取消：提交前停下并记 CANCELLED；已提交的不撤（UNKNOWN 由服务端兜底）。本地从没收到过的投递一定没打，直接记 CANCELLED（事件号按投递号定，重复心跳不重复记）。
     */
    private void cancel(String attemptNo) {
        if (inFlight.contains(attemptNo)) return;
        var found = store.find(attemptNo);
        var cancelled = terminal(ObservedPrintStatus.CANCELLED, "CANCEL_REQUESTED");
        if (found.isEmpty()) {
            store.appendEvent(
                    new LocalEvent(
                            "CN" + attemptNo,
                            attemptNo,
                            store.nextSequence(attemptNo),
                            cancelled.status(),
                            cancelled.evidenceLevel(),
                            cancelled.evidence(),
                            Instant.now(),
                            null));
            return;
        }
        var d = found.get();
        store.cancelBeforeSubmittingAndAppendEvent(d.attemptNo(), d.revision(), event(d.attemptNo(), cancelled));
    }

    private Future<?> execute(LocalDispatch d) {
        if (!inFlight.add(d.attemptNo())) return CompletableFuture.completedFuture(null);
        return spool.submit(
                () -> {
                    try {
                        executeAccepted(d);
                    } finally {
                        inFlight.remove(d.attemptNo());
                    }
                });
    }

    /** 执行前向服务端确认：仍由本代理持有、会话当前、未请求取消才提交到本机队列。 */
    public void executeAccepted(LocalDispatch d) {
        var server = client.getAttempt(d.attemptNo());
        if (!server.executable() || server.cancelRequested()) return;
        var current = store.find(d.attemptNo()).orElseThrow();
        store.applyLease(current.attemptNo(), current.revision(), server.attempt().leaseUntil());
        current = store.find(d.attemptNo()).orElseThrow();
        var submitting =
                new QueueObservation(
                        ObservedPrintStatus.SUBMITTING,
                        null,
                        false,
                        false,
                        PrintEvidenceLevel.NONE,
                        json.freeze(Map.of("queueTerminated", false, "partialOutput", false)));
        store.markSubmittingAndAppendEvent(
                current.attemptNo(), current.revision(), event(current.attemptNo(), submitting));
        var durable = store.find(d.attemptNo()).orElseThrow();
        var observation = executor.submit(durable);
        store.recordObservationAndAppendEvent(
                durable.attemptNo(), observation, event(durable.attemptNo(), observation));
    }

    /** 结果逐条按当前会话回报；ACK / DUPLICATE 记已回报，其余留着下次再报。 */
    private void flushEvents() {
        var accepted = new HashSet<String>();
        for (var e : store.pendingEvents(100)) {
            var ack =
                    client.reportResult(
                            e.attemptNo(),
                            new DeviceResultReq(
                                    session,
                                    e.eventNo(),
                                    e.sequence(),
                                    e.status(),
                                    e.evidenceLevel(),
                                    null,
                                    e.occurredAt(),
                                    e.evidence()));
            if (Set.of("ACK", "DUPLICATE").contains(ack.status())) accepted.add(e.eventNo());
        }
        if (!accepted.isEmpty()) store.markEventsAcknowledged(accepted);
    }

    @Override
    public void close() {
        spool.shutdownNow();
    }
}

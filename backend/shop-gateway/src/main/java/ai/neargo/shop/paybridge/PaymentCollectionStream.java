package ai.neargo.shop.paybridge;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizIdentityResolver;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.observability.MdcTasks;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.CustomizableThreadFactory;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import javax.sql.DataSource;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 商户 App 实时收款播报：按「门店 + 主体」直接读收款回执 payment_collection_receipt，游标是回执的 created_at
 * （TDD-收款播报与站内信拆分）。站内信是另一件事，由 {@link PaymentCollectionProjection} 经通知模块发。
 * Bounded independent writers isolate slow sockets.
 */
public final class PaymentCollectionStream implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(PaymentCollectionStream.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcTemplate jdbc;
    private final PaymentCollectionProperties properties;
    private final PaymentCollectionSpeech speech;
    private final PaymentCollectionSecurity security;
    private final BizIdentityResolver identities;
    private final TokenStore tokens;
    private final PaymentCollectionProjection projection;
    private final Clock clock;
    private final Supplier<SseEmitter> emitters;
    private final Set<Connection> connections = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(
                    new CustomizableThreadFactory("payment-sse-"));

    public PaymentCollectionStream(
            DataSource ds,
            PaymentCollectionProperties properties,
            PaymentCollectionSecurity security,
            BizIdentityResolver identities,
            TokenStore tokens,
            PaymentCollectionProjection projection,
            Clock clock) {
        this(
                ds,
                properties,
                security,
                identities,
                tokens,
                projection,
                clock,
                () -> new SseEmitter(0L));
    }

    public PaymentCollectionStream(
            DataSource ds,
            PaymentCollectionProperties properties,
            PaymentCollectionSecurity security,
            BizIdentityResolver identities,
            TokenStore tokens,
            PaymentCollectionProjection projection,
            Clock clock,
            Supplier<SseEmitter> emitters) {
        jdbc = new JdbcTemplate(ds);
        this.properties = properties;
        this.speech = new PaymentCollectionSpeech(properties.getSpeech());
        this.security = security;
        this.identities = identities;
        this.tokens = tokens;
        this.projection = projection;
        this.clock = clock;
        this.emitters = emitters;
        scheduler.scheduleWithFixedDelay(
                this::tick, properties.getPollMs(), properties.getPollMs(), TimeUnit.MILLISECONDS);
    }

    public SseEmitter open(LoginUser user, BizContext ctx, String bearer, String lastId) {
        return open(user, ctx, bearer, lastId, () -> true, () -> {});
    }

    public SseEmitter open(
            LoginUser user,
            BizContext ctx,
            String bearer,
            String lastId,
            BooleanSupplier committed,
            Runnable abortHttp) {
        String store = ctx.currentStoreNo(), entity = ctx.merchantNo();
        if (!ctx.hasStoreAccess(store) || !ctx.can(BizPerms.PAY_ORDER_VIEW))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String scope = PaymentCollectionProjection.scope(user, entity, store);
        long serverNow = clock.millis();
        long tip = tip(entity, store);
        long start;
        try {
            start = lastId == null ? tip : security.sequence(lastId, scope);
        } catch (ResponseStatusException invalid) {
            if (invalid.getStatusCode() != HttpStatus.CONFLICT) throw invalid;
            return reset();
        }
        if (start < 0 || start > tip) return reset();
        SseEmitter emitter = emitters.get();
        Connection c =
                new Connection(
                        emitter, user, bearer, entity, store, scope, start, tip, committed,
                        abortHttp);
        emitter.onCompletion(c::dispose);
        emitter.onTimeout(c::dispose);
        emitter.onError(error -> {
            log.info("payment SSE transport error connection={} cause={}", c.writer.threadId(),
                    error.getClass().getSimpleName());
            c.dispose();
        });
        c.enqueue(
                new Frame(
                        "ready",
                        Map.of(
                                "schemaVersion",
                                1,
                                "serverNow",
                                serverNow,
                                "storeNo",
                                store,
                                "resume",
                                lastId == null ? "live" : "replay"),
                        security.cursor(scope, start),
                        false));
        connections.add(c);
        c.writer.start();
        return emitter;
    }

    private SseEmitter reset() {
        SseEmitter emitter = emitters.get();
        // Before Spring initializes this emitter, this single bounded control frame is buffered.
        try {
            emitter.send(
                    SseEmitter.event().name("resync_required").data(Map.of("schemaVersion", 1)));
            emitter.complete();
        } catch (IOException disconnected) {
            emitter.completeWithError(disconnected);
        }
        return emitter;
    }

    /** 该门店（同主体）最新一条回执的时刻；没有回执为 0 */
    private long tip(String entity, String store) {
        Long max = jdbc.queryForObject(
                "SELECT MAX(created_at) FROM payment_collection_receipt WHERE store_no=? AND entity_no=?",
                Long.class, store, entity);
        return max == null ? 0 : max;
    }

    private void tick() {
        try {
            var stores = new HashMap<List<String>, List<Connection>>();
            for (Connection c : connections) {
                if (c.withinWriteDeadline() && !c.closing.get() && c.authorized())
                    stores.computeIfAbsent(List.of(c.entity, c.store), ignored -> new ArrayList<>()).add(c);
            }
            for (var entry : stores.entrySet()) {
                long after = entry.getValue().stream().mapToLong(c -> c.sequence).min().orElse(0);
                // >=：同一毫秒的回执靠「时间 + 回执号」在连接内去重，不会漏
                // 逐列 getString：payload 是 TEXT，部分驱动按 queryForList 会给 Clob
                List<Map<String, Object>> rows =
                        jdbc.query(
                                "SELECT receipt_no,event_id,pay_order_no,store_no,payload,created_at"
                                        + " FROM payment_collection_receipt WHERE entity_no=? AND store_no=?"
                                        + " AND created_at>=? ORDER BY created_at,receipt_no LIMIT 100",
                                (rs, i) -> Map.of(
                                        "receipt_no", rs.getString("receipt_no"),
                                        "event_id", rs.getString("event_id"),
                                        "pay_order_no", rs.getString("pay_order_no"),
                                        "store_no", rs.getString("store_no"),
                                        "payload", rs.getString("payload"),
                                        "created_at", rs.getLong("created_at")),
                                entry.getKey().get(0),
                                entry.getKey().get(1),
                                after);
                for (Connection c : entry.getValue()) c.deliver(rows);
            }
        } catch (RuntimeException unavailable) {
            // This single task boundary fails streams closed; reconnect recovers committed facts.
            log.warn(
                    "payment SSE storage/authorization unavailable: {}",
                    unavailable.getClass().getSimpleName());
            for (Connection c : connections) c.abort(unavailable);
        }
    }

    /** 仅使用已确认的工具代码。蓝新等聚合渠道和立牌等入口不能确定付款工具。 */
    static String methodLabel(String method, String channel) {
        return switch (method == null ? "" : method.strip().toUpperCase(java.util.Locale.ROOT)) {
            case "CARD_WEB", "CARD", "CREDIT", "CREDIT_CARD", "CARD_ONETIME", "CREDIT_ONCE" -> "信用卡";
            case "LINEPAY", "LINE_PAY" -> "LINE Pay";
            case "APPLE_PAY" -> "Apple Pay";
            case "GOOGLE_PAY" -> "Google Pay";
            case "SAMSUNG_PAY" -> "Samsung Pay";
            case "JKO_WALLET" -> "街口支付";
            case "TWQR" -> "TWQR";
            case "ICASH_PAY" -> "icash Pay";
            case "PI_WALLET" -> "Pi 拍錢包";
            case "PAYBY" -> "PayBy";
            case "WECHAT_PAY" -> "微信支付";
            case "ALIPAY" -> "支付寶";
            case "", "WALLET" -> "LINEPAY".equals(channel) || "LINE_PAY".equals(channel) ? "LINE Pay" : null;
            default -> null;
        };
    }

    private record Frame(String name, Object data, String id, boolean completeAfter) {}

    /** Diagnostic frames share the real writer but have neither a payment cursor nor financial side effects. */
    public int diagnostic(PaymentCollectionDiagnosticProperties target, String runId, long sequence, long sentAt) {
        if (!properties.isEnabled() || !properties.acceptedEnvironments().contains("SANDBOX"))
            throw new IllegalStateException("SSE diagnostics require SANDBOX collections");
        int queued = 0;
        for (Connection c : connections) {
            if (!target.userNo().equals(c.user.userNo()) || !target.entityNo().equals(c.entity)
                    || !target.storeNo().equals(c.store) || c.closing.get()
                    || !c.withinWriteDeadline() || !c.authorized()) continue;
            if (c.enqueue(new Frame("diagnostic.ping", Map.of(
                    "schemaVersion", 1, "diagnostic", true, "runId", runId,
                    "sequence", sequence, "sentAt", sentAt,
                    "storeNo", c.store, "entityNo", c.entity), null, false))) queued++;
        }
        return queued;
    }

    private final class Connection {
        final SseEmitter emitter;
        final LoginUser user;
        final String bearer, entity, store, scope;
        final long replayTip;
        final BooleanSupplier committed;
        final Runnable abortHttp;
        final AtomicBoolean closed = new AtomicBoolean();
        final AtomicBoolean closing = new AtomicBoolean();
        final ArrayBlockingQueue<Frame> pending =
                new ArrayBlockingQueue<>(properties.getSendQueueCapacity());
        final Thread writer;
        volatile long writingSince;
        long sequence, lastHeartbeat = clock.millis();
        /** 已推到的最后一条回执号（与 sequence 同一毫秒时用来去重）；从游标续传时为空 */
        String lastReceipt;

        Connection(
                SseEmitter emitter,
                LoginUser user,
                String bearer,
                String entity,
                String store,
                String scope,
                long sequence,
                long replayTip,
                BooleanSupplier committed,
                Runnable abortHttp) {
            this.emitter = emitter;
            this.user = user;
            this.bearer = bearer;
            this.entity = entity;
            this.store = store;
            this.scope = scope;
            this.sequence = sequence;
            this.replayTip = replayTip;
            this.committed = committed;
            this.abortHttp = abortHttp;
            writer = Thread.ofVirtual().name("payment-sse-writer").unstarted(MdcTasks.wrap(this::write));
        }

        boolean enqueue(Frame frame) {
            if (closed.get()) return false;
            if (pending.offer(frame)) return true;
            abort(new IOException("payment SSE send queue full"));
            return false;
        }

        boolean withinWriteDeadline() {
            if (closed.get()) return false;
            long started = writingSince;
            if (started != 0
                    && System.nanoTime() - started
                            > TimeUnit.MILLISECONDS.toNanos(properties.getWriteTimeoutMs())) {
                abort(new IOException("payment SSE write deadline exceeded"));
                return false;
            }
            return true;
        }

        boolean authorized() {
            var session = tokens.get(bearer);
            var ctx =
                    session.isEmpty()
                            ? BizContext.NONE
                            : identities.resolveStrict(session.get().user(), store);
            if (session.isPresent()
                    && session.get().user().equals(user)
                    && entity.equals(ctx.merchantNo())
                    && ctx.hasStoreAccess(store)
                    && ctx.withStore(store).can(BizPerms.PAY_ORDER_VIEW)) return true;
            finish("access_revoked");
            return false;
        }

        void finish(String name) {
            if (closing.compareAndSet(false, true)) {
                pending.clear();
                enqueue(new Frame(name, Map.of("schemaVersion", 1), null, true));
            }
        }

        void deliver(List<Map<String, Object>> rows) {
            if (closed.get() || closing.get()) return;
            int budget = Math.max(0, pending.remainingCapacity() - 1);
            for (var row : rows) {
                long seq = ((Number) row.get("created_at")).longValue();
                String receipt = (String) row.get("receipt_no");
                if (seq < sequence
                        || seq == sequence && (lastReceipt == null || receipt.compareTo(lastReceipt) <= 0))
                    continue;
                if (budget-- <= 0) break;
                JsonNode fact = JSON.readTree((String) row.get("payload"));
                Map<String, Object> data = new java.util.LinkedHashMap<>();
                data.put("schemaVersion", 1);
                data.put("eventId", row.get("event_id"));
                data.put("receiptNo", receipt);
                data.put("payOrderNo", row.get("pay_order_no"));
                data.put("storeNo", row.get("store_no"));
                data.put("paidAt", fact.path("succeededAt").asLong());
                data.put("amountMinor", fact.path("paidMinor").asLong());
                data.put("currency", fact.path("currency").asString());
                data.put("delivery", seq <= replayTip ? "replay" : "live");
                // 播报文案在服务端配置（market + currency），没有对应项就不带，App 不播
                String method = methodLabel(
                        fact.path("paymentMethod").asString(null), fact.path("payChannel").asString(null));
                if (method != null) data.put("methodLabel", method);
                var spoken = speech.forPayment(
                        fact.path("market").asString(null), fact.path("currency").asString(null),
                        fact.path("paidMinor").asLong());
                if (spoken != null) data.put("speech", spoken);
                enqueue(new Frame("payment.succeeded", data, security.cursor(scope, seq), false));
                if (closed.get()) return;
                sequence = seq;
                lastReceipt = receipt;
            }
            if (clock.millis() - lastHeartbeat >= properties.getHeartbeatMs()) {
                enqueue(new Frame(null, null, null, false));
                lastHeartbeat = clock.millis();
            }
        }

        void write() {
            boolean initial = true;
            try {
                while (!closed.get()) {
                    Frame frame = pending.take();
                    if (closing.get() && !frame.completeAfter()) continue;
                    writingSince = System.nanoTime();
                    // Only ready may use Spring's pre-initialization buffer. Every later frame
                    // waits
                    // for the initial flush and stays within this connection's bounded queue.
                    while (!initial && !committed.getAsBoolean() && !closed.get()) {
                        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
                        if (Thread.currentThread().isInterrupted())
                            throw new InterruptedException();
                    }
                    if (closed.get()) break;
                    var builder =
                            frame.name() == null
                                    ? SseEmitter.event().comment("heartbeat")
                                    : SseEmitter.event().name(frame.name()).data(frame.data());
                    if (frame.id() != null) builder.id(frame.id());
                    emitter.send(builder);
                    if ("diagnostic.ping".equals(frame.name()) && frame.data() instanceof Map<?, ?> sample)
                        log.info("payment SSE diagnostic sent run={} seq={} connection={}",
                                sample.get("runId"), sample.get("sequence"), writer.threadId());
                    initial = false;
                    if (frame.completeAfter()) {
                        emitter.complete();
                        writingSince = 0;
                        break;
                    }
                    writingSince = 0;
                }
            } catch (IOException | IllegalStateException disconnected) {
                abort(disconnected);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            } finally {
                dispose();
            }
        }

        void dispose() {
            if (stop()) log.info("payment SSE completed connection={}", writer.threadId());
        }

        boolean stop() {
            if (!closed.compareAndSet(false, true)) return false;
            connections.remove(this);
            pending.clear();
            writer.interrupt();
            return true;
        }

        void abort(Throwable reason) {
            if (!stop()) return;
            log.info("payment SSE disconnected connection={} cause={}", writer.threadId(),
                    reason.getClass().getSimpleName());
            // Spring completion takes its send lock too. It must never run on the shared poller.
            Thread.ofVirtual()
                    .name("payment-sse-abort")
                    .start(
                            MdcTasks.wrap(() -> {
                                try {
                                    abortHttp.run();
                                } catch (IllegalStateException alreadyClosed) {
                                    /* HTTP async context has completed. */
                                } finally {
                                    try {
                                        emitter.completeWithError(reason);
                                    } catch (IllegalStateException alreadyCompleting) {
                                        // stop() has closed this connection. The HTTP abort may
                                        // already have moved the servlet async state to COMPLETING.
                                    }
                                }
                            }));
        }
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
        for (Connection c : connections) c.abort(new IOException("payment SSE service closed"));
    }
}

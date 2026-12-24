package ai.neargo.shop.print.agent;

import static org.junit.jupiter.api.Assertions.*;

import ai.neargo.shop.print.agent.AgentModels.*;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintProtocolDtos.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.math.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;

class AgentDurabilityTest {
    @TempDir Path temp;
    final AgentJson json = new AgentJson();

    ClaimedAttempt dispatch() {
        return dispatch("A1", "P1");
    }

    ClaimedAttempt dispatch(String attemptNo, String printerNo) {
        var pages = List.<PrintPage>of();
        var layout =
                new PrintLayout(
                        "ROLL58_V1",
                        "NOTO_SC_V1",
                        PrintHashes.sha256("font"),
                        BigDecimal.valueOf(58),
                        pages,
                        json.freeze(pages).sha256());
        return new ClaimedAttempt(
                attemptNo,
                "J" + attemptNo.substring(1),
                printerNo,
                1,
                Instant.now().plusSeconds(120),
                Instant.now().plusSeconds(120),
                layout,
                PrintHashes.sha256("document"),
                json.freeze(Map.of("queueName", "TEST")),
                false);
    }

    LocalEvent event(ObservedPrintStatus status, long sequence) {
        return new LocalEvent(
                "E" + sequence,
                "A1",
                sequence,
                status,
                PrintEvidenceLevel.NONE,
                json.freeze(Map.of("queueTerminated", false, "partialOutput", false)),
                Instant.now(),
                null);
    }

    @Test
    void commitBeforeQueueIsDurableAndDuplicateReceiveNeverResubmits() {
        Path file = temp.resolve("agent.db");
        var store = new SqliteLocalDispatchStore(file);
        store.receiveAndCommit(dispatch());
        assertEquals(0, store.find("A1").orElseThrow().revision());
        store.markSubmittingAndAppendEvent("A1", 0, event(ObservedPrintStatus.SUBMITTING, 1));
        var reopened = new SqliteLocalDispatchStore(file);
        assertEquals(ObservedPrintStatus.SUBMITTING, reopened.find("A1").orElseThrow().status());
        assertEquals(1, reopened.pendingEvents(100).size());
        reopened.receiveAndCommit(dispatch());
        assertEquals(ObservedPrintStatus.SUBMITTING, reopened.find("A1").orElseThrow().status());
        assertThrows(
                IllegalStateException.class,
                () ->
                        reopened.markSubmittingAndAppendEvent(
                                "A1", 1, event(ObservedPrintStatus.SUBMITTING, 2)));
    }

    @Test
    void failedEventCommitRollsBackSubmittingState() {
        var store = new SqliteLocalDispatchStore(temp.resolve("rollback.db"));
        store.receiveAndCommit(dispatch());
        var obs =
                new QueueObservation(
                        ObservedPrintStatus.RECEIVED,
                        null,
                        false,
                        false,
                        PrintEvidenceLevel.NONE,
                        json.freeze(Map.of()));
        store.recordObservationAndAppendEvent("A1", obs, event(ObservedPrintStatus.RECEIVED, 1));
        long revision = store.find("A1").orElseThrow().revision();
        assertThrows(
                IllegalStateException.class,
                () ->
                        store.markSubmittingAndAppendEvent(
                                "A1", revision, event(ObservedPrintStatus.SUBMITTING, 1)));
        assertEquals(ObservedPrintStatus.RECEIVED, store.find("A1").orElseThrow().status());
    }

    @Test
    void restartAfterSubmittingOnlyQueriesNeverSubmits() {
        var store = new SqliteLocalDispatchStore(temp.resolve("restart.db"));
        store.receiveAndCommit(dispatch());
        store.markSubmittingAndAppendEvent("A1", 0, event(ObservedPrintStatus.SUBMITTING, 1));
        int[] calls = {0, 0};
        DesktopPrintExecutor executor =
                new DesktopPrintExecutor() {
                    public QueueObservation submit(LocalDispatch d) {
                        calls[0]++;
                        throw new AssertionError("MUST_NOT_RESUBMIT");
                    }

                    public QueueObservation query(LocalDispatch d) {
                        calls[1]++;
                        return new QueueObservation(
                                ObservedPrintStatus.UNKNOWN,
                                null,
                                false,
                                false,
                                PrintEvidenceLevel.NONE,
                                json.freeze(
                                        Map.of("queueTerminated", false, "partialOutput", false)));
                    }

                    public QueueObservation cancel(LocalDispatch d) {
                        throw new AssertionError();
                    }
                };
        new AgentRecoveryCoordinator(store, executor)
                .recoverOnStartup(new PrintWorkerBudget(10, Duration.ofSeconds(5), "acceptance"));
        assertArrayEquals(new int[] {0, 1}, calls);
        assertEquals(ObservedPrintStatus.UNKNOWN, store.find("A1").orElseThrow().status());
        assertEquals(2, store.pendingEvents(100).size());
    }

    @Test
    void acknowledgedEventsSurviveRestartAndSequenceNeverResets() {
        Path file = temp.resolve("sequence.db");
        var store = new SqliteLocalDispatchStore(file);
        store.receiveAndCommit(dispatch());
        store.markSubmittingAndAppendEvent("A1", 0, event(ObservedPrintStatus.SUBMITTING, 1));
        store.markEventsAcknowledged(Set.of("E1"));
        var reopened = new SqliteLocalDispatchStore(file);
        assertTrue(reopened.pendingEvents(100).isEmpty());
        assertEquals(2, reopened.nextSequence("A1"));
    }

    @Test
    void staleCancellationCannotOverwriteCommittedSubmission() throws Exception {
        var store = new SqliteLocalDispatchStore(temp.resolve("cancel-race.db"));
        store.receiveAndCommit(dispatch());
        var stale = store.find("A1").orElseThrow();
        var submitted = new java.util.concurrent.CountDownLatch(1);
        var cancelReady = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var cancel =
                    pool.submit(
                            () -> {
                                cancelReady.countDown();
                                try {
                                    submitted.await();
                                } catch (InterruptedException e) {
                                    throw new RuntimeException(e);
                                }
                                try {
                                    store.recordObservationAndAppendEvent(
                                            stale.attemptNo(),
                                            new QueueObservation(
                                                    ObservedPrintStatus.CANCELLED,
                                                    null,
                                                    true,
                                                    false,
                                                    PrintEvidenceLevel.NONE,
                                                    json.freeze(
                                                            Map.of(
                                                                    "queueTerminated",
                                                                    true,
                                                                    "partialOutput",
                                                                    false))),
                                            event(ObservedPrintStatus.CANCELLED, 2));
                                } catch (IllegalStateException rejected) {
                                }
                            });
            assertTrue(cancelReady.await(5, java.util.concurrent.TimeUnit.SECONDS));
            store.markSubmittingAndAppendEvent("A1", 0, event(ObservedPrintStatus.SUBMITTING, 1));
            submitted.countDown();
            cancel.get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(ObservedPrintStatus.SUBMITTING, store.find("A1").orElseThrow().status());
            assertTrue(
                    store.pendingEvents(10).stream()
                            .noneMatch(e -> e.status() == ObservedPrintStatus.CANCELLED));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void atomicCancellationWinsBeforeSubmittingAndLosesAfterSubmitting() {
        var store = new SqliteLocalDispatchStore(temp.resolve("atomic-cancel.db"));
        store.receiveAndCommit(dispatch());
        assertTrue(
                store.cancelBeforeSubmittingAndAppendEvent(
                        "A1", 0, event(ObservedPrintStatus.CANCELLED, 1)));
        assertThrows(
                IllegalStateException.class,
                () ->
                        store.markSubmittingAndAppendEvent(
                                "A1", 1, event(ObservedPrintStatus.SUBMITTING, 2)));
        var other = new SqliteLocalDispatchStore(temp.resolve("atomic-submit.db"));
        other.receiveAndCommit(dispatch());
        other.markSubmittingAndAppendEvent("A1", 0, event(ObservedPrintStatus.SUBMITTING, 1));
        assertFalse(
                other.cancelBeforeSubmittingAndAppendEvent(
                        "A1", 0, event(ObservedPrintStatus.CANCELLED, 2)));
        assertEquals(ObservedPrintStatus.SUBMITTING, other.find("A1").orElseThrow().status());
    }

    /** 只记调用的假客户端：心跳回复由测试给定。 */
    static final class FakeClient implements AgentHttpClient {
        DeviceHeartbeatVO heartbeat;
        final List<DeviceHeartbeatReq> heartbeats = new ArrayList<>();
        final List<DeviceResultReq> results = new ArrayList<>();

        public DeviceEnrollVO enroll(DeviceEnrollReq r) {
            throw new AssertionError();
        }

        public DeviceOpenSessionVO openSession(DeviceOpenSessionReq r) {
            throw new AssertionError();
        }

        public DeviceHeartbeatVO heartbeat(DeviceHeartbeatReq r) {
            heartbeats.add(r);
            return heartbeat;
        }

        public DeviceClaimVO claim(DeviceClaimReq r) {
            return new DeviceClaimVO(List.of());
        }

        public DeviceAttemptVO getAttempt(String attemptNo) {
            throw new AssertionError("NOT_EXPECTED");
        }

        public DeviceResultVO reportResult(String attemptNo, DeviceResultReq r) {
            results.add(r);
            return new DeviceResultVO(r.eventNo(), "ACK");
        }
    }

    @Test
    void heartbeatRenewsLocalLeaseAndCancelsBeforeSubmitting() {
        var store = new SqliteLocalDispatchStore(temp.resolve("loop.db"));
        store.receiveAndCommit(dispatch());
        var until = Instant.now().plusSeconds(600);
        var client = new FakeClient();
        client.heartbeat =
                new DeviceHeartbeatVO(
                        true, Instant.now(), false, List.of(new LeaseGrant("A1", until)), List.of(), List.of("A1"));
        try (var loop = new AgentExecutionLoop(client, store, null, 7, List.of("P1"), List.of())) {
            loop.tick(new PrintWorkerBudget(10, Duration.ofSeconds(5), "acceptance"));
        }
        var row = store.find("A1").orElseThrow();
        assertEquals(ObservedPrintStatus.CANCELLED, row.status());
        assertEquals(until, row.leaseUntil());
        // 结果按当前会话逐条回报
        assertEquals(1, client.results.size());
        assertEquals(7, client.results.get(0).sessionEpoch());
        assertEquals(ObservedPrintStatus.CANCELLED, client.results.get(0).status());
    }

    @Test
    void cancelOfNeverReceivedAttemptIsRecordedOnce() {
        var store = new SqliteLocalDispatchStore(temp.resolve("never.db"));
        var client = new FakeClient();
        client.heartbeat = new DeviceHeartbeatVO(true, Instant.now(), false, List.of(), List.of(), List.of("A9"));
        try (var loop = new AgentExecutionLoop(client, store, null, 7, List.of("P1"), List.of())) {
            var budget = new PrintWorkerBudget(10, Duration.ofSeconds(5), "acceptance");
            loop.tick(budget);
            loop.tick(budget);
        }
        // 事件号按投递号定：第二次心跳再列出也不重复记、不重复报
        assertEquals(1, client.results.size());
        assertEquals("CNA9", client.results.get(0).eventNo());
        assertEquals(ObservedPrintStatus.CANCELLED, client.results.get(0).status());
    }

    @Test
    void storeKeyedByDispatchKeyRefusesToStart() throws Exception {
        Path file = temp.resolve("outdated.db");
        try (var c = java.sql.DriverManager.getConnection("jdbc:sqlite:" + file);
                var st = c.createStatement()) {
            st.execute(
                    "CREATE TABLE local_dispatch(dispatch_key TEXT PRIMARY KEY, status TEXT,"
                            + " revision INTEGER, payload TEXT)");
        }
        var e = assertThrows(IllegalStateException.class, () -> new SqliteLocalDispatchStore(file));
        assertEquals("AGENT_STORE_SCHEMA_OUTDATED", e.getMessage());
    }

    /** 服务端按打印机排队：队头被收下才换下一张；{@code stuck} 的那台一直占着原来那张。 */
    static final class QueueServer implements AgentHttpClient {
        final Map<String, Deque<ClaimedAttempt>> queues = new TreeMap<>();
        final Set<String> stuck = new HashSet<>();
        final List<String> reported = new ArrayList<>();

        public DeviceEnrollVO enroll(DeviceEnrollReq r) {
            throw new AssertionError();
        }

        public DeviceOpenSessionVO openSession(DeviceOpenSessionReq r) {
            throw new AssertionError();
        }

        public DeviceHeartbeatVO heartbeat(DeviceHeartbeatReq r) {
            return new DeviceHeartbeatVO(true, Instant.now(), false, List.of(), List.of(), List.of());
        }

        public DeviceClaimVO claim(DeviceClaimReq r) {
            // 与服务端一致：按编号逐台看，第一台有票的就返回
            for (var no : new TreeSet<>(r.printerNos())) {
                var head = queues.getOrDefault(no, new ArrayDeque<>()).peek();
                if (head != null) return new DeviceClaimVO(List.of(head));
            }
            return new DeviceClaimVO(List.of());
        }

        public DeviceAttemptVO getAttempt(String attemptNo) {
            var at =
                    queues.values().stream()
                            .flatMap(Collection::stream)
                            .filter(a -> a.attemptNo().equals(attemptNo))
                            .findFirst()
                            .orElseThrow();
            return new DeviceAttemptVO(at, "ACCEPTED", true, false);
        }

        public DeviceResultVO reportResult(String attemptNo, DeviceResultReq r) {
            reported.add(attemptNo + ":" + r.status());
            if (r.status() == ObservedPrintStatus.ACCEPTED)
                queues.forEach(
                        (no, q) -> {
                            if (!stuck.contains(no) && !q.isEmpty() && q.peek().attemptNo().equals(attemptNo)) q.poll();
                        });
            return new DeviceResultVO(r.eventNo(), "ACK");
        }
    }

    @Test
    void oneTickPrintsTheWholeQueueOnceAndAStuckPrinterDoesNotBlockTheOthers() {
        var store = new SqliteLocalDispatchStore(temp.resolve("drain.db"));
        var server = new QueueServer();
        server.queues.put("P1", new ArrayDeque<>(List.of(dispatch("A1", "P1"), dispatch("A2", "P1"))));
        server.queues.put(
                "P2", new ArrayDeque<>(List.of(dispatch("A3", "P2"), dispatch("A4", "P2"), dispatch("A5", "P2"))));
        server.stuck.add("P1");
        var printed = Collections.synchronizedList(new ArrayList<String>());
        DesktopPrintExecutor executor =
                new DesktopPrintExecutor() {
                    public QueueObservation submit(LocalDispatch d) {
                        printed.add(d.attemptNo());
                        return new QueueObservation(
                                ObservedPrintStatus.ACCEPTED,
                                null,
                                false,
                                false,
                                PrintEvidenceLevel.NONE,
                                json.freeze(Map.of("queueTerminated", false, "partialOutput", false)));
                    }

                    public QueueObservation query(LocalDispatch d) {
                        throw new AssertionError("ACCEPTED_IS_FINAL_LOCALLY");
                    }

                    public QueueObservation cancel(LocalDispatch d) {
                        throw new AssertionError();
                    }
                };
        try (var loop = new AgentExecutionLoop(server, store, executor, 7, List.of("P1", "P2"), List.of())) {
            var budget = new PrintWorkerBudget(10, Duration.ofSeconds(5), "acceptance");
            loop.tick(budget);
            // P1 的队头一直没放开：只打一次；P2 三张一轮打完
            assertEquals(List.of("A1", "A3", "A4", "A5"), printed.stream().sorted().toList());
            loop.tick(budget);
        }
        assertEquals(4, printed.size());
        assertTrue(store.unresolved(100).isEmpty());
        assertTrue(server.reported.stream().noneMatch(e -> e.endsWith("UNKNOWN")));
    }
}

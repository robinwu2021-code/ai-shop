package ai.neargo.shop.realtime.core;

import static ai.neargo.shop.realtime.core.RealtimeTestSupport.await;
import static ai.neargo.shop.realtime.core.RealtimeTestSupport.settle;
import static ai.neargo.shop.realtime.core.RealtimeTestSupport.subscriber;
import static ai.neargo.shop.realtime.core.RealtimeTestSupport.user;
import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.realtime.RealtimeBiz;
import ai.neargo.shop.realtime.RealtimeClients;
import ai.neargo.shop.realtime.RealtimeNotice;
import ai.neargo.shop.realtime.RealtimeNoticeRules;
import ai.neargo.shop.realtime.RealtimeRegistry;
import ai.neargo.shop.realtime.RealtimeSubscriber;
import ai.neargo.shop.realtime.RealtimeTarget;
import ai.neargo.shop.realtime.core.RealtimeTestSupport.CapturingEmitter;
import ai.neargo.shop.realtime.core.RealtimeTestSupport.StubAccess;
import ai.neargo.shop.realtime.core.inbox.RealtimeInbox;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 连接与扇出（AC3 连上补齐、AC9 慢连接不拖累别人、AC10 至少一次；目标粒度见 TDD §2.3.4）。 */
class RealtimeHubTest {

    private final RealtimeNoticeRules rules = new RealtimeNoticeRules(RealtimeRegistry.standard());
    private final Deque<CapturingEmitter> next = new ArrayDeque<>();
    private RealtimeProperties properties;
    private StubAccess access;
    private RealtimeInbox inbox;
    private RealtimeHub hub;

    @BeforeEach
    void setUp() throws Exception {
        properties = RealtimeTestSupport.properties();
        access = new StubAccess();
        inbox = RealtimeTestSupport.inbox();
        hub = new RealtimeHub(properties, access, inbox, () -> next.isEmpty() ? new CapturingEmitter() : next.pop());
    }

    @AfterEach
    void tearDown() {
        hub.destroy();
    }

    private CapturingEmitter open(RealtimeSubscriber s) {
        var emitter = new CapturingEmitter();
        next.push(emitter);
        hub.open(s, user(s.userNo()), "token", access.grant(s, null));
        return emitter;
    }

    private void deliver(RealtimeNotice n) {
        hub.deliver(rules.normalize(n));
    }

    private static RealtimeNotice signal(String id, String biz, String store, RealtimeTarget target) {
        return RealtimeNotice.signal(id, biz, "FOOD", "E1", store, target);
    }

    private static RealtimeNotice message(String id, RealtimeTarget target) {
        return RealtimeNotice.message(id, RealtimeBiz.STORE_MESSAGE, "TAKEAWAY", "E1", "S1", target,
                Map.of("title", "外卖新单", "text", "美团 #12", "voiceText", "您有新的外卖订单"), RealtimeNotice.LEVEL_RING);
    }

    @Test
    @DisplayName("建连：ready 带生效业务；每个 REFRESH 业务一帧全量、每个 TASK 业务一帧提醒")
    @SuppressWarnings("unchecked")
    void openSendsReadyAndCatchUp() throws Exception {
        var pos = open(subscriber(RealtimeClients.CASHIER_POS, "S1", "U1", "D1", Set.of()));
        await(() -> pos.names.size() >= 3);
        assertThat(pos.names.get(0)).isEqualTo("ready");
        assertThat((List<Object>) pos.frames("ready").get(0).get("bizCodes"))
                .containsExactlyInAnyOrder(RealtimeBiz.FOOD_TABLE, RealtimeBiz.FOOD_NOTICE, RealtimeBiz.STORE_MESSAGE,
                        RealtimeBiz.FOOD_REMINDER, RealtimeBiz.FOOD_PICKUP_CALL);
        assertThat(pos.frames("refresh")).containsExactly(Map.of("v", 1, "biz", RealtimeBiz.FOOD_TABLE, "all", true));
        assertThat(pos.frames("task")).containsExactly(Map.of("v", 1, "biz", RealtimeBiz.FOOD_NOTICE));
    }

    @Test
    @DisplayName("目标粒度：业务对象推全店店员端；设备只推那台；工位只推订了的厨显；别的店、没订的端都不推")
    void targets() throws Exception {
        var pos1 = open(subscriber(RealtimeClients.CASHIER_POS, "S1", "U1", "D1", Set.of()));
        var pos2 = open(subscriber(RealtimeClients.WAITER_POS, "S1", "U2", "D2", Set.of()));
        var other = open(subscriber(RealtimeClients.CASHIER_POS, "S2", "U3", "D3", Set.of()));
        var kds1 = open(subscriber(RealtimeClients.KDS, "S1", "U4", "K1", Set.of("ST1")));
        var kds2 = open(subscriber(RealtimeClients.KDS, "S1", "U5", "K2", Set.of("ST2")));
        settle();
        deliver(signal("N1", RealtimeBiz.FOOD_TABLE, "S1", RealtimeTarget.refs(List.of("CHECK:C1"))));
        deliver(signal("N2", RealtimeBiz.FOOD_NOTICE, "S1", RealtimeTarget.devices("D2")));
        deliver(signal("N3", RealtimeBiz.FOOD_KITCHEN, "S1", RealtimeTarget.stations(List.of("ST1"))));
        deliver(signal("N4", RealtimeBiz.FOOD_TABLE, "S1",
                new RealtimeTarget("STORE", List.of(), List.of(RealtimeClients.WAITER_POS))));
        await(() -> pos1.frames("refresh").size() == 2 && pos2.count("task") == 2 && kds1.frames("refresh").size() == 3);
        settle();
        assertThat(pos1.frames("refresh").get(1)).isEqualTo(Map.of("v", 1, "biz", "FOOD_TABLE", "refs", List.of("CHECK:C1")));
        assertThat(pos1.count("task")).isEqualTo(1);
        assertThat(pos2.frames("refresh")).hasSize(3);
        assertThat(other.frames("refresh")).hasSize(1);
        assertThat(kds1.frames("refresh").get(2)).containsEntry("stationNos", List.of("ST1"));
        assertThat(kds2.frames("refresh")).hasSize(2);
    }

    @Test
    @DisplayName("门店任一台：两台收银机只有一台收到；确认后不再推")
    void storeAnyGoesToOne() throws Exception {
        var a = open(subscriber(RealtimeClients.CASHIER_POS, "S1", "U1", "D1", Set.of()));
        var b = open(subscriber(RealtimeClients.CASHIER_POS, "S1", "U2", "D2", Set.of()));
        settle();
        deliver(message("M1", RealtimeTarget.storeAny(RealtimeClients.CASHIER_POS)));
        await(() -> a.count("message") + b.count("message") == 1);
        var got = (a.count("message") == 1 ? a : b).frames("message").get(0);
        assertThat(got).containsEntry("biz", "STORE_MESSAGE").containsEntry("level", "RING")
                .containsEntry("voiceText", "您有新的外卖订单").containsKey("inboxNo");
        assertThat(inbox.ack("E1", "S1", List.of((String) got.get("inboxNo")), "PLAYED")).isEqualTo(1);
        hub.pump("E1", "S1");
        settle();
        assertThat(a.count("message") + b.count("message")).isEqualTo(1);
    }

    @Test
    @DisplayName("门店每一台：在线的设备各收一份；有效期内新连上的设备也补得到；同一设备不重复")
    void storeEachGoesToEveryDevice() throws Exception {
        var a = open(subscriber(RealtimeClients.CASHIER_POS, "S1", "U1", "D1", Set.of()));
        var app = open(subscriber(RealtimeClients.MERCHANT_APP, "S1", "U9", null, Set.of()));
        settle();
        deliver(message("M2", RealtimeTarget.store()));
        await(() -> a.count("message") == 1 && app.count("message") == 1);
        var late = open(subscriber(RealtimeClients.KDS, "S1", "U3", "K1", Set.of()));
        await(() -> late.count("message") == 1);
        hub.pump("E1", "S1");
        settle();
        assertThat(a.count("message")).isEqualTo(1);
        assertThat(app.count("message")).isEqualTo(1);
    }

    @Test
    @DisplayName("特定设备：只推那台；没确认、租约到期后重推（至少一次）")
    void deviceRedeliversAfterLease() throws Exception {
        properties.setMessageLeaseSeconds(0);
        var a = open(subscriber(RealtimeClients.CASHIER_POS, "S1", "U1", "D1", Set.of()));
        var b = open(subscriber(RealtimeClients.CASHIER_POS, "S1", "U2", "D2", Set.of()));
        settle();
        deliver(message("M3", RealtimeTarget.devices("D1")));
        await(() -> a.count("message") == 1);
        Thread.sleep(20);
        hub.pump("E1", "S1");
        await(() -> a.count("message") == 2);
        assertThat(b.count("message")).isZero();
    }

    @Test
    @DisplayName("某工位任一台：订了这个工位的两台厨显只有一台收到，没订的、没报工位的都不收")
    void stationMessageGoesToOneSubscribedKds() throws Exception {
        var k1 = open(subscriber(RealtimeClients.KDS, "S1", "U1", "K1", Set.of("ST1")));
        var k2 = open(subscriber(RealtimeClients.KDS, "S1", "U2", "K2", Set.of("ST1", "ST2")));
        var other = open(subscriber(RealtimeClients.KDS, "S1", "U3", "K3", Set.of("ST2")));
        var none = open(subscriber(RealtimeClients.KDS, "S1", "U4", "K4", Set.of()));
        settle();
        deliver(new RealtimeNotice(1, "R1", RealtimeBiz.FOOD_REMINDER, "FOOD", "E1", "S1",
                RealtimeTarget.stations(List.of("ST1")), Map.of("text", "5 桌催菜"), java.time.Instant.now(), null, null));
        await(() -> k1.count("message") + k2.count("message") == 1);
        hub.pump("E1", "S1");
        settle();
        assertThat(k1.count("message") + k2.count("message")).isEqualTo(1);
        assertThat(other.count("message") + none.count("message")).isZero();
    }

    @Test
    @DisplayName("每一台：断线期间发的，连上补到；播过并确认的，再连不重来")
    void reconnectCatchesUpWithoutReplay() throws Exception {
        var a = open(subscriber(RealtimeClients.CASHIER_POS, "S1", "U1", "D1", Set.of()));
        settle();
        deliver(new RealtimeNotice(1, "P1", RealtimeBiz.FOOD_PICKUP_CALL, "FOOD", "E1", "S1",
                RealtimeTarget.store(), Map.of("text", "请取餐"), java.time.Instant.now(), null, null));
        await(() -> a.count("message") == 1);
        inbox.ack("E1", "S1", List.of((String) a.frames("message").get(0).get("inboxNo")), "PLAYED");
        var late = open(subscriber(RealtimeClients.WAITER_POS, "S1", "U2", "D2", Set.of()));
        await(() -> late.count("message") == 1);
        inbox.ack("E1", "S1", List.of((String) late.frames("message").get(0).get("inboxNo")), "PLAYED");
        var again = open(subscriber(RealtimeClients.CASHIER_POS, "S1", "U1", "D1", Set.of()));
        settle();
        assertThat(again.count("message")).isZero();
        assertThat(a.count("message")).isEqualTo(1);
    }

    @Test
    @DisplayName("重核不过：推 access_revoked 后关流")
    void revoked() throws Exception {
        var pos = open(subscriber(RealtimeClients.CASHIER_POS, "S1", "U1", "D1", Set.of()));
        settle();
        access.valid = false;
        hub.fallback();
        await(() -> pos.completed);
        assertThat(pos.names).contains("access_revoked");
        await(() -> hub.size() == 0);
    }

    @Test
    @DisplayName("顾客端：只收自己认领的 refs；重核给出新范围即生效，给空即 access_revoked")
    void customerScope() throws Exception {
        var mine = new RealtimeSubscriber(RealtimeClients.CUSTOMER_H5, "E1", "S1", "S:SESS1", null, Set.of(),
                Set.of("TABLE:T1"));
        var scope = new java.util.concurrent.atomic.AtomicReference<java.util.Optional<RealtimeSubscriber>>(
                java.util.Optional.of(mine));
        var emitter = new CapturingEmitter();
        next.push(emitter);
        hub.open(mine, access.grant(mine, null), current -> scope.get());
        var pos = open(subscriber(RealtimeClients.CASHIER_POS, "S1", "U1", "D1", Set.of()));
        settle();
        int base = emitter.frames("refresh").size();
        deliver(signal("C1", RealtimeBiz.FOOD_TABLE, "S1", RealtimeTarget.refs(List.of("CHECK:K9"))));
        deliver(signal("C2", RealtimeBiz.FOOD_TABLE, "S1", RealtimeTarget.refs(List.of("TABLE:T1"))));
        await(() -> pos.frames("refresh").stream().filter(f -> f.containsKey("refs")).count() == 2);
        await(() -> emitter.frames("refresh").size() == base + 1);
        assertThat(emitter.frames("refresh").get(base).get("refs")).isEqualTo(List.of("TABLE:T1"));
        // 整店信号收窄到店员端（外带的变化）：店员收到全量刷新，顾客不收
        int posAll = pos.frames("refresh").size();
        deliver(signal("C4", RealtimeBiz.FOOD_TABLE, "S1", RealtimeTarget.store(RealtimeClients.CASHIER_POS,
                RealtimeClients.WAITER_POS, RealtimeClients.MERCHANT_APP)));
        await(() -> pos.frames("refresh").size() == posAll + 1);
        assertThat(pos.frames("refresh").get(posAll)).isEqualTo(Map.of("v", 1, "biz", "FOOD_TABLE", "all", true));
        settle();
        assertThat(emitter.frames("refresh")).hasSize(base + 1);

        scope.set(java.util.Optional.of(new RealtimeSubscriber(RealtimeClients.CUSTOMER_H5, "E1", "S1", "S:SESS1",
                null, Set.of(), Set.of("TABLE:T1", "CHECK:K9"))));
        hub.fallback();
        settle();
        int after = emitter.frames("refresh").size();
        deliver(signal("C3", RealtimeBiz.FOOD_TABLE, "S1", RealtimeTarget.refs(List.of("CHECK:K9"))));
        await(() -> emitter.frames("refresh").size() == after + 1);

        scope.set(java.util.Optional.empty());
        hub.fallback();
        await(() -> emitter.completed);
        assertThat(emitter.names).contains("access_revoked");
    }

    @Test
    @DisplayName("顾客端刚入桌：信号里带了没认领过的单号，马上重核，不等兜底就能收到只按单号发的刷新")
    void customerScopeFollowsJoin() throws Exception {
        var atTable = new RealtimeSubscriber(RealtimeClients.CUSTOMER_H5, "E1", "S1", "S:SESS1", null, Set.of(),
                Set.of("TABLE:T1"));
        var joined = new RealtimeSubscriber(RealtimeClients.CUSTOMER_H5, "E1", "S1", "S:SESS1", null, Set.of(),
                Set.of("TABLE:T1", "CHECK:K9"));
        var checks = new java.util.concurrent.atomic.AtomicInteger();
        var emitter = new CapturingEmitter();
        next.push(emitter);
        hub.open(atTable, access.grant(atTable, null), current -> {
            checks.incrementAndGet();
            return java.util.Optional.of(joined);
        });
        settle();
        deliver(signal("J1", RealtimeBiz.FOOD_TABLE, "S1", RealtimeTarget.refs(List.of("CHECK:K9", "TABLE:T1"))));
        await(() -> checks.get() == 1);
        settle();
        int base = emitter.frames("refresh").size();
        deliver(signal("J2", RealtimeBiz.FOOD_TABLE, "S1", RealtimeTarget.refs(List.of("CHECK:K9"))));
        await(() -> emitter.frames("refresh").size() == base + 1);
        assertThat(checks).hasValue(1);
    }

    @Test
    @DisplayName("慢连接：写不出去、队满即断开，别的连接照常收")
    void slowConnectionIsDropped() throws Exception {
        properties.setQueueCapacity(4);
        var slow = open(subscriber(RealtimeClients.CASHIER_POS, "S1", "U1", "D1", Set.of()));
        var fast = open(subscriber(RealtimeClients.CASHIER_POS, "S1", "U2", "D2", Set.of()));
        await(() -> slow.names.size() >= 3);
        slow.block = new CountDownLatch(1);
        for (int i = 0; i < 10; i++) {
            deliver(signal("R" + i, RealtimeBiz.FOOD_TABLE, "S1", RealtimeTarget.refs(List.of("CHECK:" + i))));
            Thread.sleep(20);
        }
        await(() -> slow.completed);
        await(() -> fast.frames("refresh").size() == 11);
        slow.block.countDown();
        await(() -> hub.size() == 1);
    }

    @Test
    @DisplayName("同一身份超过上限：踢掉最早那条")
    void evictsOldestOfSameIdentity() throws Exception {
        properties.setMaxPerIdentity(2);
        var first = open(subscriber(RealtimeClients.CASHIER_POS, "S1", "U1", "D1", Set.of()));
        open(subscriber(RealtimeClients.CASHIER_POS, "S1", "U1", "D1", Set.of()));
        open(subscriber(RealtimeClients.CASHIER_POS, "S1", "U1", "D1", Set.of()));
        await(() -> first.completed);
        assertThat(first.names).contains("replaced");
    }
}

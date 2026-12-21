package ai.neargo.shop.realtime.core;

import static ai.neargo.shop.realtime.core.RealtimeTestSupport.await;
import static ai.neargo.shop.realtime.core.RealtimeTestSupport.settle;
import static ai.neargo.shop.realtime.core.RealtimeTestSupport.subscriber;
import static ai.neargo.shop.realtime.core.RealtimeTestSupport.user;
import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.event.broker.BrokerMessage;
import ai.neargo.shop.event.broker.BrokerSubscription;
import ai.neargo.shop.event.broker.MessageBroker;
import ai.neargo.shop.realtime.MqRealtimeNotifier;
import ai.neargo.shop.realtime.RealtimeBrokerSource;
import ai.neargo.shop.realtime.RealtimeBiz;
import ai.neargo.shop.realtime.RealtimeClients;
import ai.neargo.shop.realtime.RealtimeMessages;
import ai.neargo.shop.realtime.RealtimeNotice;
import ai.neargo.shop.realtime.RealtimeTarget;
import ai.neargo.shop.realtime.RejectReason;
import ai.neargo.shop.realtime.core.RealtimeTestSupport.CapturingEmitter;
import ai.neargo.shop.realtime.core.RealtimeTestSupport.StubAccess;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * MQ 一条路走通（AC6、AC7）：发送工具 → 中间件（这里是进程内回环）→ 广播订阅 → 统一接收 → 本实例连接。
 * 两个实例各订一份广播，各投各的本地连接。
 */
class RealtimeMqPathTest {

    /** 回环中间件：发布即同步交给每一条订阅（模拟 fanout） */
    static final class LoopbackBroker implements MessageBroker {
        final List<BrokerSubscription> subscriptions = new ArrayList<>();
        final List<Consumer<BrokerMessage>> handlers = new ArrayList<>();

        @Override
        public void publish(BrokerMessage message) {
            for (int i = 0; i < handlers.size(); i++)
                if (subscriptions.get(i).eventTypes().contains(message.eventType())) handlers.get(i).accept(message);
        }

        @Override
        public void subscribe(BrokerSubscription subscription, Consumer<BrokerMessage> handler) {
            subscriptions.add(subscription);
            handlers.add(handler);
        }
    }

    private final LoopbackBroker broker = new LoopbackBroker();
    private final List<RealtimeHub> hubs = new ArrayList<>();
    private final List<StubAccess> accesses = new ArrayList<>();
    private final List<RealtimeIngest> ingests = new ArrayList<>();
    private CapturingEmitter pending;

    @BeforeEach
    void twoInstances() throws Exception {
        var mapper = RealtimeTestSupport.inboxMapper();
        for (int i = 0; i < 2; i++) {
            var access = new StubAccess();
            var properties = RealtimeTestSupport.properties();
            var hub = new RealtimeHub(properties, access, new ai.neargo.shop.realtime.core.inbox.RealtimeInbox(mapper),
                    () -> pending);
            var ingest = new RealtimeIngest(hub, properties);
            new RealtimeMqReceiver(new RealtimeBrokerSource(RealtimeTestSupport.provider(MessageBroker.class, broker), true),
                    ingest).afterSingletonsInstantiated();
            hubs.add(hub);
            accesses.add(access);
            ingests.add(ingest);
        }
    }

    @AfterEach
    void tearDown() {
        hubs.forEach(RealtimeHub::destroy);
    }

    private CapturingEmitter open(int instance, String client, String user, String device) {
        pending = new CapturingEmitter();
        var s = subscriber(client, "S1", user, device, Set.of());
        hubs.get(instance).open(s, user(user), "token", accesses.get(instance).grant(s, null));
        return pending;
    }

    @Test
    @DisplayName("每个实例一条广播订阅；发送工具发出的通知到达两个实例上的连接")
    void endToEnd() throws Exception {
        assertThat(broker.subscriptions).hasSize(2).allSatisfy(s -> {
            assertThat(s.name()).isEqualTo(RealtimeMessages.SUBSCRIPTION);
            assertThat(s.broadcast()).isTrue();
        });
        var onA = open(0, RealtimeClients.CASHIER_POS, "U1", "D1");
        var onB = open(1, RealtimeClients.WAITER_POS, "U2", "D2");
        settle();
        var notifier = new MqRealtimeNotifier(
                new RealtimeBrokerSource(RealtimeTestSupport.provider(MessageBroker.class, broker), true));
        notifier.send(RealtimeNotice.signal("EV1:FOOD_TABLE", RealtimeBiz.FOOD_TABLE, "FOOD", "E1", "S1",
                RealtimeTarget.refs(List.of("TABLE:A05"))));
        notifier.send(RealtimeNotice.message("EV2:MSG", RealtimeBiz.STORE_MESSAGE, "TAKEAWAY", "E1", "S1",
                RealtimeTarget.storeAny(), Map.of("title", "外卖新单", "text", "美团 #12"), null));
        await(() -> onA.frames("refresh").size() == 2 && onB.frames("refresh").size() == 2);
        await(() -> onA.count("message") + onB.count("message") == 1);
        settle();
        assertThat(onA.count("message") + onB.count("message")).as("任一台：两个实例抢同一行，只有一个推出").isEqualTo(1);
    }

    @Test
    @DisplayName("本机与测试：开了但没配真 MQ，发送与接收经进程内替身走通；没开则不发不收")
    void inProcessStandIn() throws Exception {
        var none = RealtimeTestSupport.provider(MessageBroker.class, null);
        var properties = RealtimeTestSupport.properties();
        var hub = new RealtimeHub(properties, new StubAccess(), RealtimeTestSupport.inbox(), () -> pending);
        hubs.add(hub);
        var source = new RealtimeBrokerSource(none, true);
        assertThat(source.inProcess()).isTrue();
        new RealtimeMqReceiver(source, new RealtimeIngest(hub, properties)).afterSingletonsInstantiated();
        pending = new CapturingEmitter();
        var s = subscriber(RealtimeClients.CALL_SCREEN, "S1", "U7", "C1", Set.of());
        hub.open(s, user("U7"), "token", new StubAccess().grant(s, null));
        var screen = pending;
        new MqRealtimeNotifier(source).send(RealtimeNotice.signal("EV11:FOOD_QUEUE", RealtimeBiz.FOOD_QUEUE, "FOOD",
                "E1", "S1", null));
        await(() -> screen.frames("refresh").size() == 2);
        source.destroy();

        var off = new RealtimeBrokerSource(RealtimeTestSupport.provider(MessageBroker.class, broker), false);
        assertThat(off.broker()).isEmpty();
        new MqRealtimeNotifier(off).send(RealtimeNotice.signal("EV12:FOOD_QUEUE", RealtimeBiz.FOOD_QUEUE, "FOOD",
                "E1", "S1", null));
        settle();
        assertThat(screen.frames("refresh")).hasSize(2);
    }

    @Test
    @DisplayName("统一接收：同一 noticeId 十分钟内只收一次；不合格的回原因、不投")
    void dedupAndReject() {
        var ingest = ingests.get(0);
        var n = RealtimeNotice.signal("EV9:FOOD_QUEUE", RealtimeBiz.FOOD_QUEUE, "FOOD", "E1", "S1", null);
        assertThat(ingest.receive(n).result()).isEqualTo("ACCEPTED");
        assertThat(ingest.receive(n).result()).isEqualTo("DUPLICATE");
        var forged = RealtimeNotice.signal("EV10", RealtimeBiz.FOOD_QUEUE, "PRINT", "E1", "S1", null);
        assertThat(ingest.receive(forged).reason()).isEqualTo(RejectReason.SOURCE_MISMATCH);
    }

    @Test
    @DisplayName("读不懂的载荷记日志后确认，不抛（避免毒消息反复重投）")
    void unreadablePayload() {
        new RealtimeMqReceiver(new RealtimeBrokerSource(RealtimeTestSupport.provider(MessageBroker.class, broker), true),
                ingests.get(0)).handle("{not json");
    }
}

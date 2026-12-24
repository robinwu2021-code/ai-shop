package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.event.broker.BrokerMessage;
import ai.neargo.shop.event.broker.BrokerSubscription;
import ai.neargo.shop.event.broker.MessageBroker;
import ai.neargo.shop.food.config.FoodRealtimeWebAutoConfiguration;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.FoodKdsContracts.StoreDeviceVO;
import ai.neargo.shop.food.dto.TableContracts.TableAccessVO;
import ai.neargo.shop.food.realtime.FoodRealtimeAuthorizer;
import ai.neargo.shop.food.realtime.FoodRealtimeDeviceVerifier;
import ai.neargo.shop.food.realtime.FoodRealtimeSessionVerifier;
import ai.neargo.shop.food.realtime.RealtimeFoodDeviceRefresh;
import ai.neargo.shop.food.service.FoodKdsService;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.spi.FoodDeviceRefresh;
import ai.neargo.shop.food.spi.FoodDeviceRefresh.Signal;
import ai.neargo.shop.food.spi.InProcessFoodDeviceRefresh;
import ai.neargo.shop.realtime.MqRealtimeNotifier;
import ai.neargo.shop.realtime.RealtimeBiz;
import ai.neargo.shop.realtime.RealtimeBrokerSource;
import ai.neargo.shop.realtime.RealtimeClients;
import ai.neargo.shop.realtime.RealtimeNotice;
import ai.neargo.shop.realtime.RealtimeNoticeRules;
import ai.neargo.shop.realtime.RealtimeNotifier;
import ai.neargo.shop.realtime.RealtimeRegistry;
import ai.neargo.shop.realtime.RealtimeSubscriber;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

/** 点餐接入实时通知（TDD-实时通知模块SSE §9 第二步）：刷新改道、唤醒目标、授权与两种核对。 */
class FoodRealtimeTest {

    private static final class Captured implements MessageBroker {
        final List<BrokerMessage> published = new ArrayList<>();

        @Override
        public void publish(BrokerMessage message) {
            published.add(message);
        }

        @Override
        public void subscribe(BrokerSubscription subscription, Consumer<BrokerMessage> handler) {
        }
    }

    private static MqRealtimeNotifier notifier(MessageBroker broker, boolean enabled) {
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("broker", broker);
        return new MqRealtimeNotifier(new RealtimeBrokerSource(beans.getBeanProvider(MessageBroker.class), enabled));
    }

    @Test
    @DisplayName("刷新信号：原刷新器照收（旧流不变），另转成 FOOD_* 通知；工位、refs、整店各按目标")
    void refreshIsMirroredToRealtime() throws Exception {
        var sent = new ArrayList<RealtimeNotice>();
        var inner = new InProcessFoodDeviceRefresh();
        var refresh = new RealtimeFoodDeviceRefresh(inner, sent::add);
        var heard = new ArrayList<Signal>();
        try (var ignored = refresh.listen(heard::add)) {
            refresh.signal(new Signal("E", "S", FoodDeviceRefresh.KITCHEN, List.of("ST1")));
            refresh.signal(new Signal("E", "S", FoodDeviceRefresh.STATION, List.of()));
            refresh.signal(new Signal("E", "S", FoodDeviceRefresh.QUEUE, List.of()));
            refresh.signal(Signal.table("E", "S", List.of("CHECK:C1", "TABLE:T1")));
            refresh.signal(new Signal("E", "S", FoodDeviceRefresh.MENU, List.of()));
        }
        assertThat(heard).hasSize(5);
        assertThat(sent).extracting(RealtimeNotice::bizCode).containsExactly(RealtimeBiz.FOOD_KITCHEN,
                RealtimeBiz.FOOD_STATION, RealtimeBiz.FOOD_QUEUE, RealtimeBiz.FOOD_TABLE,
                RealtimeBiz.FOOD_MENU);
        assertThat(sent).extracting(n -> n.target().kind())
                .containsExactly("STATION", "STORE", "STORE", "REF", "STORE");
        assertThat(sent.get(0).target().values()).containsExactly("ST1");
        assertThat(sent.get(3).target().values()).containsExactly("CHECK:C1", "TABLE:T1");
        assertThat(sent).allSatisfy(n -> {
            assertThat(n.source()).isEqualTo("FOOD");
            assertThat(n.entityNo()).isEqualTo("E");
            assertThat(n.storeNo()).isEqualTo("S");
        });
    }

    @Test
    @DisplayName("外带的桌面信号没有单号桌号：只给店员端，顾客的连接不跟着刷；带单号桌号的照旧")
    void takeawayRefreshNeverReachesCustomers() {
        var sent = new ArrayList<RealtimeNotice>();
        var refresh = new RealtimeFoodDeviceRefresh(new InProcessFoodDeviceRefresh(), sent::add);
        refresh.signal(Signal.table("E", "S", List.of()));
        refresh.signal(Signal.table("E", "S", List.of("TABLE:T1")));
        assertThat(sent.get(0).target().kind()).isEqualTo("STORE");
        assertThat(sent.get(0).target().clientCodes()).containsExactlyInAnyOrder(RealtimeClients.CASHIER_POS,
                RealtimeClients.WAITER_POS, RealtimeClients.MERCHANT_APP);
        assertThat(sent.get(1).target().clientCodes()).isEmpty();
        var rules = new RealtimeNoticeRules(RealtimeRegistry.standard());
        assertThat(sent).allSatisfy(n -> assertThat(rules.check(n, Instant.now())).isEmpty());
    }

    @Test
    @DisplayName("模块没开：什么也不发，原刷新器行为不变；开了经 MQ 发出；发送出错不影响原刷新")
    void disabledModuleChangesNothing() {
        var broker = new Captured();
        var heard = new ArrayList<Signal>();
        var inner = new InProcessFoodDeviceRefresh();
        inner.listen(heard::add);
        new RealtimeFoodDeviceRefresh(inner, notifier(broker, false))
                .signal(Signal.table("E", "S", List.of("CHECK:C1")));
        assertThat(heard).hasSize(1);
        assertThat(broker.published).isEmpty();

        new RealtimeFoodDeviceRefresh(inner, notifier(broker, true))
                .signal(Signal.table("E", "S", List.of("CHECK:C1")));
        assertThat(heard).hasSize(2);
        assertThat(broker.published).singleElement()
                .satisfies(m -> assertThat(m.eventType()).isEqualTo("REALTIME_NOTICE_REQUESTED"));

        RealtimeNotifier broken = n -> {
            throw new IllegalStateException("down");
        };
        new RealtimeFoodDeviceRefresh(inner, broken).signal(Signal.table("E", "S", List.of("CHECK:C1")));
        assertThat(heard).hasSize(3);
    }

    @Test
    @DisplayName("装配：本进程的设备刷新器被包一层；没有发送工具时原样返回")
    void postProcessorWrapsTheRefresher() throws Exception {
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("notifier", (RealtimeNotifier) n -> { });
        var method = FoodRealtimeWebAutoConfiguration.class.getDeclaredMethod("foodRealtimeDeviceRefresh",
                org.springframework.beans.factory.ObjectProvider.class);
        method.setAccessible(true);
        var post = (BeanPostProcessor) method.invoke(null, beans.getBeanProvider(RealtimeNotifier.class));
        var inner = new InProcessFoodDeviceRefresh();
        var wrapped = post.postProcessAfterInitialization(inner, "inProcessFoodDeviceRefresh");
        assertThat(wrapped).isInstanceOf(RealtimeFoodDeviceRefresh.class);
        assertThat(((RealtimeFoodDeviceRefresh) wrapped).delegate()).isSameAs(inner);
        assertThat(post.postProcessAfterInitialization(wrapped, "again")).isSameAs(wrapped);
        assertThat(post.postProcessAfterInitialization("other", "other")).isEqualTo("other");

        var none = (BeanPostProcessor) method.invoke(null,
                new DefaultListableBeanFactory().getBeanProvider(RealtimeNotifier.class));
        assertThat(none.postProcessAfterInitialization(inner, "x")).isSameAs(inner);
    }

    @Test
    @DisplayName("授权：顾客端只给 FOOD_TABLE、FOOD_MENU 且要有认领范围；设备端要有设备号；商家 App 给矩阵里的")
    void authorizer() {
        var a = new FoodRealtimeAuthorizer();
        var customer = new RealtimeSubscriber(RealtimeClients.CUSTOMER_H5, "E", "S", "S:1", null, Set.of(),
                Set.of("TABLE:T1"));
        var lost = new RealtimeSubscriber(RealtimeClients.CUSTOMER_H5, "E", "S", "S:1", null, Set.of(), Set.of());
        var kds = new RealtimeSubscriber(RealtimeClients.KDS, "E", "S", "U1", "K1", Set.of("ST1"));
        var app = new RealtimeSubscriber(RealtimeClients.MERCHANT_APP, "E", "S", "U1", null, Set.of());
        assertThat(a.allow(customer, RealtimeBiz.FOOD_TABLE)).isTrue();
        assertThat(a.allow(customer, RealtimeBiz.FOOD_MENU)).isTrue();
        assertThat(a.allow(lost, RealtimeBiz.FOOD_MENU)).isFalse();
        assertThat(a.allow(app, RealtimeBiz.FOOD_MENU)).isTrue();
        assertThat(a.allow(customer, RealtimeBiz.FOOD_NOTICE)).isFalse();
        assertThat(a.allow(lost, RealtimeBiz.FOOD_TABLE)).isFalse();
        assertThat(a.allow(kds, RealtimeBiz.FOOD_VOICE)).isTrue();
        assertThat(a.allow(app, RealtimeBiz.FOOD_TABLE)).isTrue();
        assertThat(a.allow(app, RealtimeBiz.STORE_MESSAGE)).isFalse();
        for (var biz : List.of(RealtimeBiz.FOOD_REMINDER, RealtimeBiz.FOOD_STATION_CALL, RealtimeBiz.FOOD_PICKUP_CALL)) {
            assertThat(a.allow(kds, biz)).isTrue();
            assertThat(a.allow(customer, biz)).isFalse();
        }
    }

    @Test
    @DisplayName("设备核对：本店在册、在用、类型与端代码对得上才过；厨显带工位")
    void deviceVerifier() {
        var devices = List.of(
                new StoreDeviceVO("K1", "E", "S", "KDS", "厨显", null, "ACTIVE", 1, List.of("ST1", "ST2"), 1),
                new StoreDeviceVO("P1", "E", "S", "OFFLINE_POS", "收银", null, "ACTIVE", 1, List.of(), 0),
                new StoreDeviceVO("P2", "E", "S", "OFFLINE_POS", "停用", null, "DISABLED", 1, List.of(), 0));
        var service = stub(FoodKdsService.class, "list", devices);
        var v = new FoodRealtimeDeviceVerifier(() -> service);
        assertThat(v.verify("E", "S", "K1", RealtimeClients.KDS)).contains(Set.of("ST1", "ST2"));
        assertThat(v.verify("E", "S", "P1", RealtimeClients.CASHIER_POS)).contains(Set.of());
        assertThat(v.verify("E", "S", "P1", RealtimeClients.KDS)).isEmpty();
        assertThat(v.verify("E", "S", "P2", RealtimeClients.CASHIER_POS)).isEmpty();
        assertThat(v.verify("E", "S", "NOPE", RealtimeClients.CASHIER_POS)).isEmpty();
        assertThat(new FoodRealtimeDeviceVerifier(() -> null).verify("E", "S", "K1", RealtimeClients.KDS)).isEmpty();
    }

    @Test
    @DisplayName("会话核对：复用 customerAccess；认领单与桌；会话失效给空")
    void sessionVerifier() {
        var seen = new ArrayList<CartAccess>();
        FoodTableViewService views = stub(FoodTableViewService.class, "customerAccess", null, args -> {
            var access = (CartAccess) args[0];
            seen.add(access);
            if ("BAD".equals(access.accessToken())) throw new IllegalStateException("revoked");
            return new TableAccessVO("E", "S", access.sessionNo(), "C1", "T1");
        });
        var v = new FoodRealtimeSessionVerifier(() -> views);
        Optional<RealtimeSubscriber> ok = v.verify(RealtimeClients.CUSTOMER_MP, "SESS1", "TOKEN", null);
        assertThat(ok).hasValueSatisfying(s -> {
            assertThat(s.clientCode()).isEqualTo(RealtimeClients.CUSTOMER_MP);
            assertThat(s.entityNo()).isEqualTo("E");
            assertThat(s.storeNo()).isEqualTo("S");
            assertThat(s.userNo()).isEqualTo("S:SESS1");
            assertThat(s.deviceNo()).isNull();
            assertThat(s.refs()).containsExactlyInAnyOrder("CHECK:C1", "TABLE:T1");
        });
        assertThat(v.verify(RealtimeClients.CUSTOMER_H5, "SESS1", "TOKEN", "M9")).hasValueSatisfying(
                s -> assertThat(s.userNo()).isEqualTo("M9"));
        assertThat(seen.get(1).buyerNo()).isEqualTo("M9");
        assertThat(v.verify(RealtimeClients.CUSTOMER_H5, "SESS1", "BAD", null)).isEmpty();
    }

    private static <T> T stub(Class<T> type, String method, Object value) {
        return stub(type, method, value, null);
    }

    @SuppressWarnings("unchecked")
    private static <T> T stub(Class<T> type, String method, Object value,
                              java.util.function.Function<Object[], Object> body) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, m, args) -> {
            if (m.getName().equals(method)) return body == null ? value : body.apply(args);
            if (m.getDeclaringClass() == Object.class) return m.invoke(type, args);
            throw new UnsupportedOperationException(m.getName());
        });
    }
}

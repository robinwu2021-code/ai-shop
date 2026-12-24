package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ai.neargo.shop.food.event.DiningKdsEventConsumer;
import ai.neargo.shop.food.spi.FoodSalesRestrictionChanged;
import ai.neargo.shop.food.spi.FoodPrepayTableMoved;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.food.api.FoodRequestScopeValidator;
import ai.neargo.shop.food.api.biz.BizCheckStreamController;
import ai.neargo.shop.food.api.mp.MpServiceCallController;
import ai.neargo.shop.food.api.mp.MpTableController;
import ai.neargo.shop.food.api.stream.FoodTableStreamTransportImpl;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.ServiceCallContracts.CallReq;
import ai.neargo.shop.food.dto.ServiceCallContracts.CallVO;
import ai.neargo.shop.food.dto.TableContracts.CartRef;
import ai.neargo.shop.food.dto.TableContracts.TableAccessVO;
import ai.neargo.shop.food.dto.TableContracts.TableViewVO;
import ai.neargo.shop.food.event.FoodTableSyncConsumer;
import ai.neargo.shop.food.service.FoodServiceCallService;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.spi.DiningOrderChanged;
import ai.neargo.shop.food.spi.DiningOrderPlaced;
import ai.neargo.shop.food.spi.DiningSettlementChanged;
import ai.neargo.shop.food.spi.FoodCartChanged;
import ai.neargo.shop.food.spi.FoodDeviceRefresh;
import ai.neargo.shop.food.spi.FoodDeviceRefresh.Signal;
import ai.neargo.shop.food.spi.FoodSessionChanged;
import ai.neargo.shop.food.spi.InProcessFoodDeviceRefresh;
import ai.neargo.shop.spi.food.CheckChanged;
import ai.neargo.shop.spi.food.DiningOrderAccepted;
import ai.neargo.shop.spi.food.DiningServiceEvent;
import ai.neargo.shop.spi.food.FoodOutboxRouting;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;

import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** 桌面同步（TDD-餐饮点餐事件与旁路 P3）：真实 HTTP + 真实 SSE；会话核验与桌面摘要的归属方是 mock。 */
class FoodTableSyncTest {
    final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withUserConfiguration(OperationsHttpAcceptanceTest.Host.class, TableHost.class)
            .withPropertyValues("shop.food.enabled=true", "spring.profiles.active=api,ops");

    static final TableAccessVO G1 = new TableAccessVO("E", "A", "G1", "CHECK1", "T1");

    @Test
    void customerStreamPushesOnlyItsCheckAndTableAndClosesWhenTheSessionIsRevoked() {
        runner.run(c -> {
            var views = c.getBean(FoodTableViewService.class);
            var revoked = new CountDownLatch(1);
            var reauthorized = new AtomicBoolean();
            when(views.customerAccess(any())).thenAnswer(invocation -> {
                CartAccess access = invocation.getArgument(0);
                assertThat(access.sessionNo()).isEqualTo("G1");
                assertThat(access.accessToken()).isEqualTo("secret");
                if (!reauthorized.getAndSet(true)) return G1;
                revoked.countDown();
                throw BizException.of(ErrorCode.NOT_FOUND);
            });
            var refresh = c.getBean(FoodDeviceRefresh.class);
            var result = OperationsHttpAcceptanceTest.mvc(c)
                    .perform(post("/mp/x/food/table/stream").header("X-Food-Session", "secret")
                            .contentType(MediaType.APPLICATION_JSON).content("{\"sessionNo\":\"G1\"}"))
                    .andExpect(status().isOk())
                    .andExpect(request().asyncStarted())
                    .andReturn();
            assertThat(result.getResponse().getContentAsString()).contains("event:refresh", "\"kind\":\"ALL\"");
            // 别的单、别的门店、后厨的信号不推；本单、本桌的推
            refresh.signal(Signal.table("E", "A", List.of("CHECK:CHECK2")));
            refresh.signal(Signal.table("E", "B", List.of("CHECK:CHECK1")));
            refresh.signal(new Signal("E", "A", FoodDeviceRefresh.KITCHEN, List.of()));
            // 外带的变化只给店员
            refresh.signal(Signal.table("E", "A", List.of()));
            refresh.signal(Signal.table("E", "A", List.of("CHECK:CHECK1")));
            refresh.signal(Signal.table("E", "A", List.of("TABLE:T1")));
            // 沽清是整店的：本店的顾客也收，别的门店不收
            refresh.signal(new Signal("E", "A", FoodDeviceRefresh.MENU, List.of()));
            refresh.signal(new Signal("E", "B", FoodDeviceRefresh.MENU, List.of()));
            String pushed = result.getResponse().getContentAsString();
            assertThat(pushed.split("event:refresh", -1)).hasSize(5);
            assertThat(pushed.split("\"kind\":\"MENU\"", -1)).hasSize(2);
            assertThat(pushed).contains("\"refs\":[\"CHECK:CHECK1\"]", "\"refs\":[\"TABLE:T1\"]")
                    .doesNotContain("CHECK2", "KITCHEN");
            // 兜底时重新核验；会话撤了就断开
            assertThat(revoked.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(result.getAsyncResult(5000)).isInstanceOf(BizException.class);
        });
    }

    @Test
    void customerStreamFailsBeforeStartingWhenTheSessionIsNotRecognised() {
        runner.run(c -> {
            when(c.getBean(FoodTableViewService.class).customerAccess(any()))
                    .thenThrow(BizException.of(ErrorCode.NOT_FOUND));
            var mvc = OperationsHttpAcceptanceTest.mvc(c);
            mvc.perform(post("/mp/x/food/table/stream").header("X-Food-Session", "wrong")
                            .contentType(MediaType.APPLICATION_JSON).content("{\"sessionNo\":\"G1\"}"))
                    .andExpect(request().asyncNotStarted())
                    .andExpect(jsonPath("$.code").value(10404));
            // 查询串里带任何东西一律拒绝；会话号必须给
            mvc.perform(post("/mp/x/food/table/view").param("buyerNo", "FORGED")
                            .contentType(MediaType.APPLICATION_JSON).content("{\"sessionNo\":\"G1\"}"))
                    .andExpect(jsonPath("$.code").value(10400));
            mvc.perform(post("/mp/x/food/table/view").contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(jsonPath("$.code").value(10400));
        });
    }

    /** 顾客叫人不用登录，凭扫码会话；种类只认三种，查询串一律拒绝。 */
    @Test
    void customerCallsTheStaffWithTheScanSession() {
        var calls = mock(FoodServiceCallService.class);
        when(calls.call(any(), any())).thenReturn(new CallVO("FCAL1", Instant.EPOCH));
        runner.withBean(FoodServiceCallService.class, () -> calls).run(c -> {
            var mvc = OperationsHttpAcceptanceTest.mvc(c);
            String body = "{\"sessionNo\":\"G1\",\"kind\":\"SERVICE\"}";
            mvc.perform(post("/mp/x/food/service-call/create").header("X-Food-Session", "secret")
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(jsonPath("$.data.callNo").value("FCAL1"));
            verify(calls).call(new CartAccess("G1", "secret", null), new CallReq("G1", "SERVICE", null, null));
            mvc.perform(post("/mp/x/food/service-call/create").param("a", "1")
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(jsonPath("$.code").value(10400));
            mvc.perform(post("/mp/x/food/service-call/create").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"sessionNo\":\"G1\",\"kind\":\"DANCE\"}"))
                    .andExpect(jsonPath("$.code").value(10400));
        });
    }

    @Test
    void customerViewReturnsTheSummary() {
        runner.run(c -> {
            when(c.getBean(FoodTableViewService.class).customerView(any())).thenReturn(new TableViewVO(
                    "T1", "A01", "CHECK1", "OPEN", 3L, 2, List.of(new CartRef("CART1", 4)), List.of(), null));
            OperationsHttpAcceptanceTest.mvc(c)
                    .perform(post("/mp/x/food/table/view").header("X-Food-Session", "secret")
                            .contentType(MediaType.APPLICATION_JSON).content("{\"sessionNo\":\"G1\"}"))
                    .andExpect(jsonPath("$.data.tableLabel").value("A01"))
                    .andExpect(jsonPath("$.data.sessionCount").value(2))
                    .andExpect(jsonPath("$.data.carts[0].cartNo").value("CART1"))
                    .andExpect(jsonPath("$.data.carts[0].version").value(4));
        });
    }

    @Test
    void posStreamPushesEveryTableSignalOfItsStoreAndNeedsOrderView() {
        runner.run(c -> {
            var mvc = OperationsHttpAcceptanceTest.mvc(c);
            mvc.perform(post("/biz/x/food/check/stream")
                            .header("Authorization", OperationsHttpAcceptanceTest.biz(c, "cashier")))
                    .andExpect(jsonPath("$.code").value(70006));
            var refresh = c.getBean(FoodDeviceRefresh.class);
            var result = mvc.perform(post("/biz/x/food/check/stream")
                            .header("Authorization", OperationsHttpAcceptanceTest.biz(c, "staff")))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            refresh.signal(Signal.table("E", "A", List.of("CHECK:CHECK1")));
            refresh.signal(Signal.table("E", "A", List.of("TABLE:T9")));
            refresh.signal(Signal.table("E", "B", List.of("CHECK:OTHER")));
            refresh.signal(new Signal("E", "A", FoodDeviceRefresh.QUEUE, List.of()));
            refresh.signal(Signal.table("E", "A", List.of()));
            String pushed = result.getResponse().getContentAsString();
            assertThat(pushed.split("event:refresh", -1)).hasSize(5);
            assertThat(pushed).contains("CHECK:CHECK1", "TABLE:T9").doesNotContain("OTHER", "QUEUE");
            verifyNoInteractions(c.getBean(FoodTableViewService.class));
        });
    }

    @Test
    void consumerTurnsEachEventIntoTheCheckOrTableItTouches() {
        var json = JsonMapper.builder().build();
        var views = mock(FoodTableViewService.class);
        when(views.checkOfBatch("E", "B1")).thenReturn("CHECK1");
        when(views.checkOfBatch("E", "PICKUP")).thenReturn(null);
        var refresh = new InProcessFoodDeviceRefresh();
        var seen = new ArrayList<Signal>();
        refresh.listen(seen::add);
        var consumer = new FoodTableSyncConsumer(refresh, views, json);
        assertThat(consumer.handlerId()).isEqualTo(FoodOutboxRouting.TABLE_SYNC_HANDLER);
        var events = List.<Object>of(
                new CheckChanged("E", "A", "CHECK1", "SETTLING", 2, null, null, null, null, List.of(), List.of()),
                new DiningOrderChanged("E", "A", "CHECK1", "B1", null, "RETURN_APPROVED", 1, List.of()),
                new DiningOrderAccepted("B1", "E", "A", "CHECK1", null, null, null, "DINE_IN", Instant.EPOCH),
                new DiningServiceEvent("EV", "E", "A", "B1", null, null, null, null, "HOT", "MAKE", 1, "READY",
                        BigDecimal.ONE, null, null, Instant.EPOCH),
                new DiningServiceEvent("EV2", "E", "A", "PICKUP", null, null, null, null, "HOT", "MAKE", 1,
                        "READY", BigDecimal.ONE, null, null, Instant.EPOCH),
                new DiningSettlementChanged("E", "A", "CHECK1", "S1", "SO1", "SETTLED"),
                new FoodCartChanged("E", "A", "CHECK1", "CART1", "LINE_CHANGED", 3, null),
                new FoodSessionChanged("E", "A", null, "T1", "G1", "JOINED"),
                new FoodSessionChanged("E", "A", "CHECK1", "T1", "G2", "LEFT"),
                new DiningOrderPlaced("E", "A", "B9", "T2", "DINE_IN", "SO9", "PLACED"));
        var types = List.of("FOOD_CHECK_CHANGED", "DINING_ORDER_CHANGED", "DINING_ORDER_ACCEPTED",
                "DINING_SERVICE_EVENT", "DINING_SERVICE_EVENT", DiningSettlementChanged.TYPE, FoodCartChanged.TYPE,
                FoodSessionChanged.TYPE, FoodSessionChanged.TYPE, DiningOrderPlaced.TYPE);
        for (int i = 0; i < events.size(); i++) {
            assertThat(consumer.supports(types.get(i))).isTrue();
            consumer.handle(new OutboxEnvelope("N" + i, "PLATFORM", "N" + i, "X", "X", types.get(i), 1, "S", 0,
                    json.writeValueAsString(events.get(i)), Instant.EPOCH));
        }
        assertThat(seen).allSatisfy(s -> {
            assertThat(s.kind()).isEqualTo(FoodDeviceRefresh.TABLE);
            assertThat(s.storeNo()).isEqualTo("A");
        });
        // 查不到预点单也查不到桌、又认不出是外带的：不发
        assertThat(seen).extracting(Signal::refs).containsExactly(
                List.of("CHECK:CHECK1"), List.of("CHECK:CHECK1"), List.of("CHECK:CHECK1"), List.of("CHECK:CHECK1"),
                List.of("CHECK:CHECK1"), List.of("CHECK:CHECK1"), List.of("TABLE:T1", "SESSION:G1"),
                List.of("CHECK:CHECK1", "TABLE:T1", "SESSION:G2"), List.of("TABLE:T2"));
        // 查批次失败也不交回重试：信号靠兜底刷新补
        when(views.checkOfBatch(anyString(), anyString())).thenThrow(new IllegalStateException("offline"));
        consumer.handle(new OutboxEnvelope("N9", "PLATFORM", "N9", "X", "X", "DINING_SERVICE_EVENT", 1, "S", 0,
                json.writeValueAsString(events.get(3)), Instant.EPOCH));
        assertThat(seen).hasSize(9);
        assertThat(consumer.supports("DINING_CUSTODY_HANDOVER")).isFalse();
    }

    @Test
    void prepaidDineInBatchesRefreshTheirFrozenTable() {
        var json = JsonMapper.builder().build();
        var views = mock(FoodTableViewService.class);
        when(views.checkOfBatch("E", "B7")).thenReturn(null);
        when(views.tableOfBatch("E", "B7")).thenReturn("T7");
        var refresh = new InProcessFoodDeviceRefresh();
        var seen = new ArrayList<Signal>();
        refresh.listen(seen::add);
        var consumer = new FoodTableSyncConsumer(refresh, views, json);
        consumer.handle(new OutboxEnvelope("P1", "PLATFORM", "P1", "X", "X", "DINING_ORDER_ACCEPTED", 1, "S", 0,
                json.writeValueAsString(new DiningOrderAccepted("B7", "E", "A", null, null, null, null, "DINE_IN",
                        Instant.EPOCH)), Instant.EPOCH));
        consumer.handle(new OutboxEnvelope("P2", "PLATFORM", "P2", "X", "X", "DINING_SERVICE_EVENT", 1, "S", 0,
                json.writeValueAsString(new DiningServiceEvent("EV7", "E", "A", "B7", null, null, null, null, "HOT",
                        "MAKE", 1, "READY", BigDecimal.ONE, null, null, Instant.EPOCH)), Instant.EPOCH));
        // 先付堂食的结帐单也没有预点单，带批次号：同样按批次冻结的桌号刷新
        consumer.handle(new OutboxEnvelope("P3", "PLATFORM", "P3", "X", "X", DiningSettlementChanged.TYPE, 1, "S", 0,
                json.writeValueAsString(new DiningSettlementChanged("E", "A", null, "S7", "SO7", "SETTLED", "B7")),
                Instant.EPOCH));
        // 退菜变化也没有预点单
        consumer.handle(envelope("P4", "DINING_ORDER_CHANGED", json.writeValueAsString(
                new DiningOrderChanged("E", "A", null, "B7", null, "RETURN_APPROVED", 1, List.of()))));
        assertThat(seen).hasSize(4).extracting(Signal::refs).containsOnly(List.of("TABLE:T7"));
    }

    /** 自取、外送没有预点单也没有桌：受理、下单与撤单、退菜、出品进度各发一次本店的信号，不带单号桌号。 */
    @Test
    void takeawayBatchesRefreshTheWholeStoreOnce() {
        var json = JsonMapper.builder().build();
        for (String fulfillment : List.of("PICKUP", "DELIVERY")) {
            var views = mock(FoodTableViewService.class);
            when(views.fulfillmentOfBatch("E", "B8")).thenReturn(fulfillment);
            var refresh = new InProcessFoodDeviceRefresh();
            var seen = new ArrayList<Signal>();
            refresh.listen(seen::add);
            var consumer = new FoodTableSyncConsumer(refresh, views, json);
            consumer.handle(envelope("W1", "DINING_ORDER_ACCEPTED", json.writeValueAsString(
                    new DiningOrderAccepted("B8", "E", "A", null, null, null, null, fulfillment, Instant.EPOCH))));
            consumer.handle(envelope("W2", DiningOrderPlaced.TYPE, json.writeValueAsString(
                    new DiningOrderPlaced("E", "A", "B8", null, fulfillment, "SO8", "PLACED"))));
            // 这两种事件自己带着取餐方式，不用问餐饮核心
            verifyNoInteractions(views);
            consumer.handle(envelope("W3", "DINING_ORDER_CHANGED", json.writeValueAsString(
                    new DiningOrderChanged("E", "A", null, "B8", null, "RETURN_APPROVED", 1, List.of()))));
            consumer.handle(envelope("W4", "DINING_SERVICE_EVENT", json.writeValueAsString(service("B8"))));
            assertThat(seen).hasSize(4).containsOnly(Signal.table("E", "A", List.of()));
        }
    }

    /** 堂食一时查不到桌、餐饮核心不通：不能变成整店刷。 */
    @Test
    void aDineInBatchWithoutATableNeverRefreshesTheWholeStore() {
        var json = JsonMapper.builder().build();
        var views = mock(FoodTableViewService.class);
        when(views.fulfillmentOfBatch("E", "B7")).thenReturn("DINE_IN");
        when(views.fulfillmentOfBatch("E", "DOWN")).thenThrow(new IllegalStateException("offline"));
        var refresh = new InProcessFoodDeviceRefresh();
        var seen = new ArrayList<Signal>();
        refresh.listen(seen::add);
        var consumer = new FoodTableSyncConsumer(refresh, views, json);
        for (String batch : List.of("B7", "GONE", "DOWN")) {
            consumer.handle(envelope("X1", "DINING_ORDER_ACCEPTED", json.writeValueAsString(
                    new DiningOrderAccepted(batch, "E", "A", null, null, null, null, "DINE_IN", Instant.EPOCH))));
            consumer.handle(envelope("X2", DiningOrderPlaced.TYPE, json.writeValueAsString(
                    new DiningOrderPlaced("E", "A", batch, null, "DINE_IN", "SO7", "CANCELLED"))));
            consumer.handle(envelope("X3", "DINING_ORDER_CHANGED", json.writeValueAsString(
                    new DiningOrderChanged("E", "A", null, batch, null, "RETURN_APPROVED", 1, List.of()))));
            consumer.handle(envelope("X4", "DINING_SERVICE_EVENT", json.writeValueAsString(service(batch))));
        }
        assertThat(seen).isEmpty();
    }

    private static DiningServiceEvent service(String batch) {
        return new DiningServiceEvent("EV-" + batch, "E", "A", batch, null, null, null, null, "HOT", "MAKE", 1,
                "READY", BigDecimal.ONE, null, null, Instant.EPOCH);
    }

    /** 先付共用车按桌推；换桌两张桌都推；沽清推整店的菜单信号。早先没有桌号的购物车事件照样读得进来。 */
    @Test
    void prepayCartTableMoveAndSoldOutReachTheirScreens() {
        var json = JsonMapper.builder().build();
        var refresh = new InProcessFoodDeviceRefresh();
        var seen = new ArrayList<Signal>();
        refresh.listen(seen::add);
        var consumer = new FoodTableSyncConsumer(refresh, mock(FoodTableViewService.class), json);
        consumer.handle(envelope("Q1", FoodCartChanged.TYPE, json.writeValueAsString(
                new FoodCartChanged("E", "A", null, "CART7", "LINE_CHANGED", 1, "T7"))));
        consumer.handle(envelope("Q2", FoodCartChanged.TYPE, "{\"entityNo\":\"E\",\"storeNo\":\"A\","
                + "\"checkNo\":\"C1\",\"cartNo\":\"CART1\",\"action\":\"CLEARED\",\"version\":2}"));
        consumer.handle(envelope("Q3", FoodPrepayTableMoved.TYPE, json.writeValueAsString(
                new FoodPrepayTableMoved("E", "A", "MV1", List.of("B7"), "T7", "T8"))));
        consumer.handle(envelope("Q4", FoodSalesRestrictionChanged.TYPE, json.writeValueAsString(
                new FoodSalesRestrictionChanged("E", "A", "FSRS1", "SKU1", "SOLD_OUT", "CREATE", 0))));
        assertThat(seen).extracting(Signal::kind).containsExactly(FoodDeviceRefresh.TABLE, FoodDeviceRefresh.TABLE,
                FoodDeviceRefresh.TABLE, FoodDeviceRefresh.MENU);
        assertThat(seen).extracting(Signal::refs).containsExactly(List.of("TABLE:T7"), List.of("CHECK:C1"),
                List.of("TABLE:T7", "TABLE:T8"), List.of());
        assertThat(seen).extracting(Signal::storeNo).containsOnly("A");
    }

    /** 先付换桌也让厨显刷新，票上的桌号才会换。 */
    @Test
    void prepayTableMoveRefreshesTheKitchen() {
        var json = JsonMapper.builder().build();
        var refresh = new InProcessFoodDeviceRefresh();
        var seen = new ArrayList<Signal>();
        refresh.listen(seen::add);
        var consumer = new DiningKdsEventConsumer(refresh, json);
        assertThat(consumer.supports(FoodPrepayTableMoved.TYPE)).isTrue();
        consumer.handle(new OutboxEnvelope("M1", "PLATFORM", "M1", "FOOD_TABLE", "T7", FoodPrepayTableMoved.TYPE, 1,
                "S", 0, json.writeValueAsString(
                        new FoodPrepayTableMoved("E", "A", "MV1", List.of("B7"), "T7", "T8")), Instant.EPOCH));
        assertThat(seen).containsExactly(new Signal("E", "A", FoodDeviceRefresh.KITCHEN, List.of()));
    }

    private static OutboxEnvelope envelope(String no, String type, String payload) {
        return new OutboxEnvelope(no, "PLATFORM", no, "X", "X", type, 1, "S", 0, payload, Instant.EPOCH);
    }

    /** 广播时信号经 JSON 过一遍：新加的 refs 要带过去；旧实例发来的没有 refs，读进来是空。 */
    @Test
    void signalRoundTripsThroughBrokerJson() {
        var json = JsonMapper.builder().build();
        var table = Signal.table("E", "A", List.of("CHECK:C1", "TABLE:T1"));
        assertThat(json.readValue(json.writeValueAsString(table), Signal.class)).isEqualTo(table);
        var legacy = json.readValue(
                "{\"entityNo\":\"E\",\"storeNo\":\"A\",\"kind\":\"KITCHEN\",\"stationNos\":[\"HOT\"]}", Signal.class);
        assertThat(legacy.refs()).isEmpty();
        assertThat(legacy.stationNos()).containsExactly("HOT");
    }

    @Test
    void routingDeliversTheTableEventsToTheSyncConsumer() {
        for (String type : List.of("FOOD_CHECK_CHANGED", "DINING_ORDER_CHANGED", "DINING_ORDER_ACCEPTED",
                "DINING_SERVICE_EVENT", DiningSettlementChanged.TYPE, FoodCartChanged.TYPE, FoodSessionChanged.TYPE,
                DiningOrderPlaced.TYPE, FoodPrepayTableMoved.TYPE, FoodSalesRestrictionChanged.TYPE)) {
            assertThat(FoodOutboxRouting.DELIVERY_TARGETS.get(type)).containsKey(FoodOutboxRouting.TABLE_SYNC_HANDLER);
            assertThat(FoodOutboxRouting.ARCHIVE_ONLY).doesNotContain("PLATFORM:" + type);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class TableHost {
        @Bean
        FoodTableViewService views() {
            return mock(FoodTableViewService.class);
        }

        @Bean
        FoodDeviceRefresh refresh() {
            return new InProcessFoodDeviceRefresh();
        }

        @Bean(destroyMethod = "shutdown")
        FoodTableStreamTransportImpl tableStreams(FoodTableViewService v, FoodDeviceRefresh r) {
            return new FoodTableStreamTransportImpl(v, r, 1);
        }

        @Bean
        MpTableController tableController(FoodTableViewService v, FoodTableStreamTransportImpl s) {
            return new MpTableController(v, s);
        }

        @Bean
        MpServiceCallController serviceCallController(ObjectProvider<FoodServiceCallService> calls) {
            return new MpServiceCallController(calls);
        }

        @Bean
        BizCheckStreamController checkStreamController(
                FoodTableStreamTransportImpl s, StoreDirectoryPort d, FoodRequestScopeValidator v) {
            return new BizCheckStreamController(s, d, v);
        }
    }
}

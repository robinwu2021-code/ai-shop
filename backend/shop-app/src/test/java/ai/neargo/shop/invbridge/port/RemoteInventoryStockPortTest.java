package ai.neargo.shop.invbridge.port;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryConsole;
import ai.neargo.inventory.client.InventoryHostApi;
import ai.neargo.inventory.client.InventoryReservationApi;
import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.inventory.client.InventoryStockApi;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.invbridge.IndustryDemandPlans;
import ai.neargo.shop.invbridge.InvMirrorEvent;
import ai.neargo.shop.invbridge.InventoryLifecycleCommand;
import ai.neargo.shop.invbridge.RemoteInventoryLifecycleConsumer;
import ai.neargo.shop.product.service.PresaleStockService;
import ai.neargo.shop.spi.product.InventoryProductPort;
import ai.neargo.shop.spi.product.StockDispositionContract;
import ai.neargo.shop.spi.product.StockDispositionPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.product.StockPort.SkuQty;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.mapper.TradeMappers.AfterSaleMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** TDD-进销存独立服务与多业态 §2.30：远程形态 + INVENTORY 的 {@code StockPort}、付款分配命令、原单处置（客户端 mock）。 */
class RemoteInventoryStockPortTest {

    private InventoryReservationClient reservations;
    private InventoryClient client;
    private InventoryProductPort products;
    private AfterSaleMapper afterSales;
    private OutboxEventBus events;
    private StockPort storeStock;
    private InventoryConsole console;
    private RemoteInventoryStockPort port;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        reservations = mock(InventoryReservationClient.class);
        client = mock(InventoryClient.class);
        when(client.reservations()).thenReturn(reservations);
        products = mock(InventoryProductPort.class);
        when(products.entityOfSkus(anyCollection())).thenReturn(Map.of("SKU-A", "M1", "SKU-B", "M2"));
        afterSales = mock(AfterSaleMapper.class);
        OrdAfterSale as = new OrdAfterSale();
        as.setAfterSaleNo("AS-1");
        as.setPayGroupNo("ORD-1");
        as.setEntityNo("M1");
        when(afterSales.selectList(any())).thenReturn(List.of(as));
        events = mock(OutboxEventBus.class);
        storeStock = mock(StockPort.class);
        console = mock(InventoryConsole.class);
        when(reservations.console(anyString(), eq("SYSTEM:order"))).thenReturn(console);
        var presale = mock(PresaleStockService.class);   // 没有预售的单
        when(presale.releaseTo(anyString(), any()))
                .thenAnswer(i -> new PresaleStockService.Split(i.getArgument(1), List.of()));
        port = new RemoteInventoryStockPort(client, products, afterSales, null, events,
                mock(ObjectProvider.class), storeStock, mock(ObjectProvider.class), presale,
                mock(PresaleArrivals.class), new StoreLocations(reservations));
    }

    private void managed(boolean managed) {
        when(products.skus("M1", List.of("SKU-A"))).thenReturn(List.of(new InventoryProductPort.SkuFact(
                1L, "SKU-A", "G-1", "M1", "", "PCS", 0)));
        when(products.isManaged("M1", "G-1")).thenReturn(managed);
    }

    private void verifyLocationAsked(String store, int times) {
        verify(console, times(times)).get(eq("/stock/summary"), eq(Map.of("storeRef", store)), eq(JsonNode.class));
    }

    @Test
    @DisplayName("★★★ 新门店：改库存、占库存之前先把库位建出来，建过不再问；没建成就不往下走，下次重来")
    void storeLocationIsCreatedBeforeItIsUsed() {
        managed(true);
        when(console.get(eq("/stock/summary"), eq(Map.of("storeRef", "S1")), eq(JsonNode.class)))
                .thenThrow(InventoryException.of(InventoryError.UNAVAILABLE)).thenReturn(null);
        assertThatThrownBy(() -> port.setOnHand("SKU-A", "S1", 5, "OTHER")).isInstanceOf(BizException.class);
        verify(reservations, never()).setOnHand(anyString(), anyString(), any());

        port.setOnHand("SKU-A", "S1", 5, "OTHER");
        port.lock("ORD-1", List.of(new SkuQty("SKU-A", 1, "S1")));
        verifyLocationAsked("S1", 2);
        port.lock("ORD-2", List.of(new SkuQty("SKU-A", 1, "S2")));
        verifyLocationAsked("S2", 1);
    }

    @Test
    @DisplayName("★★★ 改库存：服务上没有这件货要报错，不能回成功；建商品时不连服务，初始库存跟着事件走；不记库存的货不发")
    void onHandReportsWhatDidNotHappen() {
        managed(true);
        doThrow(InventoryException.of(InventoryError.NOT_FOUND, "itemRef"))
                .when(reservations).setOnHand(eq("M1"), anyString(), any());
        assertThatThrownBy(() -> port.setOnHand("SKU-A", "S1", 5, "OTHER"))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        port.seedOnHand("SKU-A", "S1", 5, "OTHER");
        verify(reservations, times(1)).setOnHand(eq("M1"), anyString(), any());

        managed(false);
        port.setOnHand("SKU-A", "S1", 5, "OTHER");
        verify(reservations, times(1)).setOnHand(eq("M1"), anyString(), any());
    }

    @Test
    @DisplayName("★★ 开门店库存：照旧在门店交易库开那一行，不发给服务")
    void startingStoreStockStaysInTheTradeDatabase() {
        port.startStoreStock("M1", "S1", "SKU-A");
        verify(storeStock).startStoreStock("M1", "S1", "SKU-A");
        verifyNoMoreInteractions(storeStock, reservations);
    }

    @Test
    @DisplayName("★★★ AC-74：锁货按商家分组各一笔预留（SKU 号 / 门店号 / 履约单），幂等键由订单 + 商家 + 行稳定派生；权威是 INVENTORY")
    void lockReservesPerMerchantWithStableKeys() {
        List<SkuQty> items = List.of(new SkuQty("SKU-A", 2, "S1", "F-1", 2), new SkuQty("SKU-B", 1, "S2", "F-2", 2));
        assertThat(port.lock("ORD-1", items)).isEmpty();
        assertThat(port.lock("ORD-1", items)).isEmpty();

        ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<InventoryReservationApi.Reserve> bodies = ArgumentCaptor.forClass(InventoryReservationApi.Reserve.class);
        verify(reservations, times(2)).reserve(eq("M1"), eq("SYSTEM:order"), keys.capture(), bodies.capture());
        assertThat(keys.getAllValues()).hasSize(2).allMatch(k -> k.startsWith("reserve:") && k.length() <= 64);
        assertThat(keys.getAllValues().get(0)).isEqualTo(keys.getAllValues().get(1));
        InventoryReservationApi.Reserve body = bodies.getValue();
        assertThat(body.ref()).isEqualTo("ORD-1");
        assertThat(body.lifecycleVersion()).isEqualTo(2);
        assertThat(body.lines()).containsExactly(new InventoryReservationApi.Line(null, null, "SKU-A", "S1", 2, "F-1"));
        verify(reservations, times(2)).reserve(eq("M2"), anyString(), anyString(), any());
        // 换了行（只锁付费件再试）是另一条命令
        port.lock("ORD-1", List.of(new SkuQty("SKU-A", 1, "S1", "F-1", 2)));
        verify(reservations, times(3)).reserve(eq("M1"), anyString(), keys.capture(), any());
        assertThat(keys.getValue()).isNotEqualTo(keys.getAllValues().get(0));
        assertThat(port.stockAuthority()).isEqualTo("INVENTORY");
    }

    @Test
    @DisplayName("★★★ AC-80：服务不可用 → 锁货抛错拒单，已在服务上占的那家撤回；没有归属商家的 SKU 不下单")
    void lockIsAllOrNothingAndRejectsWhenServiceIsDown() {
        when(reservations.reserve(eq("M2"), anyString(), anyString(), any()))
                .thenThrow(InventoryException.of(InventoryError.UNAVAILABLE, "circuit_open"));
        assertThatThrownBy(() -> port.lock("ORD-2", List.of(new SkuQty("SKU-A", 1, "S1"), new SkuQty("SKU-B", 1, "S2"))))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
        verify(reservations).cancel("M1", "SYSTEM:order", "ORD-2");

        when(reservations.reserve(eq("M1"), anyString(), anyString(), any()))
                .thenThrow(InventoryException.of(InventoryError.STOCK_SHORT));
        assertThatThrownBy(() -> port.lock("ORD-3", List.of(new SkuQty("SKU-A", 9, "S1"))))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.STOCK_SHORT_ITEMS));

        assertThatThrownBy(() -> port.lock("ORD-4", List.of(new SkuQty("SKU-NOPE", 1))))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    @DisplayName("★★★ AC-75：v1 付款提交、v2 付款落 ALLOCATE 发件箱命令；按单号释放失败不挡关单；取消 / 分配 / 出库 / 部分释放转服务")
    void lifecycleActionsGoToTheService() {
        port.confirm("ORD-1", 1);
        verify(reservations).commitByRef("SYSTEM:order", "ORD-1");

        port.confirm("ORD-5", 2);
        ArgumentCaptor<InventoryLifecycleCommand> command = ArgumentCaptor.forClass(InventoryLifecycleCommand.class);
        verify(events).publish(command.capture());
        assertThat(command.getValue().eventType()).isEqualTo(InvMirrorEvent.ALLOCATE);
        assertThat(command.getValue().ref()).isEqualTo("ORD-5");
        verify(reservations, never()).commitByRef(anyString(), eq("ORD-5"));

        doThrow(InventoryException.of(InventoryError.UNAVAILABLE)).when(reservations).releaseByRef(anyString(), anyString());
        port.release("ORD-6");

        port.release("ORD-7", List.of(new SkuQty("SKU-B", 1, "S2")));
        verify(reservations).cancel("M2", "SYSTEM:order", "ORD-7");
        port.allocatePaid("ORD-8");
        verify(reservations).allocatePaidByRef("SYSTEM:order", "ORD-8");
        port.issue("F-8", "ORD-8");
        verify(reservations).issueByFulfillment("SYSTEM:order", "F-8");
        port.releaseAllocated("F-9", "ORD-9");
        verify(reservations).releaseAllocatedByFulfillment("SYSTEM:order", "F-9");
        port.releaseAllocatedTo("F-9", "ORD-9", List.of(new SkuQty("SKU-A", 1)));
        verify(reservations).releaseAllocatedTo(eq("M1"), eq("SYSTEM:order"), eq("ORD-9"),
                eq(new InventoryStockApi.ReleaseTo("F-9", List.of(new InventoryStockApi.Target(null, "SKU-A", 1)))));
    }

    @Test
    @DisplayName("★★★ AC-77：线上单退货按原单回补（键 = 用途号 + 商家），商家订单号不发给服务；一次回补按 SKU 所属商家分开")
    void restoreByOriginal() {
        assertThat(port.restoreOriginal("AS-1", "ORD-1", "F-1", List.of(new SkuQty("SKU-A", 1, "S1"))))
                .isEqualTo(StockPort.RestoreResult.COMPLETED);
        ArgumentCaptor<InventoryStockApi.Restore> body = ArgumentCaptor.forClass(InventoryStockApi.Restore.class);
        verify(reservations).restore(eq("M1"), eq("SYSTEM:order"), eq(ServiceStockRoute.key("restore", "AS-1", "M1")),
                body.capture());
        assertThat(body.getValue().originalRef()).isEqualTo("ORD-1");
        assertThat(body.getValue().lines()).containsExactly(
                new InventoryReservationApi.Line(null, null, "SKU-A", "S1", 1, null));

        assertThat(port.restoreOriginal("PRF-AS-1", "ORD-1", "F-2", List.of(new SkuQty("SKU-B", 1, "S2"))))
                .isEqualTo(StockPort.RestoreResult.COMPLETED);
        verify(reservations).restore(eq("M2"), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("★★★ AC-76：退货收货按售后单的商家转服务（键 = 收货单 + 商家）；状态按 RR- 前缀找回商家，认不出的不归库存管")
    void receiveReturnAndStatus() {
        port.receiveReturn("RR-AS-1", "AS-1", "ORD-1", "F-1",
                List.of(new StockPort.ReturnLine("SKU-A", 1, StockPort.ReturnQuality.UNSALEABLE)));
        verify(reservations).receiveReturn(eq("M1"), eq("SYSTEM:order"),
                eq(ServiceStockRoute.key("return", "RR-AS-1", "M1")),
                eq(new InventoryStockApi.ReturnReceipt("RR-AS-1", "AS-1", "ORD-1", "F-1",
                        List.of(new InventoryStockApi.ReturnLine("SKU-A", 1, "UNSALEABLE")))));

        when(reservations.returnReceipt("M1", "RR-AS-1")).thenReturn(new InventoryStockApi.Receipt("RR-AS-1", "COMPLETED"));
        assertThat(port.returnReceiptStatus("RR-AS-1")).isEqualTo("COMPLETED");
        assertThat(port.returnReceiptStatus("OTHER-1")).isEqualTo("NOT_TRACKED");
    }

    @Test
    @DisplayName("★★ 加购可售量走服务 stock-at；服务上没有这件 0、服务不可用不拦")
    void sellableReadsServiceAvailability() {
        InventoryClient.Session session = mock(InventoryClient.Session.class);
        when(client.owner("M1", null, "SYSTEM")).thenReturn(session);
        when(session.stockAt("S1", List.of("SKU-A")))
                .thenReturn(List.of(new InventoryHostApi.StockAtRow("SKU-A", 6, 2, 0, 4, 3)));
        assertThat(port.sellable("SKU-A", "S1")).isEqualTo(4);
        when(session.stockAt("S9", List.of("SKU-A"))).thenReturn(List.of());
        assertThat(port.sellable("SKU-A", "S9")).isZero();
        when(session.stockAt("S2", List.of("SKU-A"))).thenThrow(InventoryException.of(InventoryError.UNAVAILABLE));
        assertThat(port.sellable("SKU-A", "S2")).isEqualTo(Integer.MAX_VALUE);
        assertThat(port.sellable("SKU-NOPE", "S1")).isZero();
    }

    @Test
    @DisplayName("★★★ AC-75：付款分配命令送到服务；服务不可用就抛、留给发件箱重投")
    void allocateCommandReachesTheService() {
        var consumer = new RemoteInventoryLifecycleConsumer(reservations, JsonMapper.builder().build(),
                mock(IndustryDemandPlans.class));
        SysOutbox event = new SysOutbox();
        event.setEventType(InvMirrorEvent.ALLOCATE);
        event.setPayload("{\"type\":\"INV_MIRROR_ALLOCATE\",\"ref\":\"ORD-5\",\"items\":[],\"orderNo\":\"ORD-5\"}");
        assertThat(consumer.supports(InvMirrorEvent.ALLOCATE)).isTrue();
        assertThat(consumer.supports(InvMirrorEvent.COMMIT)).isFalse();
        consumer.consume(event);
        verify(reservations).allocatePaidByRef("SYSTEM:order", "ORD-5");

        doThrow(InventoryException.of(InventoryError.UNAVAILABLE)).when(reservations).allocatePaidByRef(anyString(), anyString());
        assertThatThrownBy(() -> consumer.consume(event)).isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("★★★ 按需求计划占的先付单：付清分配计划、关单落可重投的撤回命令，都不走按单号的整件预留")
    void plannedPrepayOrderAllocatesAndWithdrawsItsOwnPlan() {
        var plans = mock(IndustryDemandPlans.class);
        when(plans.allocatePaid("ORD-7")).thenReturn(true);
        when(plans.planned("ORD-7")).thenReturn(true);
        var consumer = new RemoteInventoryLifecycleConsumer(reservations, JsonMapper.builder().build(), plans);
        SysOutbox event = new SysOutbox();
        event.setEventType(InvMirrorEvent.ALLOCATE);
        event.setPayload("{\"ref\":\"ORD-7\"}");
        consumer.consume(event);
        verify(reservations, never()).allocatePaidByRef(anyString(), anyString());

        port.demandPlans(plans);
        port.release("ORD-7");
        verify(events).publish(new InventoryLifecycleCommand(InvMirrorEvent.RELEASE, "ORD-7", List.of(), "ORD-7"));
        verify(reservations, never()).releaseByRef(anyString(), anyString());

        event.setEventType(InvMirrorEvent.RELEASE);
        assertThat(consumer.supports(InvMirrorEvent.RELEASE)).isTrue();
        consumer.consume(event);
        verify(plans).withdraw("ORD-7");
    }

    @Test
    @DisplayName("★★★ AC-78：原单处置经服务 —— 判定原样带回、证据按商城契约拼；本商家没有这张原单 = 原单缺失")
    void dispositionMapsServiceVerdicts() {
        var needs = StockDispositionContract.needs(List.of(new SkuQty("SKU-A", 2, "S1", "F-1", 1)));
        var original = new StockDispositionPort.Original("MAIN", "M1", "ORD-1", "INVENTORY", 1,
                StockDispositionContract.manifestHash(needs), needs);
        String reservationOp = StockDispositionContract.reservationOperationNo(original);
        String operation = StockDispositionContract.operationNo(original);
        var disposition = new RemoteReservationDisposition(reservations, JsonMapper.builder().build());
        var line = new InventoryStockApi.VerdictLine("RS-1:1", "SKU-A", "S1", "F-1", "OWN-1", "ITM-1", "LOC-1",
                2, 0, 0, 0, 1, "RESERVED");

        when(reservations.holdCheck(eq("M1"), eq("ORD-1"), any()))
                .thenReturn(new InventoryStockApi.Verdict("RESERVED", "RESERVED", null, List.of(line)));
        var held = disposition.observeReservation(new StockDispositionPort.ReservationLookup(original, reservationOp));
        assertThat(held.outcome()).isEqualTo("RESERVED");
        assertThat(held.lines()).singleElement().extracting(StockDispositionPort.OwnerLine::disposition)
                .isEqualTo(StockDispositionPort.CurrentState.RESERVED);
        verify(reservations).holdCheck("M1", "ORD-1",
                new InventoryStockApi.Manifest(1, original.manifestHash()));

        when(reservations.confirmOriginal(eq("M1"), anyString(), eq("ORD-1"), any()))
                .thenReturn(new InventoryStockApi.Verdict("APPLIED", "CONSUMED", null, List.of(line)));
        var applied = disposition.confirmOriginal(new StockDispositionPort.Confirmation(original, operation));
        assertThat(applied.outcome()).isEqualTo(StockDispositionPort.Outcome.APPLIED);
        assertThat(applied.state()).isEqualTo(StockDispositionPort.CurrentState.CONSUMED);
        assertThat(applied.observationHash()).matches("[a-f0-9]{64}");

        when(reservations.disposition(eq("M1"), eq("ORD-1"), any()))
                .thenThrow(InventoryException.of(InventoryError.NOT_FOUND, "original"));
        var missing = disposition.observeOriginal(new StockDispositionPort.Lookup(original, operation));
        assertThat(missing.outcome()).isEqualTo(StockDispositionPort.Outcome.REJECTED);
        assertThat(missing.state()).isEqualTo(StockDispositionPort.CurrentState.MISSING);
        assertThat(missing.reasonCode()).isEqualTo("STOCK_ORIGINAL_MISSING");
        when(reservations.releaseOriginal(eq("M1"), anyString(), eq("ORD-1"), any()))
                .thenThrow(InventoryException.of(InventoryError.NOT_FOUND, "original"));
        assertThat(disposition.releaseOriginal(new StockDispositionPort.ReservationLookup(original, reservationOp))
                .outcome()).isEqualTo("UNKNOWN");
        // 其余失败原样抛：由 OriginalStockDispositionPort 记成库存方不可用
        when(reservations.holdCheck(eq("M1"), eq("ORD-2"), any())).thenThrow(InventoryException.of(InventoryError.UNAVAILABLE));
        var other = new StockDispositionPort.Original("MAIN", "M1", "ORD-2", "INVENTORY", 1,
                StockDispositionContract.manifestHash(needs), needs);
        assertThatThrownBy(() -> disposition.observeReservation(new StockDispositionPort.ReservationLookup(other,
                StockDispositionContract.reservationOperationNo(other)))).isInstanceOf(InventoryException.class);
    }

    @Test
    @DisplayName("★★ AC-77：冻结来源为 INVENTORY 的柜台单退货：商家取自冻结来源")
    void restoreAtServiceUsesFrozenMerchant() {
        assertThat(port.restoreAtService("M2", "AS-9", "ORD-9", List.of(new SkuQty("SKU-A", 1, "S1", "F-1", 1))))
                .isEqualTo(StockPort.RestoreResult.COMPLETED);
        verify(reservations).restore(eq("M2"), anyString(), eq(ServiceStockRoute.key("restore", "AS-9", "M2")), any());
        verify(products, never()).entityOfSkus(List.of("SKU-A"));
        // 没装路由时拒，不悄悄走别的账
        assertThatThrownBy(() -> port.restore("AS-9", "ORD-9", List.of(new SkuQty("SKU-A", 1))))
                .isInstanceOf(IllegalStateException.class);
    }
}

package ai.neargo.shop.paybridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.payclient.port.TaiwanMarketPort;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.biz.PayBizFacade.CollectView;
import ai.neargo.shop.payclient.BizPaymentAppService;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.impl.StoreOrderGate;
import ai.neargo.shop.trade.service.CollectionAttempts;
import ai.neargo.shop.trade.service.StoreOrderSplitService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 订单改造 C4：门店订单出码 / 付款链接 —— ai-shop 校验能收、收多少；收款单号由请求键算出，near-pay 据此幂等。 */
class StoreOrderCollectionServiceTest {

    private final TradeMappers.SubOrderMapper subOrders = mock(TradeMappers.SubOrderMapper.class);
    private final StoreOrderSettlementService settlements = mock(StoreOrderSettlementService.class);
    private final CollectionAttempts attempts = mock(CollectionAttempts.class);
    private final BizPaymentAppService pay = mock(BizPaymentAppService.class);
    private final StoreOrderCollectionService service = new StoreOrderCollectionService(subOrders, settlements,
            new StaticListableBeanFactory(Map.of("a", attempts)).getBeanProvider(CollectionAttempts.class), pay,
            new CashSteps(new TaiwanMarketPort()));
    private OrdSubOrder sub;

    @BeforeEach
    void anUnpaidStoreOrder() {
        sub = new OrdSubOrder();
        sub.setStoreOrderNo("OS1");
        sub.setEntityNo("M1");
        sub.setStoreNo("ST1");
        sub.setStatus(OrdSubOrder.WAIT_PAY);
        sub.setCurrency("TWD");
        sub.setPayAmount(10000L);
        when(subOrders.selectOne(any())).thenReturn(sub);
        when(attempts.begin(anyString(), anyString(), anyString(), anyString(), anyString(), anyLong(), anyString(), any(), any()))
                .thenAnswer(a -> new CollectionAttempts.Begun(a.getArgument(4), false, null, null));
        when(settlements.paidMinor("M1", "ST1", "OS1", "TWD")).thenReturn(3000L);
        when(pay.collectStoreOrder(anyString(), anyLong(), anyString(), anyString(), any(), anyString(), any()))
                .thenReturn(new CollectView("PO1", "tok", 1L, "https://x/c/tok", 7000L, "TWD", "S", "S"));
    }

    private static StoreOrderCollectionService.Create req(String key, Long amount) {
        return new StoreOrderCollectionService.Create("OS1", "QR", key, amount, null);
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    @Test
    void merchantLookupUsesExplicitOwnershipAndRestoresCallerScope() {
        DataScopeContext.set(LoginUser.merchantByUser("U-CASHIER", "店員").dataScope());
        try {
            when(subOrders.selectOne(any())).thenAnswer(call -> {
                var query = (com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<?>) call.getArgument(0);
                assertThat(query.getSqlSegment()).contains("tenant_no", "entity_no", "store_no", "store_order_no", "admission_kind");
                assertThat(query.getParamNameValuePairs().values()).contains("MAIN", "M1", "ST1", "OS1");
                return DataScopeContext.isSkipped() ? sub : null;
            });
            service.create("M1", "ST1", req("REQ-00000001", 7000L));
            assertThat(DataScopeContext.isSkipped()).isFalse();
            assertCode(() -> service.create("M1", "ST1", req("REQ-00000002", 9000L)),
                    ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE);
        } finally {
            DataScopeContext.clear();
        }
    }

    @Test
    void collectsTheRemainingDueWithAStableOutOrderNo() {
        service.create("M1", "ST1", req("REQ-00000001", null));
        service.create("M1", "ST1", req("REQ-00000001", 7000L));

        String out = StoreOrderCollectionService.outOrderNo("ST1", "OS1", "REQ-00000001");
        verify(pay, org.mockito.Mockito.times(2)).collectStoreOrder("ST1", 7000L, "OS1", "QR", null, out, null);
        assertThat(out).startsWith("SOC").hasSize(32).matches("[A-Z0-9]+");
        assertThat(StoreOrderCollectionService.outOrderNo("ST1", "OS1", "REQ-00000002")).as("换一组码换一个号")
                .isNotEqualTo(out);
        assertThat(StoreOrderCollectionService.outOrderNo("ST2", "OS1", "REQ-00000001")).isNotEqualTo(out);
    }

    /** 28 号 AS1：只按门店订单号找单，合并支付单号不参与匹配 */
    @Test
    @SuppressWarnings("unchecked")
    void looksUpByStoreOrderNoOnly() {
        service.create("M1", "ST1", req("REQ-00000001", null));
        var query = org.mockito.ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.QueryWrapper.class);
        verify(subOrders).selectOne(query.capture());
        assertThat(query.getValue().getSqlSegment()).contains("store_order_no =").doesNotContain("pay_group_no");
        assertThat(query.getValue().getParamNameValuePairs()).containsValue("OS1");
    }

    /** 这一份已收成后同一请求重送：回原收款，不再出码，也不看订单现在还欠多少（TDD-餐饮分账收款 AC3） */
    @Test
    void replayOfACollectedShareReturnsTheOriginalPayment() {
        String out = StoreOrderCollectionService.outOrderNo("ST1", "OS1", "REQ-00000001");
        when(attempts.collected(out, "OS1", "SPS1")).thenReturn(java.util.Optional.of(new CollectionAttempts.Collected(
                "PO1", 2000L, "TWD", "COLLECT_QR", java.time.Instant.ofEpochMilli(9L))));
        sub.setStatus(OrdSubOrder.COMPLETED);

        var again = service.collection("M1", "ST1", "U1",
                new StoreOrderCollectionService.Create("OS1", "QR", "REQ-00000001", null, null, "SPS1"), null);

        assertThat(again.payOrderNo()).isEqualTo("PO1");
        assertThat(again.status()).isEqualTo("SUCCEEDED");
        assertThat(again.token()).isNull();
        assertThat(again.amountMinor()).isEqualTo(2000L);
        verifyNoInteractions(pay);
    }

    /** 餐饮点餐 M9 步骤 6：带份额编号按份收款 —— 应收是这一份还没收的；没装分帐服务就拒 */
    @Test
    void splitShareCollectsOnlyThatShare() {
        assertCode(() -> service.create("M1", "ST1", new StoreOrderCollectionService.Create("OS1", "QR", "REQ-00000001",
                null, null, "SPS1")), ErrorCode.BAD_REQUEST);
        var split = mock(StoreOrderSplitService.class);
        when(split.shareDue("M1", "ST1", "OS1", "SPS1")).thenReturn(2000L);
        service.setSplits(new StaticListableBeanFactory(Map.of("s", split)).getBeanProvider(StoreOrderSplitService.class));
        when(attempts.begin(anyString(), anyString(), anyString(), anyString(), anyString(), anyLong(), anyString(),
                any(), any(), org.mockito.ArgumentMatchers.eq("SPS1")))
                .thenAnswer(a -> new CollectionAttempts.Begun(a.getArgument(4), false, null, null));
        when(attempts.collected(anyString(), anyString(), anyString())).thenReturn(java.util.Optional.empty());

        service.create("M1", "ST1", new StoreOrderCollectionService.Create("OS1", "QR", "REQ-00000001", null, null, "SPS1"));
        verify(pay).collectStoreOrder("ST1", 2000L, "OS1", "QR", null,
                StoreOrderCollectionService.outOrderNo("ST1", "OS1", "REQ-00000001"), null);
        assertCode(() -> service.create("M1", "ST1", new StoreOrderCollectionService.Create("OS1", "QR", "REQ-00000002",
                7000L, null, "SPS1")), ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE);
    }

    @Test
    void amountOtherThanDueIsRejected() {
        assertCode(() -> service.create("M1", "ST1", req("REQ-00000001", 10000L)), ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE);
        verifyNoInteractions(pay);
    }

    /** ADR-071：出码先占位（单号即尝试号），建成记支付单号；占位被拒（终端收款进行中）就不建单 */
    @Test
    void theCollectionIsRecordedAsAnAttemptBeforeNearPayIsCalled() {
        service.create("M1", "ST1", req("REQ-00000001", null));
        String out = StoreOrderCollectionService.outOrderNo("ST1", "OS1", "REQ-00000001");
        var order = org.mockito.Mockito.inOrder(attempts, pay);
        order.verify(attempts).begin(org.mockito.ArgumentMatchers.eq("M1"), org.mockito.ArgumentMatchers.eq("ST1"),
                org.mockito.ArgumentMatchers.eq("OS1"), org.mockito.ArgumentMatchers.eq("QR"), org.mockito.ArgumentMatchers.eq(out),
                org.mockito.ArgumentMatchers.eq(7000L), org.mockito.ArgumentMatchers.eq("TWD"), any(), any());
        order.verify(pay).collectStoreOrder("ST1", 7000L, "OS1", "QR", null, out, null);
        order.verify(attempts).created(out, "PO1", java.time.Instant.ofEpochMilli(1L));

        when(attempts.begin(anyString(), anyString(), anyString(), anyString(), anyString(), anyLong(), anyString(), any(), any()))
                .thenThrow(BizException.of(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS));
        assertCode(() -> service.create("M1", "ST1", req("REQ-00000002", null)),
                ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS);
        verify(pay, org.mockito.Mockito.times(1)).collectStoreOrder(anyString(), anyLong(), anyString(), anyString(), any(), anyString(), any());
    }

    @Test
    void nearPayRejectionAndUnknownAreRecordedOnTheAttempt() {
        when(pay.collectStoreOrder(anyString(), anyLong(), anyString(), anyString(), any(), anyString(), any()))
                .thenThrow(BizException.of(ErrorCode.PAY_ORDER_STATE));
        assertCode(() -> service.create("M1", "ST1", req("REQ-00000001", null)), ErrorCode.PAY_ORDER_STATE);
        verify(attempts).rejected(any(), org.mockito.ArgumentMatchers.eq("PAY_ORDER_STATE"));

        org.mockito.Mockito.reset(pay);
        when(pay.collectStoreOrder(anyString(), anyLong(), anyString(), anyString(), any(), anyString(), any()))
                .thenThrow(new IllegalStateException("timeout"));
        assertThatThrownBy(() -> service.create("M1", "ST1", req("REQ-00000002", null))).isInstanceOf(IllegalStateException.class);
        verify(attempts).unknown(StoreOrderCollectionService.outOrderNo("ST1", "OS1", "REQ-00000002"));
    }

    private final ai.neargo.shop.trade.service.StoreOrderService orders = mock(ai.neargo.shop.trade.service.StoreOrderService.class);

    private void quickPayWired() {
        quickPayWired("TWD");
    }

    private void quickPayWired(String currency) {
        var stores = mock(ai.neargo.shop.spi.user.PaymentCollectionFactsPort.class);
        when(stores.storeByNo("ST1")).thenReturn(java.util.Optional.of(
                new ai.neargo.shop.spi.user.PaymentCollectionFactsPort.StoreFact(1, "MAIN", "ST1", "M1", "TW")));
        var market = mock(ai.neargo.shop.spi.pay.MarketPort.MarketBrief.class);
        when(market.currency()).thenReturn(currency);
        var markets = mock(ai.neargo.shop.spi.pay.MarketPort.class);
        when(markets.find("TW")).thenReturn(java.util.Optional.of(market));
        var beans = new StaticListableBeanFactory(Map.of("o", orders, "s", stores, "m", markets));
        service.setQuickPay(beans.getBeanProvider(ai.neargo.shop.trade.service.StoreOrderService.class),
                beans.getBeanProvider(ai.neargo.shop.spi.user.PaymentCollectionFactsPort.class),
                beans.getBeanProvider(ai.neargo.shop.spi.pay.MarketPort.class));
        var view = mock(ai.neargo.shop.trade.service.StoreOrderService.StoreSaleView.class);
        when(view.storeOrderNo()).thenReturn("OS1");
        when(orders.create(any(), any())).thenReturn(view);
        when(settlements.paidMinor("M1", "ST1", "OS1", "TWD")).thenReturn(0L);
    }

    private static StoreOrderCollectionService.QuickCollect quick(Long amount, String bizNo, String presentAs) {
        return new StoreOrderCollectionService.QuickCollect(amount, "午餐", 30, bizNo, presentAs, "REQ-QUICK-0001");
    }

    /** 订单领域 C4：「＋收款」先有一张快捷支付单，再按订单出码；重送同一请求是同一张单 */
    @Test
    void quickCollectCreatesAQuickPayOrderFirst() {
        quickPayWired();
        var r = service.collect("M1", "ST1", "U1", quick(10000L, null, null));
        service.collect("M1", "ST1", "U1", quick(10000L, null, null));

        var cmd = org.mockito.ArgumentCaptor.forClass(ai.neargo.shop.trade.service.StoreOrderService.CreateCmd.class);
        verify(orders, org.mockito.Mockito.times(2)).create(any(), cmd.capture());
        var c = cmd.getValue();
        assertThat(c.source().orderKind()).isEqualTo("QUICK_PAY");
        assertThat(c.invoiceTiming()).isNull();
        assertThat(c.lines().get(0).name()).isNull();
        assertThat(c.remark()).isEqualTo("午餐");
        assertThat(c.currency()).isEqualTo("TWD");
        assertThat(c.lines()).singleElement().satisfies(l -> assertThat(l.unitPriceMinor()).isEqualTo(10000));
        assertThat(cmd.getAllValues().get(0).clientOrderNo()).isEqualTo(c.clientOrderNo()).hasSizeLessThanOrEqualTo(64);
        assertThat(List.of(r.storeOrderNo(), r.entry(), r.status(), r.payOrderNo()))
                .containsExactly("OS1", "COLLECT_LINK", "PENDING", "PO1");
        verify(pay, org.mockito.Mockito.never()).collect(any(), any(), any(), any(), any(), any(), any());
        verify(pay, org.mockito.Mockito.times(2)).collectStoreOrder("ST1", 10000L, "OS1", "LINK", 30, r.attemptNo(), "午餐");
    }

    /** A6：带本店门店订单号的「＋收款」收那张单，落收款尝试；带别的业务单号的照旧 */
    @Test
    void quickCollectWithAnOrderNumberCollectsThatOrder() {
        quickPayWired();
        assertThat(service.collect("M1", "ST1", "U1", quick(10000L, "OS1", "QR")).entry()).isEqualTo("COLLECT_QR");
        verify(orders, org.mockito.Mockito.never()).create(any(), any());

        when(subOrders.selectOne(any())).thenReturn(null);
        when(pay.collect(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new CollectView("PO9", "t", 1L, "u", 10000L, "TWD", "S", "S"));
        assertThat(service.collect("M1", "ST1", "U1", quick(10000L, "FD-1", null)).attemptNo()).isNull();
        verify(pay).collect("ST1", 10000L, "午餐", 30, "FD-1", null, "REQ-QUICK-0001");
    }

    /** 后付点菜单由结帐单收：出码、付款链接、「＋收款」都不收，也不当成别的业务单号另建一笔无主的收款 */
    @Test
    void aBatchOrderIsCollectedOnItsBill() {
        quickPayWired();
        sub.setAdmissionKind("LEGACY_FUNDED");
        sub.setCaller("FOOD");
        sub.setOrderKind(OrdSubOrder.DINE_BATCH);
        for (var expected : Map.of("UNPAID", ErrorCode.STORE_ORDER_COLLECT_ON_BILL,
                "PAID", ErrorCode.STORE_ORDER_STATE_INVALID).entrySet()) {
            sub.setPayState(expected.getKey());
            assertCode(() -> service.create("M1", "ST1", req("REQ-00000001", null)), expected.getValue());
            assertCode(() -> service.collect("M1", "ST1", "U1", quick(10000L, "OS1", "QR")), expected.getValue());
        }
        verifyNoInteractions(pay, attempts);
        assertThat(StoreOrderGate.COUNTER_KNOWN).as("查单时认得出来").contains("order_kind = 'DINE_BATCH'");
    }

    @Test
    void quickCollectRejectsWhatCouldNotBeCollectedBeforeCreatingTheOrder() {
        quickPayWired();
        assertCode(() -> service.collect("M1", "ST1", "U1", quick(10050L, null, null)), ErrorCode.BAD_REQUEST);
        assertCode(() -> service.collect("M1", "ST1", "U1", quick(10000L, null, "FAX")), ErrorCode.BAD_REQUEST);
        verify(orders, org.mockito.Mockito.never()).create(any(), any());
    }

    /** 有角分的币种不受整元限制：出码与「＋收款」都照收 */
    @Test
    void otherCurrenciesKeepTheirCents() {
        quickPayWired("CNY");
        sub.setCurrency("CNY");
        sub.setPayAmount(10050L);
        service.create("M1", "ST1", req("REQ-00000001", null));
        service.collect("M1", "ST1", "U1", quick(10050L, null, null));
        verify(orders).create(any(), any());
        verify(pay, org.mockito.Mockito.times(2)).collectStoreOrder(anyString(), org.mockito.ArgumentMatchers.eq(10050L),
                anyString(), anyString(), any(), anyString(), any());
    }

    @Test
    void onlyUnpaidOrdersWithSomethingDueCanCollect() {
        when(settlements.paidMinor("M1", "ST1", "OS1", "TWD")).thenReturn(10000L);
        assertCode(() -> service.create("M1", "ST1", req("REQ-00000001", null)), ErrorCode.STORE_ORDER_STATE_INVALID);

        sub.setStatus(OrdSubOrder.COMPLETED);
        assertCode(() -> service.create("M1", "ST1", req("REQ-00000001", null)), ErrorCode.STORE_ORDER_STATE_INVALID);
        verifyNoInteractions(pay);
    }

    @Test
    void missingOrderOddTwdAndUnknownPresentationAreRejected() {
        when(settlements.paidMinor("M1", "ST1", "OS1", "TWD")).thenReturn(3050L);
        assertCode(() -> service.create("M1", "ST1", req("REQ-00000001", null)), ErrorCode.BAD_REQUEST);
        assertCode(() -> service.create("M1", "ST1", new StoreOrderCollectionService.Create("OS1", "SMS", "REQ-00000001",
                null, null)), ErrorCode.BAD_REQUEST);
        when(subOrders.selectOne(any())).thenReturn(null);
        assertCode(() -> service.create("M1", "ST1", req("REQ-00000001", null)), ErrorCode.NOT_FOUND);
        verifyNoInteractions(pay);
    }
}

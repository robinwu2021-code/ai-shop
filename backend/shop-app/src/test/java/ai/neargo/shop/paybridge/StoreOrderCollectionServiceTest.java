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

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.biz.PayBizFacade.CollectView;
import ai.neargo.shop.payclient.BizPaymentAppService;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.CollectionAttempts;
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
            new StaticListableBeanFactory(Map.of("a", attempts)).getBeanProvider(CollectionAttempts.class), pay);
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
        when(pay.collectStoreOrder(anyString(), anyLong(), anyString(), anyString(), any(), anyString()))
                .thenReturn(new CollectView("PO1", "tok", 1L, "https://x/c/tok", 7000L, "TWD", "S", "S"));
    }

    private static StoreOrderCollectionService.Create req(String key, Long amount) {
        return new StoreOrderCollectionService.Create("OS1", "QR", key, amount, null);
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    @Test
    void collectsTheRemainingDueWithAStableOutOrderNo() {
        service.create("M1", "ST1", req("REQ-00000001", null));
        service.create("M1", "ST1", req("REQ-00000001", 7000L));

        String out = StoreOrderCollectionService.outOrderNo("ST1", "OS1", "REQ-00000001");
        verify(pay, org.mockito.Mockito.times(2)).collectStoreOrder("ST1", 7000L, "OS1", "QR", null, out);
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
        order.verify(pay).collectStoreOrder("ST1", 7000L, "OS1", "QR", null, out);
        order.verify(attempts).created(out, "PO1", java.time.Instant.ofEpochMilli(1L));

        when(attempts.begin(anyString(), anyString(), anyString(), anyString(), anyString(), anyLong(), anyString(), any(), any()))
                .thenThrow(BizException.of(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS));
        assertCode(() -> service.create("M1", "ST1", req("REQ-00000002", null)),
                ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS);
        verify(pay, org.mockito.Mockito.times(1)).collectStoreOrder(anyString(), anyLong(), anyString(), anyString(), any(), anyString());
    }

    @Test
    void nearPayRejectionAndUnknownAreRecordedOnTheAttempt() {
        when(pay.collectStoreOrder(anyString(), anyLong(), anyString(), anyString(), any(), anyString()))
                .thenThrow(BizException.of(ErrorCode.PAY_ORDER_STATE));
        assertCode(() -> service.create("M1", "ST1", req("REQ-00000001", null)), ErrorCode.PAY_ORDER_STATE);
        verify(attempts).rejected(any(), org.mockito.ArgumentMatchers.eq("PAY_ORDER_STATE"));

        org.mockito.Mockito.reset(pay);
        when(pay.collectStoreOrder(anyString(), anyLong(), anyString(), anyString(), any(), anyString()))
                .thenThrow(new IllegalStateException("timeout"));
        assertThatThrownBy(() -> service.create("M1", "ST1", req("REQ-00000002", null))).isInstanceOf(IllegalStateException.class);
        verify(attempts).unknown(StoreOrderCollectionService.outOrderNo("ST1", "OS1", "REQ-00000002"));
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

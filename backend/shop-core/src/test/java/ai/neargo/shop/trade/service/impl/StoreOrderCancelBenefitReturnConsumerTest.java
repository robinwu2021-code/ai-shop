package ai.neargo.shop.trade.service.impl;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.promotion.port.OrderBenefitPortImpl;
import ai.neargo.shop.promotion.service.OrderActivityService;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.service.StoreOrderService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 行业先付单取消后放回优惠：失败要能重投补上；别的单不归它管 */
class StoreOrderCancelBenefitReturnConsumerTest {

    private final SubOrderMapper orders = mock(SubOrderMapper.class);
    private final OrderActivityService activities = mock(OrderActivityService.class);
    private final CouponPort coupons = mock(CouponPort.class);
    private final StoreOrderCancelBenefitReturnConsumer consumer = new StoreOrderCancelBenefitReturnConsumer(orders,
            new OrderBenefitPortImpl(activities, coupons, CashStepsFixture.taiwan(), mock(MemberQueryPort.class)));

    @Test
    @DisplayName("放券那一步没成：异常抛出去让事件重投，再来一次两样都补上")
    void failureIsRedeliveredAndMadeUp() {
        cancelled("FOOD", StoreOrderValues.Admission.LEGACY_FUNDED, 3_000);
        doThrow(new IllegalStateException("会员营销库不可用")).doNothing().when(coupons).release("SO1");
        assertThrows(IllegalStateException.class, this::consume);
        consume();
        verify(activities, times(2)).release("SO1");
        verify(coupons, times(2)).release("SO1");
    }

    @Test
    @DisplayName("活动名额一直放不回：券照样放回，异常仍抛出去让事件重投")
    void theCouponComesBackEvenWhileTheActivityCannot() {
        cancelled("FOOD", StoreOrderValues.Admission.LEGACY_FUNDED, 3_000);
        doThrow(new IllegalStateException("活动名额放不回")).when(activities).release("SO1");
        assertThrows(IllegalStateException.class, this::consume);
        verify(coupons).release("SO1");
    }

    @Test
    @DisplayName("没带优惠的先付单、柜台单、零售线上单、还没转成已取消的：都不放")
    void leavesTheOthersAlone() {
        cancelled("FOOD", StoreOrderValues.Admission.LEGACY_FUNDED, 0);
        consume();
        cancelled("FOOD", StoreOrderServiceImpl.STORE_SALE, 3_000);
        consume();
        cancelled("RETAIL", StoreOrderValues.Admission.LEGACY_FUNDED, 3_000);
        consume();
        when(orders.selectOne(any())).thenReturn(null);
        consume();
        verifyNoInteractions(activities, coupons);
    }

    private void cancelled(String caller, String admission, long discount) {
        var sub = new OrdSubOrder();
        sub.setStoreOrderNo("SO1");
        sub.setCaller(caller);
        sub.setAdmissionKind(admission);
        sub.setOrderKind(StoreOrderService.KIND_NORMAL);
        sub.setDiscountAmount(discount);
        when(orders.selectOne(any())).thenReturn(sub);
    }

    private void consume() {
        consumer.consumePayload("EV1", "SO1", "{}");
    }
}

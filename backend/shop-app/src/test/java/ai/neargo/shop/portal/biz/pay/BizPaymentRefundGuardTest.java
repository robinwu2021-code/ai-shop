package ai.neargo.shop.portal.biz.pay;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.payclient.BizPaymentAppService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** 订单领域 N7：开关打开后，属于门店订单的付款不能再从支付单直接退 */
class BizPaymentRefundGuardTest {

    @Test
    void aPaymentOfAStoreOrderIsRefundedFromTheOrderOnceTheSwitchIsOn() {
        var app = mock(BizPaymentAppService.class);
        var settlements = mock(StoreOrderSettlementService.class);
        when(settlements.orderOfPayment("PYO-ORDER")).thenReturn("OS1");
        var controller = new BizPaymentController(app, null, null, null);
        ReflectionTestUtils.setField(controller, "settlements", settlements);
        ReflectionTestUtils.setField(controller, "orderRefundOnly", true);
        assertThatThrownBy(() -> controller.requestRefund(
                new BizPaymentController.RefundReq("PYO-ORDER", 100L, null, "OUT-1")))
                .isInstanceOfSatisfying(BizException.class, e -> org.assertj.core.api.Assertions.assertThat(e.errorCode())
                        .isEqualTo(ErrorCode.STORE_ORDER_REFUND_REQUIRED));
        verify(app, never()).requestRefund(any(), any(), any(), any(), any());
    }
}

package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.merchant.ManagerGrantPort;
import ai.neargo.shop.storedvalue.service.StoredValuePaymentService;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreOrderRefundService.Leg;
import ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd;
import ai.neargo.shop.trade.service.StoreOrderRefundService.Scope;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 用余额付过的单只能整笔退；从储值付款退、从门店统一退款退，结果一样。 */
class StoredValueRefundTest extends StoredValueOrderScenario {

    @Autowired private StoreOrderRefundService refunds;
    @MockitoBean private ManagerGrantPort grants;

    @Test
    void unified_refund_returns_balance() {
        String order = sale(3000);
        paid(order, 3000);
        refused(ErrorCode.BIZ_ROLE_FORBIDDEN, () -> refunds.refund(new Scope(entity, store, "U1", true, true, false),
                new RefundCmd(order, null, "不要了", id())));
        refused(ErrorCode.SV_PARTIAL_REFUND, () -> refunds.refund(scope(), new RefundCmd(order, 1500L, "退一半", id())));

        var cmd = new RefundCmd(order, null, "不要了", id());
        assertThat(refunds.refund(scope(), cmd).legs()).extracting(Leg::kind, Leg::amountMinor, Leg::outcome)
                .containsExactly(tuple("STORED_VALUE", 3000L, "SUCCEEDED"));
        assertThat(refunds.refund(scope(), cmd).replayed()).as("重复点").isTrue();
        returned(order);
    }

    @Test
    void payment_refund_returns_balance_once() {
        String order = sale(3000);
        String waiting = pay(order, 3000).paymentNo();
        refused(ErrorCode.STORE_ORDER_STATE_INVALID, () -> refund(waiting, true, null));
        payments.confirm(user, waiting, 3000);
        assertThat(refund(waiting, true, null)).isEqualTo("REFUNDED");
        assertThat(refund(waiting, true, null)).as("重复点").isEqualTo("REFUNDED");
        verify(grants, never()).consume(any(), any(), any(), any(), any(), any());
        returned(order);
    }

    @Test
    void without_permission_needs_manager_grant() {
        String order = sale(3000);
        String no = paid(order, 3000);
        refused(ErrorCode.BIZ_ROLE_FORBIDDEN, () -> refund(no, false, null));
        doThrow(BizException.of(ErrorCode.MANAGER_GRANT_INVALID)).when(grants).consume(any(), any(), eq("BAD"), any(),
                any(), any());
        refused(ErrorCode.MANAGER_GRANT_INVALID, () -> refund(no, false, "BAD"));
        assertThat(balance()).isEqualTo(BALANCE - 3000);

        assertThat(refund(no, false, "G1")).isEqualTo("REFUNDED");
        verify(grants).consume(entity, store, "G1", BizPerms.SV_REFUND, "U1", "SVR:" + no);
        returned(order);
    }

    private String paid(String order, long amount) {
        String no = pay(order, amount).paymentNo();
        payments.confirm(user, no, amount);
        return no;
    }

    private String refund(String paymentNo, boolean canRefund, String grantNo) {
        return payments.refund(new StoredValuePaymentService.RefundCmd(entity, store, "U1", canRefund, paymentNo,
                "顾客不要了", grantNo)).status();
    }

    private void returned(String order) {
        assertThat(balance()).isEqualTo(BALANCE);
        assertThat(lot()).containsEntry("principal_amount", 10000L).containsEntry("bonus_amount", 1000L);
        assertThat(collected(order)).isZero();
        assertThat(orderStatus(order)).isEqualTo("REFUNDED");
    }

    private Scope scope() {
        return new Scope(entity, store, "U1", true, true, true);
    }
}

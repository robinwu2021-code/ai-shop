package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreOrderRefundService.Leg;
import ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd;
import ai.neargo.shop.trade.service.StoreOrderRefundService.Scope;
import ai.neargo.shop.trade.service.StoreOrderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 用余额付过的单怎么退：付清后走门店统一退款，没付清就不要了走储值自己的退回。 */
class StoredValueRefundTest extends StoredValueOrderScenario {

    @Autowired private StoreOrderRefundService refunds;
    @Autowired private StoreOrderService orders;

    @Test
    void mixed_refund_returns_cash_and_stored_value_legs() {
        String order = mixed();
        refused(ErrorCode.BIZ_ROLE_FORBIDDEN, () -> refunds.refund(new Scope(entity, store, "U1", true, true, false),
                new RefundCmd(order, null, "不要了", id())));

        var cmd = new RefundCmd(order, null, "不要了", id());
        assertThat(refunds.refund(scope(), cmd).legs()).extracting(Leg::kind, Leg::amountMinor, Leg::outcome)
                .containsExactly(tuple("CASH", 1000L, "CASH_TO_RETURN"), tuple("STORED_VALUE", 2000L, "SUCCEEDED"));
        assertThat(refunds.refund(scope(), cmd).replayed()).as("重复点").isTrue();
        assertThat(balance()).isEqualTo(BALANCE);
        assertThat(lot()).containsEntry("principal_amount", 10000L).containsEntry("bonus_amount", 1000L);
        assertThat(collected(order)).isZero();
        assertThat(orderStatus(order)).isEqualTo("REFUNDED");
    }

    @Test
    void partial_stored_value_leg_is_rejected() {
        String order = mixed();
        refused(ErrorCode.SV_PARTIAL_REFUND, () -> refunds.refund(scope(), new RefundCmd(order, 1500L, "退一半", id())));
        assertThat(balance()).isEqualTo(BALANCE - 2000);

        assertThat(refunds.refund(scope(), new RefundCmd(order, 1000L, "先退现金", id())).legs())
                .extracting(Leg::kind).containsExactly("CASH");
        assertThat(refunds.refund(scope(), new RefundCmd(order, null, "再退余额", id())).legs())
                .extracting(Leg::kind).containsExactly("STORED_VALUE");
        assertThat(balance()).isEqualTo(BALANCE);
    }

    @Test
    void return_on_unpaid_order_restores_balance_and_allows_cancel() {
        String order = sale(3000);
        String no = pay(order, 2000).paymentNo();
        refused(ErrorCode.STORE_ORDER_STATE_INVALID, () -> payments.refund(entity, store, "U1", no, "还没付呢"));
        payments.confirm(user, no, 2000);
        assertThat(payments.refund(entity, store, "U1", no, "顾客不要了").status()).isEqualTo("REFUNDED");
        assertThat(payments.refund(entity, store, "U1", no, "顾客不要了").status()).as("重复点").isEqualTo("REFUNDED");
        assertThat(balance()).isEqualTo(BALANCE);
        assertThat(collected(order)).isZero();

        orders.cancel(new StoreOrderService.Scope(entity, store, "U1", false, false), order, "不买了");
        assertThat(orderStatus(order)).isEqualTo("CANCELLED");

        String paid = sale(1000);
        String full = pay(paid, 1000).paymentNo();
        payments.confirm(user, full, 1000);
        refused(ErrorCode.STORE_ORDER_STATE_INVALID, () -> payments.refund(entity, store, "U1", full, "付清了走统一退款"));
    }

    /** 余额付 2000、现金付 1000 */
    private String mixed() {
        String order = sale(3000);
        payments.confirm(user, pay(order, 2000).paymentNo(), 2000);
        cash(order, 1000);
        return order;
    }

    private Scope scope() {
        return new Scope(entity, store, "U1", true, true, true);
    }
}

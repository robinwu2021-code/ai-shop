package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.storedvalue.dto.StoredValuePaymentVOs.ConfirmVO;
import ai.neargo.shop.storedvalue.dto.StoredValuePaymentVOs.MyPaymentVO;
import ai.neargo.shop.storedvalue.dto.StoredValuePaymentVOs.PaymentVO;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 用余额付款：只有顾客本人确认才扣，没确认、撤回、过期都一分不动。 */
class StoredValuePaymentServiceTest extends StoredValueOrderScenario {

    @Test
    void create_does_not_hold_or_deduct() {
        String order = sale(5500);
        var cmd = command(order, 5500, id());
        PaymentVO created = payments.create(cmd);
        assertThat(created).extracting(PaymentVO::status, PaymentVO::storeOrderNo, PaymentVO::amountMinor)
                .containsExactly("WAIT_CONFIRM", order, 5500L);
        assertThat(payments.create(cmd)).as("同一请求号重发").isEqualTo(created);
        refused(ErrorCode.CONFLICT, () -> payments.create(command(order, 5400, cmd.requestId())));
        untouched();
        assertThat(orderStatus(order)).isEqualTo("WAIT_PAY");

        refused(ErrorCode.SV_PAYMENT_AMOUNT_CHANGED, () -> pay(sale(200), 100));
        refused(ErrorCode.SV_BALANCE_INSUFFICIENT, () -> pay(sale(20000), BALANCE + 100));
    }

    @Test
    void confirm_deducts_by_original_ratio_and_settles_order() {
        String order = sale(5500);
        String no = pay(order, 5500).paymentNo();
        assertThat(payments.mine(user)).singleElement().satisfies(p -> {
            assertThat(p.orderAmountMinor()).isEqualTo(5500);
            assertThat(p.balanceAfterMinor()).isEqualTo(5500);
        });
        refused(ErrorCode.SV_PAYMENT_AMOUNT_CHANGED, () -> payments.confirm(user, no, 5000));

        assertThat(payments.confirm(user, no, 5500)).isEqualTo(new ConfirmVO(no, "SUCCEEDED", 5500));
        assertThat(payments.confirm(user, no, 5500)).as("重复点").isEqualTo(new ConfirmVO(no, "SUCCEEDED", 5500));
        assertThat(lot()).containsEntry("principal_amount", 5000L).containsEntry("bonus_amount", 500L)
                .containsEntry("held_principal_amount", 0L).containsEntry("held_bonus_amount", 0L);
        assertThat(orderStatus(order)).isNotEqualTo("WAIT_PAY");
        assertThat(collected(order)).isEqualTo(5500);
        assertThat(number("SELECT COUNT(*) FROM ent_usage WHERE operation_no=? AND amount_minor=5500", no))
                .isEqualTo(1);
        assertThat(payments.mine(user)).isEmpty();
        assertThat(payments.get(entity, store, no).status()).isEqualTo("SUCCEEDED");
    }

    @Test
    void confirm_after_cancel_expiry_or_order_cancel_releases_hold() {
        String cancelled = pay(sale(1000), 1000).paymentNo();
        assertThat(payments.cancel(entity, store, cancelled).status()).isEqualTo("CANCELLED");
        refused(ErrorCode.SV_PAYMENT_EXPIRED, () -> payments.confirm(user, cancelled, 1000));

        String expired = pay(sale(1000), 1000).paymentNo();
        db.update("UPDATE ord_terminal_payment SET expire_at=TIMESTAMP '2026-01-01 00:00:00' WHERE attempt_no=?",
                expired);
        refused(ErrorCode.SV_PAYMENT_EXPIRED, () -> payments.confirm(user, expired, 1000));

        // 订单没了但这笔还在等：余额先占住，订单不收，再放开
        String order = sale(1000);
        String orphan = pay(order, 1000).paymentNo();
        db.update("UPDATE ord_store_order SET status='CANCELLED' WHERE store_order_no=?", order);
        refused(ErrorCode.SV_PAYMENT_EXPIRED, () -> payments.confirm(user, orphan, 1000));
        assertThat(attemptStatus(orphan)).isEqualTo("CANCELLED");

        assertThat(List.of(cancelled, expired, orphan)).extracting(this::intentStatus).containsOnly("RELEASED");
        untouched();
    }

    @Test
    void customer_can_reject() {
        String no = pay(sale(1000), 1000).paymentNo();
        assertThat(payments.reject(user, no)).extracting(MyPaymentVO::status, MyPaymentVO::balanceAfterMinor)
                .containsExactly("REJECTED", BALANCE);
        assertThat(payments.get(entity, store, no).status()).isEqualTo("REJECTED");
        untouched();
    }

    @Test
    void other_user_cannot_see_or_confirm() {
        String no = pay(sale(1000), 1000).paymentNo();
        refused(ErrorCode.NOT_FOUND, () -> payments.myPayment("U-OTHER", no));
        refused(ErrorCode.NOT_FOUND, () -> payments.confirm("U-OTHER", no, 1000));
        refused(ErrorCode.NOT_FOUND, () -> payments.reject("U-OTHER", no));
        refused(ErrorCode.NOT_FOUND, () -> payments.get(entity, "S-OTHER", no));
        assertThat(payments.mine("U-OTHER")).isEmpty();
        assertThat(intentStatus(no)).isEqualTo("PREVIEWED");
    }

    @Test
    void twd_requires_whole_yuan() {
        refused(ErrorCode.SV_WHOLE_UNIT_REQUIRED, () -> pay(sale(1000), 150));
    }

    @Test
    void food_and_beauty_orders_use_same_entry() {
        // 堂食付清后等出餐；到店核销的付清就进履约中
        for (var e : Map.of(prepay("FOOD", "DINE_IN", 2000), "WAIT_FULFILL",
                prepay("BEAUTY", "STORE_VERIFY", 3000), "FULFILLING").entrySet()) {
            String order = e.getKey();
            long due = number("SELECT pay_amount FROM ord_store_order WHERE store_order_no=?", order);
            String no = pay(order, due).paymentNo();
            assertThat(payments.confirm(user, no, due).status()).isEqualTo("SUCCEEDED");
            assertThat(orderStatus(order)).isEqualTo(e.getValue());
        }
        assertThat(balance()).isEqualTo(BALANCE - 5000);
        refused(ErrorCode.SV_ORDER_UNAVAILABLE, () -> pay(prepay("BEAUTY", "EXPRESS", 100), 100));
    }
}

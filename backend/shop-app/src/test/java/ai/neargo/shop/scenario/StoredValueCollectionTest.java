package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.service.CollectionAttempts;
import ai.neargo.shop.trade.service.StoreOrderService;
import java.sql.Timestamp;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 储值付款与同一张单上别的收款方式：同一时刻只有一笔在收，换方式就撤掉没确认的。 */
class StoredValueCollectionTest extends StoredValueOrderScenario {

    @Autowired private CollectionAttempts attempts;
    @Autowired private StoreOrderService orders;

    @Test
    void stored_value_attempt_excludes_other_collections() {
        String order = sale(3000);
        db.update("INSERT INTO ord_terminal_payment (tenant_no,attempt_no,entity_no,store_no,store_order_no,entry,"
                + "amount_minor,currency,status,idem_key,request_sha256,expire_at) VALUES('MAIN',?,?,?,?,"
                + "'TERMINAL_READER',3000,'CNY','PENDING',?,?,?)", "TPA" + order, entity, store, order, "K" + order,
                "0".repeat(64), Timestamp.from(Instant.now().plusSeconds(600)));
        refused(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS, () -> pay(order, 3000));

        String second = sale(3000);
        String waiting = pay(second, 3000).paymentNo();
        String again = pay(second, 2000).paymentNo();
        assertThat(attemptStatus(waiting)).as("店员改了金额重发").isEqualTo("CANCELLED");
        attempts.begin(entity, store, second, "QR", "SOC" + id(), 3000, "CNY", Instant.now().plusSeconds(600), "U1",
                null);
        assertThat(attemptStatus(again)).as("改成出收款码").isEqualTo("CANCELLED");
        refused(ErrorCode.SV_PAYMENT_EXPIRED, () -> payments.confirm(user, again, 2000));
        untouched();
    }

    @Test
    void cash_revokes_pending_stored_value() {
        String order = sale(3000);
        String no = pay(order, 3000).paymentNo();
        cash(order, 3000);
        assertThat(attemptStatus(no)).isEqualTo("CANCELLED");
        assertThat(orderStatus(order)).isNotEqualTo("WAIT_PAY");
        refused(ErrorCode.SV_PAYMENT_EXPIRED, () -> payments.confirm(user, no, 3000));
        untouched();
    }

    @Test
    void stored_value_then_cash_settles_order() {
        String order = sale(3000);
        payments.confirm(user, pay(order, 2000).paymentNo(), 2000);
        assertThat(orderStatus(order)).isEqualTo("WAIT_PAY");
        refused(ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE, () -> pay(order, 1001));
        cash(order, 1000);
        assertThat(orderStatus(order)).isNotEqualTo("WAIT_PAY");
        assertThat(collected(order)).isEqualTo(3000);
        assertThat(balance()).isEqualTo(BALANCE - 2000);
    }

    @Test
    void cancelling_the_order_drops_the_waiting_payment() {
        String order = sale(3000);
        String no = pay(order, 3000).paymentNo();
        orders.cancel(new StoreOrderService.Scope(entity, store, "U1", false, false), order, "不买了");
        assertThat(attemptStatus(no)).isEqualTo("CANCELLED");
        refused(ErrorCode.SV_PAYMENT_EXPIRED, () -> payments.confirm(user, no, 3000));
        untouched();
    }
}

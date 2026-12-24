package ai.neargo.shop.config;

import static ai.neargo.shop.config.StoredValueMysqlDatabase.receive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.trade.StoredValueTenderPort;
import ai.neargo.shop.spi.trade.StoredValueTenderPort.Attempt;
import ai.neargo.shop.spi.trade.StoredValueTenderPort.OpenCmd;
import ai.neargo.shop.storedvalue.service.StoredValuePaymentService;
import ai.neargo.shop.storedvalue.service.StoredValuePaymentService.CreateCmd;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 付款在真实 MySQL 上的并发与中断；订单那一侧用替身，默认都收。 */
class StoredValuePaymentMysqlTest {

    private static StoredValueMysqlDatabase db;

    private final StoredValueTenderPort orders = mock(StoredValueTenderPort.class);
    private StoredValuePaymentService payments;

    @BeforeAll
    static void open() throws Exception {
        db = new StoredValueMysqlDatabase();
    }

    @AfterAll
    static void close() {
        if (db != null) db.close();
    }

    @BeforeEach
    void ordersAccept() {
        when(orders.replay(any(), any(), any())).thenReturn(Optional.empty());
        when(orders.open(any())).thenAnswer(a -> {
            OpenCmd c = a.getArgument(0);
            var attempt = new Attempt("SVT" + UUID.randomUUID().toString().substring(0, 20), c.entityNo(), c.storeNo(),
                    c.storeOrderNo(), StoredValueTenderPort.WAITING, false, c.amountMinor(), c.currency(),
                    c.amountMinor(), Instant.now().plusSeconds(300));
            when(orders.find(attempt.paymentNo())).thenReturn(Optional.of(attempt));
            return attempt;
        });
        when(orders.accept(any())).thenReturn(true);
        payments = db.payments(orders);
    }

    @Test
    void confirm_twice_deducts_once() throws Exception {
        String person = funded("P-TWICE");
        String no = create(person, 5500);
        Callable<Object> confirm = () -> payments.confirm(person, no, 5500);
        for (var done : StoredValueMysqlDatabase.together(Collections.nCopies(6, confirm))) done.get();
        assertThat(balance(person)).isEqualTo(5500);
        assertThat(held(person)).isZero();
        assertThat(count("sv_voucher WHERE biz_no=?", no)).isEqualTo(1);
        assertThat(count("ent_usage WHERE operation_no=?", no)).isEqualTo(1);
    }

    @Test
    void two_payments_on_one_account_never_overdraw() throws Exception {
        String person = funded("P-RACE");
        String a = create(person, 7000), b = create(person, 7000);
        int paid = 0;
        for (var done : StoredValueMysqlDatabase.together(List.<Callable<Object>>of(
                () -> payments.confirm(person, a, 7000), () -> payments.confirm(person, b, 7000)))) {
            try {
                done.get();
                paid++;
            } catch (ExecutionException refused) {
                assertThat(refused).hasMessageContaining("BizException");
            }
        }
        assertThat(paid).isEqualTo(1);
        assertThat(balance(person)).isEqualTo(4000);
        assertThat(held(person)).isZero();
    }

    @Test
    void recovery_finishes_each_interrupted_step() {
        String person = funded("P-BROKEN");
        String accepted = create(person, 1000), refused = create(person, 2000);
        doThrow(new IllegalStateException("trade down")).when(orders).accept(any());
        assertThat(payments.confirm(person, accepted, 1000).status()).isEqualTo("PROCESSING");
        assertThat(payments.confirm(person, refused, 2000).status()).isEqualTo("PROCESSING");
        assertThat(held(person)).as("结果没定之前余额占着").isEqualTo(3000);

        doReturn(true).when(orders).accept(accepted);
        doReturn(false).when(orders).accept(refused);
        assertThat(payments.recover(100).done()).as("刚写过的先不碰").isZero();
        age(accepted, 60);
        age(refused, 60);
        assertThat(payments.recover(100).done()).isEqualTo(2);
        assertThat(balance(person)).isEqualTo(10000);
        assertThat(held(person)).isZero();
        assertThat(count("ent_use_intent WHERE operation_no=? AND status='RELEASED'", refused)).isEqualTo(1);
    }

    @Test
    void failed_row_moves_to_back_and_does_not_block_others() {
        String person = funded("P-QUEUE");
        String bad = create(person, 1000), good = create(person, 1000);
        doThrow(new IllegalStateException("trade down")).when(orders).accept(any());
        payments.confirm(person, bad, 1000);
        payments.confirm(person, good, 1000);
        doReturn(true).when(orders).accept(good);
        age(bad, 120);
        age(good, 60);
        assertThat(payments.recover(1).failed()).isEqualTo(1);
        assertThat(payments.recover(1).done()).as("坏的排到后面，下一轮轮到别的").isEqualTo(1);

        db.memberDb.update("UPDATE ent_use_intent SET expires_at=UTC_TIMESTAMP(3) - INTERVAL 11 MINUTE"
                + " WHERE operation_no=?", bad);
        assertThat(payments.recover(1).stuck()).isEqualTo(1);
        doReturn(true).when(orders).accept(bad);
        age(bad, 60);
        payments.recover(1);
        assertThat(balance(person)).isEqualTo(9000);
    }

    private static String funded(String person) {
        var recharges = db.recharges(db.tender);
        recharges.receive(receive(db.createRecharge(recharges, person)));
        return person;
    }

    private String create(String person, long amount) {
        when(db.customers.require(any(), any(), any(), any(), any())).thenReturn(person);
        return payments.create(new CreateCmd("E1", "S1", "U1", "U1", UUID.randomUUID().toString(), "SO1", null,
                "MB1", amount)).paymentNo();
    }

    private static void age(String no, int seconds) {
        db.memberDb.update("UPDATE ent_use_intent SET updated_at=NOW() - INTERVAL ? SECOND WHERE operation_no=?",
                seconds, no);
    }

    private static long balance(String person) {
        return count("sv_account WHERE customer_no=?", "principal_amount+bonus_amount", person);
    }

    private static long held(String person) {
        return count("sv_account WHERE customer_no=?", "held_principal_amount+held_bonus_amount", person);
    }

    private static long count(String fromWhere, String no) {
        return count(fromWhere, "COUNT(*)", no);
    }

    private static long count(String fromWhere, String column, String no) {
        return db.memberDb.queryForObject("SELECT " + column + " FROM " + fromWhere, Long.class, no);
    }
}

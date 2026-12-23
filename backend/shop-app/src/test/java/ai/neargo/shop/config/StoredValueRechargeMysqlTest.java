package ai.neargo.shop.config;

import static ai.neargo.shop.config.StoredValueMysqlDatabase.receive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.spi.trade.StoredValueTenderPort;
import ai.neargo.shop.storedvalue.entity.SvRecharge;
import java.util.Collections;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** 充值在真 MySQL 上：并发确认只入账一次，断在中间的能补完。 */
class StoredValueRechargeMysqlTest {

    private static StoredValueMysqlDatabase db;

    @BeforeAll
    static void open() throws Exception {
        db = new StoredValueMysqlDatabase();
    }

    @AfterAll
    static void close() {
        if (db != null) db.close();
    }

    @Test
    void concurrent_receive_credits_once() throws Exception {
        var recharges = db.recharges(db.tender);
        String no = db.createRecharge(recharges, "P-CONCURRENT");
        Callable<Object> confirm = () -> recharges.receive(receive(no));
        for (var done : StoredValueMysqlDatabase.together(Collections.nCopies(6, confirm))) done.get();
        recharges.recover(100);

        assertThat(recharges.get("E1", "S1", no)).satisfies(r -> {
            assertThat(r.status()).isEqualTo(SvRecharge.CREDITED);
            assertThat(r.balanceMinor()).isEqualTo(11000);
        });
        assertThat(count("SELECT COUNT(*) FROM sv_voucher WHERE biz_no=?", no)).isEqualTo(1);
        assertThat(db.tradeDb.queryForObject("SELECT COUNT(*) FROM ord_payment WHERE biz_no=?", Long.class, no))
                .isEqualTo(1);
    }

    @Test
    void recovery_credits_when_cash_recorded_but_not_credited() {
        var recharges = db.recharges(db.tender);
        String no = db.createRecharge(recharges, "P-BROKEN");
        // 交易库那一步先不通：店员看到「已收款」，余额还没到
        var broken = mock(StoredValueTenderPort.class);
        doThrow(new IllegalStateException("trade down")).when(broken).recordRecharge(any());
        assertThat(db.recharges(broken).receive(receive(no)).status()).isEqualTo(SvRecharge.SUBMITTED);
        assertThat(recharges.recover(100).done()).as("刚写过的先不碰").isZero();

        db.memberDb.update("UPDATE sv_recharge SET updated_at=updated_at - INTERVAL 1 MINUTE WHERE recharge_no=?", no);
        assertThat(recharges.recover(100).done()).isEqualTo(1);
        assertThat(recharges.get("E1", "S1", no).balanceMinor()).isEqualTo(11000);
    }

    private static long count(String sql, String no) {
        return db.memberDb.queryForObject(sql, Long.class, no);
    }
}

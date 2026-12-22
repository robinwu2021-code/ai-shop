package ai.neargo.shop.config;

import static ai.neargo.shop.config.StoredValueMysqlDatabase.receive;
import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.AccountMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.LotMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.RechargeMapper;
import ai.neargo.shop.storedvalue.port.StoredValueAccountPortImpl;
import org.junit.jupiter.api.Test;

/** 人档合并：余额跟着走，合计不变。 */
class StoredValueAccountMysqlTest {

    @Test
    void person_merge_moves_lots_and_keeps_total() throws Exception {
        try (var db = new StoredValueMysqlDatabase()) {
            var recharges = db.recharges(db.tender);
            recharges.receive(receive(db.createRecharge(recharges, "P-FROM")));
            var port = new StoredValueAccountPortImpl(db.mapper(AccountMapper.class), db.mapper(LotMapper.class),
                    db.mapper(RechargeMapper.class), db.ledger, db.memberTx);

            assertThat(port.mergePerson("P-FROM", "P-MID")).as("对方没有账户：整个账户改名").isEqualTo(1);
            assertThat(balance(db, "P-MID")).isEqualTo(11000);
            assertThat(vouchers(db)).isZero();

            recharges.receive(receive(db.createRecharge(recharges, "P-TO")));
            assertThat(port.mergePerson("P-MID", "P-TO")).isEqualTo(1);
            assertThat(port.mergePerson("P-MID", "P-TO")).as("重复合并").isZero();

            assertThat(balance(db, "P-TO")).isEqualTo(22000);
            assertThat(balance(db, "P-MID")).isZero();
            assertThat(vouchers(db)).isEqualTo(2);
            assertThat(db.memberDb.queryForObject("SELECT SUM(l.principal_amount+l.bonus_amount) FROM sv_lot l"
                    + " JOIN sv_account a ON a.account_no=l.account_no WHERE a.customer_no='P-TO'", Long.class))
                    .isEqualTo(22000);
        }
    }

    private static long balance(StoredValueMysqlDatabase db, String person) {
        return db.memberDb.queryForObject("SELECT principal_amount+bonus_amount FROM sv_account WHERE customer_no=?",
                Long.class, person);
    }

    private static long vouchers(StoredValueMysqlDatabase db) {
        return db.memberDb.queryForObject("SELECT COUNT(*) FROM sv_voucher WHERE biz_type='TRANSFER'", Long.class);
    }
}

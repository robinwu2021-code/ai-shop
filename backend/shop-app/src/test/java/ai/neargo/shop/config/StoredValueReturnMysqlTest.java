package ai.neargo.shop.config;

import static ai.neargo.shop.config.StoredValueMysqlDatabase.receive;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.storedvalue.entity.SvVoucher;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.AccountMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.LotMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.RechargeMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.UsageMapper;
import ai.neargo.shop.storedvalue.port.StoredValueAccountPortImpl;
import ai.neargo.shop.storedvalue.port.StoredValueReturnPortImpl;
import ai.neargo.shop.storedvalue.service.StoredValueAllocationPolicy;
import ai.neargo.shop.storedvalue.service.StoredValueLedger.Change;
import ai.neargo.shop.storedvalue.service.StoredValueLedger.Posting;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

/** 退回余额：原批次原样加回，同时点几次也只加一次；中间人档合并过，退到合并后的账户。 */
class StoredValueReturnMysqlTest {

    @Test
    void whole_refund_restores_original_lots_once() throws Exception {
        try (var db = new StoredValueMysqlDatabase()) {
            var recharges = db.recharges(db.tender);
            for (int i = 0; i < 2; i++) recharges.receive(receive(db.createRecharge(recharges, "P-FROM")));
            var before = lots(db);
            consume(db, "SVT1", 13000);
            var returns = new StoredValueReturnPortImpl(db.mapper(LotMapper.class), db.mapper(UsageMapper.class),
                    db.ledger, db.memberTx);
            assertThatThrownBy(() -> returns.returnPayment("SVT-NONE", "U1")).isInstanceOf(IllegalStateException.class);

            recharges.receive(receive(db.createRecharge(recharges, "P-TO")));
            new StoredValueAccountPortImpl(db.mapper(AccountMapper.class), db.mapper(LotMapper.class),
                    db.mapper(RechargeMapper.class), db.ledger, db.memberTx).mergePerson("P-FROM", "P-TO");
            Callable<Object> once = () -> {
                returns.returnPayment("SVT1", "U1");
                return null;
            };
            for (var done : StoredValueMysqlDatabase.together(Collections.nCopies(4, once))) done.get();

            assertThat(lots(db)).containsAll(before);
            assertThat(db.memberDb.queryForObject("SELECT principal_amount+bonus_amount FROM sv_account"
                    + " WHERE customer_no='P-TO'", Long.class)).isEqualTo(33000);
            assertThat(db.memberDb.queryForObject("SELECT COUNT(*) FROM sv_voucher WHERE biz_type='REFUND'",
                    Long.class)).isEqualTo(1);
        }
    }

    private static void consume(StoredValueMysqlDatabase db, String paymentNo, long amount) {
        new TransactionTemplate(db.memberTx).executeWithoutResult(tx -> {
            var account = db.ledger.lock(db.ledger.find("P-FROM", "E1", "S1", "TWD").getAccountNo());
            db.ledger.post(account, new Posting(SvVoucher.CONSUME, paymentNo, "SO1", null, null, null),
                    StoredValueAllocationPolicy.allocate(db.ledger.lockLots(account.getAccountNo()), amount).stream()
                            .map(Change::negate).toList());
        });
    }

    private static List<String> lots(StoredValueMysqlDatabase db) {
        return db.memberDb.queryForList("SELECT CONCAT_WS('/',lot_no,principal_amount,bonus_amount) FROM sv_lot",
                String.class);
    }
}

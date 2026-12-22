package ai.neargo.shop.trade.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.trade.StoredValueTenderPort;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.trade.mapper.StoredValueTenderMapper;
import ai.neargo.shop.trade.order.service.create.CheckoutDigests;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** {@link StoredValueTenderPort} 的交易侧实现。 */
@Component
public class StoredValueTenderPortImpl implements StoredValueTenderPort {

    private static final String TENANT = "MAIN";

    private final StoredValueTenderMapper rows;
    private final StoreOwnershipWritePort ownership;
    private final TransactionTemplate writes;

    public StoredValueTenderPortImpl(StoredValueTenderMapper rows, StoreOwnershipWritePort ownership,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager) {
        this.rows = rows;
        this.ownership = ownership;
        this.writes = new TransactionTemplate(manager);
        this.writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public String recordRecharge(RechargeReceipt r) {
        String recorded = rows.rechargeRecordNo(r.entityNo(), r.storeNo(), r.rechargeNo());
        if (recorded != null) return recorded;
        String recordNo = BizKey.next(BizKey.OFFLINE_RECORD);
        String hash = CheckoutDigests.hash(String.join("|", r.rechargeNo(), Long.toString(r.amountMinor()),
                r.currency(), r.method()));
        try {
            writes.executeWithoutResult(tx -> {
                ownership.lockAndCheck(TENANT, r.entityNo(), r.storeNo());
                rows.insertRecharge(r.entityNo(), r.storeNo(), r.rechargeNo(), recordNo, r.amountMinor(), r.currency(),
                        r.method(), r.note(), utc(r.receivedAt()), r.operatorNo(), hash, LocalDateTime.now());
            });
            return recordNo;
        } catch (DuplicateKeyException race) {
            // 恢复任务与店员的请求撞上：唯一键只留一行，读回那一行
            String winner = rows.rechargeRecordNo(r.entityNo(), r.storeNo(), r.rechargeNo());
            if (winner == null) throw race;
            return winner;
        }
    }

    @Override
    public void reverseRecharge(String entityNo, String storeNo, String rechargeNo, String operatorNo, Instant at) {
        writes.executeWithoutResult(tx -> {
            // 改到了才记负数行；改不到说明已经冲正过，或根本没记过收款
            if (rows.markRechargeReversed(entityNo, storeNo, rechargeNo) == 0) return;
            if (rows.insertRechargeReversal(entityNo, storeNo, rechargeNo, BizKey.next(BizKey.OFFLINE_RECORD), utc(at),
                    operatorNo) != 1) throw BizException.of(ErrorCode.CONFLICT);
        });
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }
}

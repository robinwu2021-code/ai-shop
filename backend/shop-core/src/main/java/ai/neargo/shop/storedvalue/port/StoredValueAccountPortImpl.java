package ai.neargo.shop.storedvalue.port;

import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.marketing.StoredValueAccountPort;
import ai.neargo.shop.storedvalue.entity.SvAccount;
import ai.neargo.shop.storedvalue.entity.SvLot;
import ai.neargo.shop.storedvalue.entity.SvRecharge;
import ai.neargo.shop.storedvalue.entity.SvVoucher;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.AccountMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.LotMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.RechargeMapper;
import ai.neargo.shop.storedvalue.service.StoredValueLedger;
import ai.neargo.shop.storedvalue.service.StoredValueTimes;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 人档合并时余额跟着走：目标在那家店没有账户就把账户改到他名下；两边都有就把批次整批移过去，
 * 两边各记一张 {@code TRANSFER} 凭证，合计不变。
 */
@Component
public class StoredValueAccountPortImpl implements StoredValueAccountPort {

    private static final Logger log = LoggerFactory.getLogger(StoredValueAccountPortImpl.class);
    private static final String TENANT = StoredValueLedger.TENANT;

    private final AccountMapper accounts;
    private final LotMapper lots;
    private final RechargeMapper recharges;
    private final StoredValueLedger ledger;
    private final TransactionTemplate ownTx;

    public StoredValueAccountPortImpl(AccountMapper accounts, LotMapper lots, RechargeMapper recharges,
            StoredValueLedger ledger,
            @Qualifier(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER) PlatformTransactionManager manager) {
        this.accounts = accounts;
        this.lots = lots;
        this.recharges = recharges;
        this.ledger = ledger;
        // 在平台库事务提交后的回调里跑，单库部署时两边是同一个事务管理器，要另开事务才会提交
        this.ownTx = new TransactionTemplate(manager);
        this.ownTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public int mergePerson(String fromPersonNo, String toPersonNo) {
        List<SvAccount> mine = accounts.selectList(Wrappers.<SvAccount>lambdaQuery()
                .eq(SvAccount::getTenantNo, TENANT).eq(SvAccount::getCustomerNo, fromPersonNo)
                .orderByAsc(SvAccount::getId));
        int moved = 0;
        for (SvAccount a : mine) {
            if (Boolean.TRUE.equals(ownTx.execute(tx -> merge(a, toPersonNo)))) moved++;
        }
        // 建了单还没入账的：入账时按充值单上的人找账户
        ownTx.executeWithoutResult(tx -> recharges.update(Wrappers.<SvRecharge>lambdaUpdate()
                .eq(SvRecharge::getTenantNo, TENANT).eq(SvRecharge::getCustomerNo, fromPersonNo)
                .set(SvRecharge::getCustomerNo, toPersonNo).set(SvRecharge::getUpdatedAt, LocalDateTime.now())));
        if (moved > 0) log.info("[stored-value] 人档合并，{} 个储值账户并到 {}", moved, toPersonNo);
        return moved;
    }

    private boolean merge(SvAccount found, String toPersonNo) {
        SvAccount target = ledger.find(toPersonNo, found.getEntityNo(), found.getStoreNo(), found.getCurrency());
        if (target == null) {
            return accounts.update(Wrappers.<SvAccount>lambdaUpdate().eq(SvAccount::getId, found.getId())
                    .eq(SvAccount::getCustomerNo, found.getCustomerNo())
                    .set(SvAccount::getCustomerNo, toPersonNo)) == 1;
        }
        // 两个账户按号的次序锁，避免与另一次反方向的合并互相等
        boolean fromFirst = found.getAccountNo().compareTo(target.getAccountNo()) < 0;
        SvAccount first = ledger.lock(fromFirst ? found.getAccountNo() : target.getAccountNo());
        SvAccount second = ledger.lock(fromFirst ? target.getAccountNo() : found.getAccountNo());
        SvAccount from = fromFirst ? first : second, to = fromFirst ? second : first;
        if (from.balance() == 0) return false;
        // 正在付款的先等它做完：冻结跟着意图走，中途换账户两边就对不上
        if (from.getHeldPrincipalAmount() > 0 || from.getHeldBonusAmount() > 0) {
            throw new IllegalStateException("储值账户 " + from.getAccountNo() + " 正在付款，暂时不能合并");
        }
        long principal = from.getPrincipalAmount(), bonus = from.getBonusAmount();
        ledger.lockLots(from.getAccountNo());
        lots.update(Wrappers.<SvLot>lambdaUpdate().eq(SvLot::getTenantNo, TENANT)
                .eq(SvLot::getAccountNo, from.getAccountNo()).set(SvLot::getAccountNo, to.getAccountNo()));
        String transferNo = BizKey.next(BizKey.STORED_VALUE_TRANSFER);
        SvVoucher out = ledger.postTransfer(from, transferNo + "-OUT", null, -principal, -bonus);
        ledger.postTransfer(to, transferNo + "-IN", out.getVoucherNo(), principal, bonus);
        return true;
    }
}

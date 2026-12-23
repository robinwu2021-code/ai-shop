package ai.neargo.shop.storedvalue.service;

import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.storedvalue.entity.SvAccount;
import ai.neargo.shop.storedvalue.entity.SvEntry;
import ai.neargo.shop.storedvalue.entity.SvLot;
import ai.neargo.shop.storedvalue.entity.SvVoucher;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.AccountMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.EntryMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.LotMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.VoucherMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 余额只在这里变：改账户、改批次、写凭证和分录在同一个会员营销事务里，事务由调用方开。
 * 锁的次序固定是业务单 → 账户 → 批次（按入账先后）。
 */
@Component
public class StoredValueLedger {

    public static final String TENANT = "MAIN";

    private final AccountMapper accounts;
    private final LotMapper lots;
    private final VoucherMapper vouchers;
    private final EntryMapper entries;

    public StoredValueLedger(AccountMapper accounts, LotMapper lots, VoucherMapper vouchers, EntryMapper entries) {
        this.accounts = accounts;
        this.lots = lots;
        this.vouchers = vouchers;
        this.entries = entries;
    }

    /** 一批里变多少；冻结和解冻也用它 */
    public record Change(SvLot lot, long principal, long bonus) {

        public Change negate() {
            return new Change(lot, -principal, -bonus);
        }
    }

    /**
     * @param originVoucherNo 撤销、退回时的原凭证；同一张原凭证同类只能冲一次
     * @param title           流水上显示的名称，充值是方案名，其余为空、端上按类型写
     */
    public record Posting(String bizType, String bizNo, String orderNo, String originVoucherNo, String title,
                          String operatorNo) {
    }

    /** 没有账户就开一个。在事务外调：并发开户靠唯一键，撞了读回那一个 */
    public SvAccount ensure(String customerNo, String entityNo, String storeNo, String currency) {
        SvAccount found = find(customerNo, entityNo, storeNo, currency);
        if (found != null) return found;
        SvAccount a = new SvAccount();
        a.setTenantNo(TENANT);
        a.setAccountNo(BizKey.next(BizKey.STORED_VALUE_ACCOUNT));
        a.setCustomerNo(customerNo);
        a.setEntityNo(entityNo);
        a.setStoreNo(storeNo);
        a.setCurrency(currency);
        a.setStatus(SvAccount.ACTIVE);
        a.setPrincipalAmount(0L);
        a.setBonusAmount(0L);
        a.setHeldPrincipalAmount(0L);
        a.setHeldBonusAmount(0L);
        a.setAccountSeq(0L);
        try {
            accounts.insert(a);
            return a;
        } catch (DuplicateKeyException race) {
            SvAccount winner = find(customerNo, entityNo, storeNo, currency);
            if (winner == null) throw race;
            return winner;
        }
    }

    public SvAccount find(String customerNo, String entityNo, String storeNo, String currency) {
        return accounts.selectOne(Wrappers.<SvAccount>lambdaQuery().eq(SvAccount::getTenantNo, TENANT)
                .eq(SvAccount::getCustomerNo, customerNo).eq(SvAccount::getEntityNo, entityNo)
                .eq(SvAccount::getStoreNo, storeNo).eq(SvAccount::getCurrency, currency));
    }

    public SvAccount lock(String accountNo) {
        requireTransaction();
        SvAccount a = accounts.selectOne(Wrappers.<SvAccount>lambdaQuery().eq(SvAccount::getTenantNo, TENANT)
                .eq(SvAccount::getAccountNo, accountNo).last("FOR UPDATE"));
        if (a == null) throw new IllegalStateException("储值账户不见了：" + accountNo);
        return a;
    }

    /** 账户的全部批次，先入账的在前；账户要先锁住 */
    public List<SvLot> lockLots(String accountNo) {
        requireTransaction();
        return lots.selectList(Wrappers.<SvLot>lambdaQuery().eq(SvLot::getTenantNo, TENANT)
                .eq(SvLot::getAccountNo, accountNo).orderByAsc(SvLot::getCreditedAt).orderByAsc(SvLot::getLotNo)
                .last("FOR UPDATE"));
    }

    /** 冻结；传 {@link Change#negate()} 过的就是解冻 */
    public void hold(SvAccount a, List<Change> changes) {
        requireTransaction();
        for (Change c : changes) require(lots.hold(c.lot().getId(), c.principal(), c.bonus()), a);
        require(accounts.hold(a.getId(), principal(changes), bonus(changes)), a);
    }

    /** 记一张凭证并改余额。{@code a} 必须是刚锁住读出来的 */
    public SvVoucher post(SvAccount a, Posting p, List<Change> changes) {
        requireTransaction();
        long principal = principal(changes), bonus = bonus(changes);
        for (Change c : changes) require(lots.move(c.lot().getId(), c.principal(), c.bonus()), a);
        SvVoucher v = voucher(a, p, principal, bonus);
        for (Change c : changes) {
            SvEntry e = new SvEntry();
            e.setTenantNo(TENANT);
            e.setVoucherNo(v.getVoucherNo());
            e.setLotNo(c.lot().getLotNo());
            e.setPrincipalDeltaAmount(c.principal());
            e.setBonusDeltaAmount(c.bonus());
            entries.insert(e);
        }
        return v;
    }

    /** 批次整批换账户时用：批次自己没变，只改两边账户的合计，所以没有分录 */
    public SvVoucher postTransfer(SvAccount a, String bizNo, String originVoucherNo, long principal, long bonus) {
        requireTransaction();
        return voucher(a, new Posting(SvVoucher.TRANSFER, bizNo, null, originVoucherNo, null, null), principal, bonus);
    }

    private SvVoucher voucher(SvAccount a, Posting p, long principal, long bonus) {
        require(accounts.move(a.getId(), principal, bonus), a);
        a.setPrincipalAmount(a.getPrincipalAmount() + principal);
        a.setBonusAmount(a.getBonusAmount() + bonus);
        a.setAccountSeq(a.getAccountSeq() + 1);
        SvVoucher v = new SvVoucher();
        v.setTenantNo(TENANT);
        v.setVoucherNo(BizKey.next(BizKey.STORED_VALUE_VOUCHER));
        v.setAccountNo(a.getAccountNo());
        v.setAccountSeq(a.getAccountSeq());
        v.setBizType(p.bizType());
        v.setBizNo(p.bizNo());
        v.setEntityNo(a.getEntityNo());
        v.setStoreNo(a.getStoreNo());
        v.setOrderNo(p.orderNo());
        v.setOriginVoucherNo(p.originVoucherNo());
        v.setTitle(p.title());
        v.setOperatorNo(p.operatorNo());
        v.setCurrency(a.getCurrency());
        v.setPrincipalDeltaAmount(principal);
        v.setBonusDeltaAmount(bonus);
        v.setAfterPrincipalAmount(a.getPrincipalAmount());
        v.setAfterBonusAmount(a.getBonusAmount());
        v.setOccurredAt(StoredValueTimes.now());
        vouchers.insert(v);
        return v;
    }

    public Optional<SvVoucher> voucher(String bizType, String bizNo) {
        return Optional.ofNullable(vouchers.selectOne(Wrappers.<SvVoucher>lambdaQuery()
                .eq(SvVoucher::getTenantNo, TENANT).eq(SvVoucher::getBizType, bizType).eq(SvVoucher::getBizNo, bizNo)));
    }

    /** 冲掉 {@code originVoucherNo} 的那一张 */
    public Optional<SvVoucher> reversalOf(String bizType, String originVoucherNo) {
        return Optional.ofNullable(vouchers.selectOne(Wrappers.<SvVoucher>lambdaQuery()
                .eq(SvVoucher::getTenantNo, TENANT).eq(SvVoucher::getBizType, bizType)
                .eq(SvVoucher::getOriginVoucherNo, originVoucherNo)));
    }

    public List<SvEntry> entries(String voucherNo) {
        return entries.selectList(Wrappers.<SvEntry>lambdaQuery().eq(SvEntry::getTenantNo, TENANT)
                .eq(SvEntry::getVoucherNo, voucherNo).orderByAsc(SvEntry::getId));
    }

    private static long principal(List<Change> changes) {
        return changes.stream().mapToLong(Change::principal).sum();
    }

    private static long bonus(List<Change> changes) {
        return changes.stream().mapToLong(Change::bonus).sum();
    }

    /** 行都锁着，改不到只可能是算错了：整个事务退掉，不留半笔账 */
    private static void require(int changed, SvAccount a) {
        if (changed != 1) throw new IllegalStateException("储值账户 " + a.getAccountNo() + " 的余额对不上，没有记账");
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("储值记账要在会员营销事务里");
        }
    }
}

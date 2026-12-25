package ai.neargo.shop.storedvalue.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.spi.trade.StoredValueTenderPort;
import ai.neargo.shop.spi.trade.StoredValueTenderPort.RechargeReceipt;
import ai.neargo.shop.spi.trade.StoredValueTenderPort.RechargeSlip;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.storedvalue.dto.StoredValueRechargeVOs.RechargeVO;
import ai.neargo.shop.storedvalue.entity.SvAccount;
import ai.neargo.shop.storedvalue.entity.SvLot;
import ai.neargo.shop.storedvalue.entity.SvPlan;
import ai.neargo.shop.storedvalue.entity.SvRecharge;
import ai.neargo.shop.storedvalue.entity.SvVoucher;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.LotMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.RechargeMapper;
import ai.neargo.shop.storedvalue.service.StoredValueCustomers;
import ai.neargo.shop.storedvalue.service.StoredValueDigests;
import ai.neargo.shop.storedvalue.service.StoredValueLedger;
import ai.neargo.shop.storedvalue.service.StoredValueLedger.Change;
import ai.neargo.shop.storedvalue.service.StoredValueLedger.Posting;
import ai.neargo.shop.storedvalue.service.StoredValuePlanService;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService;
import ai.neargo.shop.storedvalue.service.StoredValueSettings;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class StoredValueRechargeServiceImpl implements StoredValueRechargeService {

    private static final Logger log = LoggerFactory.getLogger(StoredValueRechargeServiceImpl.class);
    private static final String TENANT = StoredValueLedger.TENANT;
    /** 刚写过的可能还有请求在做，恢复任务先不碰 */
    private static final int RECOVER_AFTER_SECONDS = 30;
    private static final int STUCK_MINUTES = 10;

    private final RechargeMapper recharges;
    private final LotMapper lots;
    private final StoredValuePlanService plans;
    private final StoredValueCustomers customers;
    private final StoredValueLedger ledger;
    private final StoredValueTenderPort tender;
    private final MerchantQueryPort merchants;
    private final StoredValueSettings settings;
    private final TransactionTemplate memberTx;

    public StoredValueRechargeServiceImpl(RechargeMapper recharges, LotMapper lots, StoredValuePlanService plans,
            StoredValueCustomers customers, StoredValueLedger ledger, StoredValueTenderPort tender,
            MerchantQueryPort merchants, StoredValueSettings settings,
            @Qualifier(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER) PlatformTransactionManager manager) {
        this.recharges = recharges;
        this.lots = lots;
        this.plans = plans;
        this.customers = customers;
        this.ledger = ledger;
        this.tender = tender;
        this.merchants = merchants;
        this.settings = settings;
        this.memberTx = new TransactionTemplate(manager);
    }

    @Override
    public RechargeVO create(CreateCmd cmd) {
        settings.requireRecharge();
        String hash = StoredValueDigests.hash(cmd.storeNo(), cmd.planNo(), cmd.customerRef(), cmd.memberNo());
        SvRecharge prior = byRequest(cmd);
        if (prior != null) return replay(prior, hash);
        SvPlan plan = plans.requireActive(cmd.entityNo(), cmd.storeNo(), cmd.planNo());
        String customerNo = customers.require(cmd.entityNo(), cmd.storeNo(), cmd.operatorNo(), cmd.customerRef(),
                cmd.memberNo());
        LocalDateTime now = LocalDateTime.now();
        SvRecharge r = new SvRecharge();
        r.setTenantNo(TENANT);
        r.setRechargeNo(BizKey.next(BizKey.STORED_VALUE_RECHARGE));
        r.setRequestId(cmd.requestId());
        r.setPayloadHash(hash);
        r.setPlanNo(plan.getTemplateNo());
        r.setPlanTitle(plan.getTitle());
        r.setCustomerNo(customerNo);
        r.setEntityNo(cmd.entityNo());
        r.setStoreNo(cmd.storeNo());
        r.setStoreName(merchants.storeNames(List.of(cmd.storeNo())).get(cmd.storeNo()));
        r.setCurrency(plan.getCurrency());
        r.setPrincipalAmount(plan.getPaidAmount());
        r.setBonusAmount(plan.getBonusAmount());
        r.setStatus(SvRecharge.WAIT_COLLECTION);
        r.setOperatorNo(cmd.operatorNo());
        r.setCreatedAt(now);
        r.setUpdatedAt(now);
        try {
            recharges.insert(r);
        } catch (DuplicateKeyException race) {
            SvRecharge winner = byRequest(cmd);
            if (winner == null) throw race;
            return replay(winner, hash);
        }
        return view(r);
    }

    @Override
    public RechargeVO receive(ReceiveCmd cmd) {
        SvRecharge r = require(cmd.entityNo(), cmd.storeNo(), cmd.rechargeNo());
        // 实收必须等于方案的应收：少收多收都没有对应的余额可给
        if (cmd.amountMinor() != r.getPrincipalAmount()) throw BizException.of(ErrorCode.BAD_REQUEST);
        int changed = recharges.update(move(r, SvRecharge.WAIT_COLLECTION, SvRecharge.SUBMITTED)
                .set(SvRecharge::getCollectionMethod, cmd.method())
                .set(SvRecharge::getActualAmount, cmd.amountMinor())
                .set(SvRecharge::getCollectionNote, cmd.note())
                .set(SvRecharge::getCollectionDeviceNo, cmd.deviceNo())
                .set(SvRecharge::getReceivedBy, cmd.operatorNo())
                .set(SvRecharge::getReceivedAt, UtcTime.nowTruncatedToMillis()));
        r = reload(r);
        boolean received = SvRecharge.SUBMITTED.equals(r.getStatus()) || SvRecharge.CREDITED.equals(r.getStatus());
        if (changed == 0 && !(received && cmd.method().equals(r.getCollectionMethod()))) {
            throw BizException.of(ErrorCode.SV_RECHARGE_STATE);
        }
        return finish(r);
    }

    @Override
    public RechargeVO cancel(CloseCmd cmd) {
        SvRecharge r = require(cmd.entityNo(), cmd.storeNo(), cmd.rechargeNo());
        int changed = recharges.update(move(r, SvRecharge.WAIT_COLLECTION, SvRecharge.CANCELLED)
                .set(SvRecharge::getCancelledAt, UtcTime.nowTruncatedToMillis())
                .set(SvRecharge::getCloseReason, cmd.reason()));
        r = reload(r);
        if (changed == 0 && !SvRecharge.CANCELLED.equals(r.getStatus())) {
            throw BizException.of(ErrorCode.SV_RECHARGE_STATE);
        }
        return view(r);
    }

    @Override
    public RechargeVO reverse(CloseCmd cmd) {
        SvRecharge r = require(cmd.entityNo(), cmd.storeNo(), cmd.rechargeNo());
        memberTx.executeWithoutResult(tx -> takeBack(r.getId(), cmd));
        return finish(reload(r));
    }

    @Override
    public RechargeVO get(String entityNo, String storeNo, String rechargeNo) {
        return view(require(entityNo, storeNo, rechargeNo));
    }

    @Override
    public List<RechargeVO> list(String entityNo, String storeNo, String memberNo, String status, int limit) {
        String customerNo = blank(memberNo) ? null : customers.require(entityNo, storeNo, null, null, memberNo);
        Map<String, Optional<SvAccount>> accounts = new HashMap<>();
        return recharges.selectList(Wrappers.<SvRecharge>lambdaQuery().eq(SvRecharge::getTenantNo, TENANT)
                        .eq(SvRecharge::getEntityNo, entityNo).eq(SvRecharge::getStoreNo, storeNo)
                        .eq(customerNo != null, SvRecharge::getCustomerNo, customerNo)
                        .eq(!blank(status), SvRecharge::getStatus, status)
                        .orderByDesc(SvRecharge::getId).last("LIMIT " + limit)).stream()
                .map(r -> view(r, accounts.computeIfAbsent(r.getCustomerNo() + "|" + r.getCurrency(),
                        k -> Optional.ofNullable(account(r))).orElse(null))).toList();
    }

    @Override
    public Recovered recover(int limit) {
        LocalDateTime before = LocalDateTime.now().minusSeconds(RECOVER_AFTER_SECONDS);
        List<SvRecharge> due = recharges.selectList(unfinished().lt(SvRecharge::getUpdatedAt, before)
                .orderByAsc(SvRecharge::getUpdatedAt).last("LIMIT " + limit));
        int done = 0;
        for (SvRecharge r : due) {
            if (tryAdvance(r)) done++;
        }
        LocalDateTime stuckBefore = UtcTime.nowTruncatedToMillis().minusMinutes(STUCK_MINUTES);
        long stuck = recharges.selectCount(unfinished().and(q -> q
                .and(a -> a.eq(SvRecharge::getStatus, SvRecharge.SUBMITTED).lt(SvRecharge::getReceivedAt, stuckBefore))
                .or(b -> b.eq(SvRecharge::getStatus, SvRecharge.REVERSING)
                        .lt(SvRecharge::getReversedAt, stuckBefore))));
        return new Recovered(done, due.size() - done, stuck);
    }

    // ---- 往前做 ----

    /** 钱已经收了（或余额已经扣回），后一半做不成也不报错给店员：单子留着，恢复任务接着做 */
    private RechargeVO finish(SvRecharge r) {
        tryAdvance(r);
        return view(reload(r));
    }

    private boolean tryAdvance(SvRecharge r) {
        try {
            advance(r);
            return true;
        } catch (RuntimeException e) {
            log.warn("[stored-value] 充值单 {} 停在 {}，恢复任务会再做", r.getRechargeNo(), r.getStatus(), e);
            // 排到后面去，别让一张坏单占着每轮的位置
            recharges.update(Wrappers.<SvRecharge>lambdaUpdate().eq(SvRecharge::getId, r.getId())
                    .eq(SvRecharge::getStatus, r.getStatus()).set(SvRecharge::getUpdatedAt, LocalDateTime.now()));
            return false;
        }
    }

    private void advance(SvRecharge r) {
        if (SvRecharge.REVERSING.equals(r.getStatus())) {
            tender.reverseRecharge(r.getEntityNo(), r.getStoreNo(), r.getRechargeNo(), r.getReversedBy(),
                    r.getReversedAt().toInstant(ZoneOffset.UTC));
            recharges.update(move(r, SvRecharge.REVERSING, SvRecharge.REVERSED));
        }
        if (SvRecharge.CREDITED.equals(r.getStatus())) print(r);
        if (!SvRecharge.SUBMITTED.equals(r.getStatus())) return;
        String recordNo = tender.recordRecharge(new RechargeReceipt(r.getEntityNo(), r.getStoreNo(),
                r.getRechargeNo(), r.getCollectionMethod(), r.getActualAmount(), r.getCurrency(),
                r.getCollectionNote(), r.getReceivedBy(), r.getReceivedAt().toInstant(ZoneOffset.UTC)));
        SvAccount account = ledger.ensure(r.getCustomerNo(), r.getEntityNo(), r.getStoreNo(), r.getCurrency());
        memberTx.executeWithoutResult(tx -> credit(r.getId(), account.getAccountNo(), recordNo));
        print(reload(r));
    }

    /** 小票出不来不影响入账；店员再点一次「确认收款」会补 */
    private void print(SvRecharge r) {
        try {
            SvVoucher v = ledger.voucher(SvVoucher.RECHARGE, r.getRechargeNo()).orElseThrow();
            tender.printRecharge(new RechargeSlip(r.getEntityNo(), r.getStoreNo(), r.getRechargeNo(),
                    v.getAccountNo(), r.getCurrency(), r.getPrincipalAmount(), r.getBonusAmount(),
                    v.getAfterPrincipalAmount() + v.getAfterBonusAmount(),
                    r.getCreditedAt().toInstant(ZoneOffset.UTC)));
        } catch (RuntimeException e) {
            log.warn("[stored-value] 充值单 {} 的小票没出成", r.getRechargeNo(), e);
        }
    }

    /** 入账：建批次、写凭证、加余额、改单，一个事务 */
    private void credit(long id, String accountNo, String recordNo) {
        SvRecharge r = lock(id);
        if (!SvRecharge.SUBMITTED.equals(r.getStatus())) return;
        SvAccount account = ledger.lock(accountNo);
        LocalDateTime now = UtcTime.nowTruncatedToMillis();
        SvLot lot = new SvLot();
        lot.setTenantNo(TENANT);
        lot.setLotNo(BizKey.next(BizKey.STORED_VALUE_LOT));
        lot.setAccountNo(accountNo);
        lot.setRechargeNo(r.getRechargeNo());
        lot.setPlanNo(r.getPlanNo());
        lot.setOriginPrincipalAmount(r.getPrincipalAmount());
        lot.setOriginBonusAmount(r.getBonusAmount());
        lot.setPrincipalAmount(0L);
        lot.setBonusAmount(0L);
        lot.setHeldPrincipalAmount(0L);
        lot.setHeldBonusAmount(0L);
        lot.setCreditedAt(now);
        lots.insert(lot);
        ledger.post(account, new Posting(SvVoucher.RECHARGE, r.getRechargeNo(), null, null, r.getPlanTitle(),
                r.getReceivedBy()), List.of(new Change(lot, r.getPrincipalAmount(), r.getBonusAmount())));
        recharges.update(move(r, SvRecharge.SUBMITTED, SvRecharge.CREDITED)
                .set(SvRecharge::getPaymentRecordNo, recordNo).set(SvRecharge::getCreditedAt, now));
    }

    /** 撤销的前一半：扣回余额。已经在撤销或撤销完的直接返回 */
    private void takeBack(long id, CloseCmd cmd) {
        SvRecharge r = lock(id);
        if (SvRecharge.REVERSING.equals(r.getStatus()) || SvRecharge.REVERSED.equals(r.getStatus())) return;
        if (!SvRecharge.CREDITED.equals(r.getStatus())) throw BizException.of(ErrorCode.SV_RECHARGE_STATE);
        SvAccount account = ledger.lock(lot(r).getAccountNo());
        SvLot lot = ledger.lockLots(account.getAccountNo()).stream()
                .filter(l -> l.getRechargeNo().equals(r.getRechargeNo())).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.CONFLICT));
        if (!lot.untouched()) throw BizException.of(ErrorCode.SV_LOT_USED);
        String origin = ledger.voucher(SvVoucher.RECHARGE, r.getRechargeNo()).orElseThrow().getVoucherNo();
        ledger.post(account, new Posting(SvVoucher.RECHARGE_REVERSE, r.getRechargeNo(), null, origin, r.getPlanTitle(),
                cmd.operatorNo()), List.of(new Change(lot, -lot.getPrincipalAmount(), -lot.getBonusAmount())));
        recharges.update(move(r, SvRecharge.CREDITED, SvRecharge.REVERSING)
                .set(SvRecharge::getReversedBy, cmd.operatorNo())
                .set(SvRecharge::getReversedAt, UtcTime.nowTruncatedToMillis())
                .set(SvRecharge::getCloseReason, cmd.reason()));
    }

    // ---- 读 ----

    private RechargeVO replay(SvRecharge r, String hash) {
        if (!hash.equals(r.getPayloadHash())) throw BizException.of(ErrorCode.CONFLICT);
        return view(r);
    }

    private SvRecharge byRequest(CreateCmd cmd) {
        return recharges.selectOne(Wrappers.<SvRecharge>lambdaQuery().eq(SvRecharge::getTenantNo, TENANT)
                .eq(SvRecharge::getEntityNo, cmd.entityNo()).eq(SvRecharge::getRequestId, cmd.requestId()));
    }

    private SvRecharge require(String entityNo, String storeNo, String rechargeNo) {
        SvRecharge r = recharges.selectOne(Wrappers.<SvRecharge>lambdaQuery().eq(SvRecharge::getTenantNo, TENANT)
                .eq(SvRecharge::getEntityNo, entityNo).eq(SvRecharge::getStoreNo, storeNo)
                .eq(SvRecharge::getRechargeNo, rechargeNo));
        if (r == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return r;
    }

    private SvRecharge reload(SvRecharge r) {
        return recharges.selectById(r.getId());
    }

    private SvRecharge lock(long id) {
        return recharges.selectOne(Wrappers.<SvRecharge>lambdaQuery().eq(SvRecharge::getId, id).last("FOR UPDATE"));
    }

    private SvLot lot(SvRecharge r) {
        return lots.selectOne(Wrappers.<SvLot>lambdaQuery().eq(SvLot::getTenantNo, TENANT)
                .eq(SvLot::getRechargeNo, r.getRechargeNo()));
    }

    private static LambdaQueryWrapper<SvRecharge> unfinished() {
        return Wrappers.<SvRecharge>lambdaQuery().eq(SvRecharge::getTenantNo, TENANT)
                .in(SvRecharge::getStatus, SvRecharge.SUBMITTED, SvRecharge.REVERSING);
    }

    /** 当前状态还是 {@code from} 才改 */
    private static LambdaUpdateWrapper<SvRecharge> move(SvRecharge r, String from, String to) {
        return Wrappers.<SvRecharge>lambdaUpdate().eq(SvRecharge::getId, r.getId()).eq(SvRecharge::getStatus, from)
                .set(SvRecharge::getStatus, to).set(SvRecharge::getUpdatedAt, LocalDateTime.now());
    }

    private RechargeVO view(SvRecharge r) {
        return view(r, account(r));
    }

    private SvAccount account(SvRecharge r) {
        return ledger.find(r.getCustomerNo(), r.getEntityNo(), r.getStoreNo(), r.getCurrency());
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static RechargeVO view(SvRecharge r, SvAccount found) {
        SvAccount account = SvRecharge.WAIT_COLLECTION.equals(r.getStatus()) ? null : found;
        return new RechargeVO(r.getRechargeNo(), r.getStatus(), r.getPlanNo(), r.getPlanTitle(),
                r.getPrincipalAmount(), r.getBonusAmount(), r.getCurrency(), r.getCollectionMethod(),
                r.getCollectionNote(), r.getPaymentRecordNo(), account == null ? null : account.getAccountNo(),
                account == null ? null : account.balance(),
                r.getCreatedAt() == null ? null
                        : r.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                UtcTime.millis(r.getReceivedAt()), UtcTime.millis(r.getCreditedAt()),
                UtcTime.millis(r.getReversedAt()), r.getCloseReason());
    }
}

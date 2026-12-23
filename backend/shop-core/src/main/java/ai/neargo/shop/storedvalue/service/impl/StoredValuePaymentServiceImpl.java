package ai.neargo.shop.storedvalue.service.impl;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.merchant.ManagerGrantPort;
import ai.neargo.shop.spi.trade.StoredValueTenderPort;
import ai.neargo.shop.spi.trade.StoredValueTenderPort.Attempt;
import ai.neargo.shop.spi.trade.StoredValueTenderPort.OpenCmd;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.PersonPort;
import ai.neargo.shop.storedvalue.dto.StoredValuePaymentVOs.ConfirmVO;
import ai.neargo.shop.storedvalue.dto.StoredValuePaymentVOs.MyPaymentVO;
import ai.neargo.shop.storedvalue.dto.StoredValuePaymentVOs.PaymentVO;
import ai.neargo.shop.storedvalue.entity.SvAccount;
import ai.neargo.shop.storedvalue.entity.SvHoldAllocation;
import ai.neargo.shop.storedvalue.entity.SvLot;
import ai.neargo.shop.storedvalue.entity.SvPlan;
import ai.neargo.shop.storedvalue.entity.SvUsage;
import ai.neargo.shop.storedvalue.entity.SvUseIntent;
import ai.neargo.shop.storedvalue.entity.SvVoucher;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.AccountMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.HoldAllocationMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.UsageMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.UseIntentMapper;
import ai.neargo.shop.storedvalue.service.StoredValueAllocationPolicy;
import ai.neargo.shop.storedvalue.service.StoredValueCurrency;
import ai.neargo.shop.storedvalue.service.StoredValueCustomers;
import ai.neargo.shop.storedvalue.service.StoredValueDigests;
import ai.neargo.shop.storedvalue.service.StoredValueLedger;
import ai.neargo.shop.storedvalue.service.StoredValueLedger.Change;
import ai.neargo.shop.storedvalue.service.StoredValueLedger.Posting;
import ai.neargo.shop.storedvalue.service.StoredValuePaymentService;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService.Recovered;
import ai.neargo.shop.storedvalue.service.StoredValueSettings;
import ai.neargo.shop.storedvalue.service.StoredValueTimes;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class StoredValuePaymentServiceImpl implements StoredValuePaymentService {

    private static final Logger log = LoggerFactory.getLogger(StoredValuePaymentServiceImpl.class);
    private static final String TENANT = StoredValueLedger.TENANT;
    private static final String WAIT_CONFIRM = "WAIT_CONFIRM";
    private static final String PROCESSING = "PROCESSING";
    private static final String SUCCEEDED = "SUCCEEDED";
    private static final String REJECTED = "REJECTED";
    private static final String REFUNDING = "REFUNDING";
    private static final String REFUNDED = "REFUNDED";
    private static final int RECOVER_AFTER_SECONDS = 30;
    private static final int STUCK_MINUTES = 10;

    private final UseIntentMapper intents;
    private final HoldAllocationMapper holds;
    private final UsageMapper usages;
    private final AccountMapper accounts;
    private final StoredValueLedger ledger;
    private final StoredValueCustomers customers;
    private final StoredValueCurrency currencies;
    private final StoredValueTenderPort tender;
    private final PersonPort people;
    private final MerchantQueryPort merchants;
    private final StoredValueSettings settings;
    private final ObjectProvider<ManagerGrantPort> grants;
    private final TransactionTemplate memberTx;

    public StoredValuePaymentServiceImpl(UseIntentMapper intents, HoldAllocationMapper holds, UsageMapper usages,
            AccountMapper accounts, StoredValueLedger ledger, StoredValueCustomers customers,
            StoredValueCurrency currencies, StoredValueTenderPort tender, PersonPort people,
            MerchantQueryPort merchants, StoredValueSettings settings, ObjectProvider<ManagerGrantPort> grants,
            @Qualifier(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER) PlatformTransactionManager manager) {
        this.intents = intents;
        this.holds = holds;
        this.usages = usages;
        this.accounts = accounts;
        this.ledger = ledger;
        this.customers = customers;
        this.currencies = currencies;
        this.tender = tender;
        this.people = people;
        this.merchants = merchants;
        this.settings = settings;
        this.grants = grants;
        this.memberTx = new TransactionTemplate(manager);
    }

    // ---- 店员 ----

    @Override
    public PaymentVO create(CreateCmd cmd) {
        settings.requirePayment();
        String hash = StoredValueDigests.hash(cmd.storeOrderNo(), cmd.customerRef(), cmd.memberNo(),
                cmd.amountMinor());
        Attempt prior = tender.replay(cmd.storeNo(), cmd.requestId(), hash).orElse(null);
        SvUseIntent known = prior == null ? null : intent(prior.paymentNo());
        if (known != null) return view(prior, known);
        var money = currencies.of(cmd.storeNo());
        money.requireWhole(cmd.amountMinor());
        String person = customers.require(cmd.entityNo(), cmd.storeNo(), cmd.operatorNo(), cmd.customerRef(),
                cmd.memberNo());
        SvAccount account = ledger.find(person, cmd.entityNo(), cmd.storeNo(), money.currency());
        if (account == null) throw BizException.of(ErrorCode.SV_BALANCE_INSUFFICIENT);
        requirePayable(account, cmd.amountMinor());
        Attempt attempt = prior != null ? prior : tender.open(new OpenCmd(cmd.entityNo(), cmd.storeNo(),
                cmd.storeOrderNo(), cmd.amountMinor(), money.currency(), cmd.requestId(), hash, cmd.operatorNo(),
                settings.confirmMinutes()));
        SvUseIntent intent = new SvUseIntent();
        intent.setTenantNo(TENANT);
        intent.setOperationNo(attempt.paymentNo());
        intent.setIntentType(SvUseIntent.USE);
        intent.setSourceType(SvUseIntent.SOURCE_TYPE);
        intent.setSourceNo(attempt.storeOrderNo());
        intent.setEntityNo(cmd.entityNo());
        intent.setStoreNo(cmd.storeNo());
        intent.setAssetKind(SvPlan.KIND);
        intent.setInstanceNo(account.getAccountNo());
        intent.setCurrency(attempt.currency());
        intent.setPayAmount(attempt.amountMinor());
        intent.setStatus(SvUseIntent.PREVIEWED);
        intent.setExpiresAt(LocalDateTime.ofInstant(attempt.expireAt(), ZoneOffset.UTC));
        try {
            intents.insert(intent);
        } catch (DuplicateKeyException race) {
            intent = intent(attempt.paymentNo());
        }
        return view(attempt, intent);
    }

    @Override
    public PaymentVO get(String entityNo, String storeNo, String paymentNo) {
        return view(attempt(entityNo, storeNo, paymentNo), intent(paymentNo));
    }

    @Override
    public PaymentVO cancel(String entityNo, String storeNo, String paymentNo) {
        attempt(entityNo, storeNo, paymentNo);
        Attempt closed = tender.close(paymentNo, false);
        if (StoredValueTenderPort.ACCEPTED.equals(closed.status())) {
            throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        }
        drop(paymentNo);
        return view(closed, intent(paymentNo));
    }

    @Override
    public PaymentVO refund(RefundCmd cmd) {
        if (cmd.operatorNo() == null || cmd.operatorNo().isBlank()) {
            throw BizException.of(ErrorCode.PAY_REFUND_OPERATOR_REQUIRED);
        }
        String paymentNo = cmd.paymentNo();
        attempt(cmd.entityNo(), cmd.storeNo(), paymentNo);
        // 顾客刚确认、还没扣完的先扣完，退才有得退
        finish(paymentNo);
        Attempt paid = tender.find(paymentNo).orElseThrow();
        if (!StoredValueTenderPort.ACCEPTED.equals(paid.status())) {
            throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        }
        if (!cmd.canRefund()) requireGrant(cmd);
        if (!refunded(paymentNo)) tender.refund(paymentNo, cmd.operatorNo(), cmd.reason());
        return refunded(paymentNo) ? view(paid, REFUNDED) : view(paid, REFUNDING);
    }

    /** 同一笔付款重发，用过的那张授权单仍然有效 */
    private void requireGrant(RefundCmd cmd) {
        ManagerGrantPort port = grants.getIfAvailable();
        if (cmd.grantNo() == null || cmd.grantNo().isBlank() || port == null) {
            throw BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN, BizPerms.labelOf(BizPerms.SV_REFUND));
        }
        port.consume(cmd.entityNo(), cmd.storeNo(), cmd.grantNo(), BizPerms.SV_REFUND, cmd.operatorNo(),
                "SVR:" + cmd.paymentNo());
    }

    // ---- 顾客 ----

    @Override
    public List<MyPaymentVO> mine(String userNo) {
        List<SvAccount> mine = people.findByUser(userNo).map(p -> accounts.selectList(
                Wrappers.<SvAccount>lambdaQuery().eq(SvAccount::getTenantNo, TENANT)
                        .eq(SvAccount::getCustomerNo, p.personNo()))).orElseGet(List::of);
        if (mine.isEmpty()) return List.of();
        Map<String, SvAccount> byNo = mine.stream().collect(Collectors.toMap(SvAccount::getAccountNo,
                Function.identity()));
        return intents.selectList(ours().in(SvUseIntent::getInstanceNo, byNo.keySet())
                        .eq(SvUseIntent::getStatus, SvUseIntent.PREVIEWED)
                        .gt(SvUseIntent::getExpiresAt, StoredValueTimes.now()).orderByDesc(SvUseIntent::getId)).stream()
                .map(i -> myView(tender.find(i.getOperationNo()).orElseThrow(), i, byNo.get(i.getInstanceNo())))
                .filter(v -> WAIT_CONFIRM.equals(v.status())).toList();
    }

    @Override
    public MyPaymentVO myPayment(String userNo, String paymentNo) {
        Mine m = requireMine(userNo, paymentNo);
        return myView(tender.find(paymentNo).orElseThrow(), m.intent(), m.account());
    }

    @Override
    public ConfirmVO confirm(String userNo, String paymentNo, long amountMinor) {
        SvUseIntent intent = requireMine(userNo, paymentNo).intent();
        if (amountMinor != intent.getPayAmount()) throw BizException.of(ErrorCode.SV_PAYMENT_AMOUNT_CHANGED);
        if (SvUseIntent.PREVIEWED.equals(intent.getStatus())) {
            // 已经撤回、过期的先看一眼，免得白白冻结一次；真正算数的是收下那一步
            if (!StoredValueTenderPort.WAITING.equals(tender.find(paymentNo).orElseThrow().status())) {
                drop(paymentNo);
                throw BizException.of(ErrorCode.SV_PAYMENT_EXPIRED);
            }
            memberTx.executeWithoutResult(tx -> hold(paymentNo, userNo));
        }
        try {
            finish(paymentNo);
        } catch (RuntimeException e) {
            // 钱已经占住，结果由恢复任务定；顾客看到「处理中」
            log.warn("[stored-value] 付款 {} 确认后没做完，恢复任务会再做", paymentNo, e);
        }
        SvUseIntent done = intent(paymentNo);
        if (SvUseIntent.RELEASED.equals(done.getStatus())) throw BizException.of(ErrorCode.SV_PAYMENT_EXPIRED);
        return new ConfirmVO(paymentNo, SvUseIntent.COMMITTED.equals(done.getStatus()) ? SUCCEEDED : PROCESSING,
                account(done.getInstanceNo()).balance());
    }

    @Override
    public MyPaymentVO reject(String userNo, String paymentNo) {
        requireMine(userNo, paymentNo);
        Attempt closed = tender.close(paymentNo, true);
        if (StoredValueTenderPort.ACCEPTED.equals(closed.status())) {
            throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        }
        drop(paymentNo);
        return myPayment(userNo, paymentNo);
    }

    // ---- 任务 ----

    @Override
    public Recovered recover(int limit) {
        List<SvUseIntent> due = intents.selectList(ours().eq(SvUseIntent::getStatus, SvUseIntent.HELD)
                .lt(SvUseIntent::getUpdatedAt, LocalDateTime.now().minusSeconds(RECOVER_AFTER_SECONDS))
                .orderByAsc(SvUseIntent::getUpdatedAt).last("LIMIT " + limit));
        int done = 0;
        for (SvUseIntent i : due) {
            try {
                finish(i.getOperationNo());
                done++;
            } catch (RuntimeException e) {
                log.warn("[stored-value] 付款 {} 还没做完", i.getOperationNo(), e);
                // 排到后面去，别让一笔坏的占着每轮的位置
                intents.update(move(i, SvUseIntent.HELD, SvUseIntent.HELD));
            }
        }
        long stuck = intents.selectCount(ours().eq(SvUseIntent::getStatus, SvUseIntent.HELD)
                .lt(SvUseIntent::getExpiresAt, StoredValueTimes.now().minusMinutes(STUCK_MINUTES)));
        return new Recovered(done, due.size() - done, stuck);
    }

    @Override
    public int expire(int limit) {
        List<String> expired = tender.expire(limit);
        // 只放没冻结过的；已冻结的由恢复任务按收没收下来定
        intents.update(Wrappers.<SvUseIntent>lambdaUpdate().eq(SvUseIntent::getTenantNo, TENANT)
                .eq(SvUseIntent::getSourceType, SvUseIntent.SOURCE_TYPE)
                .eq(SvUseIntent::getStatus, SvUseIntent.PREVIEWED)
                .le(SvUseIntent::getExpiresAt, StoredValueTimes.now())
                .set(SvUseIntent::getStatus, SvUseIntent.RELEASED).set(SvUseIntent::getUpdatedAt, LocalDateTime.now()));
        return expired.size();
    }

    // ---- 三步 ----

    /** ① 占住余额。并发点两次，后一次看到已经不是待确认就跳过 */
    private void hold(String paymentNo, String userNo) {
        SvUseIntent intent = lock(paymentNo);
        if (!SvUseIntent.PREVIEWED.equals(intent.getStatus())) return;
        SvAccount account = ledger.lock(intent.getInstanceNo());
        requirePayable(account, intent.getPayAmount());
        List<Change> parts = StoredValueAllocationPolicy.allocate(ledger.lockLots(account.getAccountNo()),
                intent.getPayAmount());
        ledger.hold(account, parts);
        for (Change part : parts) {
            SvHoldAllocation h = new SvHoldAllocation();
            h.setTenantNo(TENANT);
            h.setOperationNo(paymentNo);
            h.setLotNo(part.lot().getLotNo());
            h.setPrincipalAmount(part.principal());
            h.setBonusAmount(part.bonus());
            holds.insert(h);
        }
        intents.update(move(intent, SvUseIntent.PREVIEWED, SvUseIntent.HELD).set(SvUseIntent::getUserNo, userNo));
    }

    /** ② 问订单收不收，③ 收了就扣、不收就放。每一步都能重做 */
    private void finish(String paymentNo) {
        if (!SvUseIntent.HELD.equals(intent(paymentNo).getStatus())) return;
        boolean accepted = tender.accept(paymentNo);
        memberTx.executeWithoutResult(tx -> settle(paymentNo, accepted));
    }

    private void settle(String paymentNo, boolean accepted) {
        SvUseIntent intent = lock(paymentNo);
        if (!SvUseIntent.HELD.equals(intent.getStatus())) return;
        // 停用的账户也照常扣完：订单已经付清了
        SvAccount account = ledger.lock(intent.getInstanceNo());
        Map<String, SvLot> lots = ledger.lockLots(account.getAccountNo()).stream()
                .collect(Collectors.toMap(SvLot::getLotNo, Function.identity()));
        List<Change> release = holds.selectList(Wrappers.<SvHoldAllocation>lambdaQuery()
                        .eq(SvHoldAllocation::getTenantNo, TENANT).eq(SvHoldAllocation::getOperationNo, paymentNo)
                        .orderByAsc(SvHoldAllocation::getId)).stream()
                .map(h -> new Change(lots.get(h.getLotNo()), -h.getPrincipalAmount(), -h.getBonusAmount())).toList();
        ledger.hold(account, release);
        if (!accepted) {
            intents.update(move(intent, SvUseIntent.HELD, SvUseIntent.RELEASED));
            return;
        }
        // 解冻多少就扣多少
        ledger.post(account, new Posting(SvVoucher.CONSUME, paymentNo, intent.getSourceNo(), null, null, null),
                release);
        String usageNo = BizKey.next(BizKey.PROMO_USAGE);
        usages.insert(usage(intent, usageNo));
        intents.update(move(intent, SvUseIntent.HELD, SvUseIntent.COMMITTED)
                .set(SvUseIntent::getCommittedAt, StoredValueTimes.now()).set(SvUseIntent::getUsageNo, usageNo));
    }

    private static SvUsage usage(SvUseIntent i, String usageNo) {
        SvUsage u = new SvUsage();
        u.setTenantNo(TENANT);
        u.setUsageNo(usageNo);
        u.setUsageType(SvUsage.USE);
        u.setPromoType(SvUsage.ENTITLEMENT);
        u.setInstanceNo(i.getInstanceNo());
        u.setOperationNo(i.getOperationNo());
        u.setUserNo(i.getUserNo());
        u.setEntityNo(i.getEntityNo());
        u.setStoreNo(i.getStoreNo());
        u.setAssetKind(i.getAssetKind());
        u.setRedeemMode(SvUsage.POS_ORDER);
        u.setUnits(1);
        u.setAmountMinor(i.getPayAmount());
        u.setCurrency(i.getCurrency());
        u.setSourceOrderNo(i.getSourceNo());
        u.setSubOrderNo(i.getSourceNo());
        u.setStatus(SvUsage.COMMITTED);
        u.setOccurredAt(StoredValueTimes.now());
        u.setProtocol(SvUsage.STANDARD);
        return u;
    }

    /** 没冻结过的意图作废；冻结了的不动 */
    private void drop(String paymentNo) {
        SvUseIntent i = intent(paymentNo);
        if (i != null) intents.update(move(i, SvUseIntent.PREVIEWED, SvUseIntent.RELEASED));
    }

    // ---- 读 ----

    private record Mine(SvUseIntent intent, SvAccount account) {
    }

    /** 只有账户本人看得到；别人的一律说没有 */
    private Mine requireMine(String userNo, String paymentNo) {
        SvUseIntent i = intent(paymentNo);
        if (i == null) throw BizException.of(ErrorCode.NOT_FOUND);
        SvAccount a = account(i.getInstanceNo());
        if (people.findByUser(userNo).filter(p -> p.personNo().equals(a.getCustomerNo())).isEmpty()) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return new Mine(i, a);
    }

    private static void requirePayable(SvAccount a, long amount) {
        if (!SvAccount.ACTIVE.equals(a.getStatus())) throw BizException.of(ErrorCode.SV_ACCOUNT_DISABLED);
        if (a.available() < amount) throw BizException.of(ErrorCode.SV_BALANCE_INSUFFICIENT);
    }

    private Attempt attempt(String entityNo, String storeNo, String paymentNo) {
        return tender.find(paymentNo).filter(a -> a.entityNo().equals(entityNo) && a.storeNo().equals(storeNo))
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
    }

    private SvAccount account(String accountNo) {
        return accounts.selectOne(Wrappers.<SvAccount>lambdaQuery().eq(SvAccount::getTenantNo, TENANT)
                .eq(SvAccount::getAccountNo, accountNo));
    }

    private SvUseIntent intent(String paymentNo) {
        return intents.selectOne(ours().eq(SvUseIntent::getOperationNo, paymentNo));
    }

    private SvUseIntent lock(String paymentNo) {
        return intents.selectOne(ours().eq(SvUseIntent::getOperationNo, paymentNo).last("FOR UPDATE"));
    }

    private static LambdaQueryWrapper<SvUseIntent> ours() {
        return Wrappers.<SvUseIntent>lambdaQuery().eq(SvUseIntent::getTenantNo, TENANT)
                .eq(SvUseIntent::getSourceType, SvUseIntent.SOURCE_TYPE);
    }

    private static LambdaUpdateWrapper<SvUseIntent> move(SvUseIntent i, String from, String to) {
        return Wrappers.<SvUseIntent>lambdaUpdate().eq(SvUseIntent::getId, i.getId()).eq(SvUseIntent::getStatus, from)
                .set(SvUseIntent::getStatus, to).set(SvUseIntent::getUpdatedAt, LocalDateTime.now());
    }

    private PaymentVO view(Attempt a, SvUseIntent i) {
        return view(a, status(a, i));
    }

    private PaymentVO view(Attempt a, String status) {
        String url = settings.confirmUrl().isBlank() ? null : settings.confirmUrl() + a.paymentNo();
        return new PaymentVO(a.paymentNo(), status, a.storeOrderNo(), a.amountMinor(), a.currency(),
                a.expireAt().toEpochMilli(), url);
    }

    private MyPaymentVO myView(Attempt a, SvUseIntent i, SvAccount account) {
        String status = status(a, i);
        long after = WAIT_CONFIRM.equals(status) || PROCESSING.equals(status) ? account.balance() - a.amountMinor()
                : account.balance();
        return new MyPaymentVO(a.paymentNo(), status, a.storeNo(),
                merchants.storeNames(List.of(a.storeNo())).get(a.storeNo()), a.storeOrderNo(), a.currency(),
                a.orderAmountMinor(), a.amountMinor(), account.balance(), after, a.expireAt().toEpochMilli());
    }

    private String status(Attempt a, SvUseIntent i) {
        if (i != null && SvUseIntent.HELD.equals(i.getStatus())) return PROCESSING;
        if (StoredValueTenderPort.ACCEPTED.equals(a.status())) return refunded(a.paymentNo()) ? REFUNDED : SUCCEEDED;
        if (StoredValueTenderPort.WAITING.equals(a.status())) return WAIT_CONFIRM;
        return a.rejected() ? REJECTED : a.status();
    }

    private boolean refunded(String paymentNo) {
        return ledger.voucher(SvVoucher.CONSUME, paymentNo).flatMap(v -> ledger.reversalOf(SvVoucher.REFUND,
                v.getVoucherNo())).isPresent();
    }
}

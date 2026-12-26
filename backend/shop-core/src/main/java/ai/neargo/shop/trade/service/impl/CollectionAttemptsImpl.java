package ai.neargo.shop.trade.service.impl;

import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.ACTIVE;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.CANCELLED;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.CLOSING;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.CREATING;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.ENDED;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.EXPIRED;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.FAILED;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.PENDING;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.REPLACED;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.SUCCEEDED;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.UNKNOWN;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.UNRESOLVED;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.job.RecoveryBatch;
import ai.neargo.shop.job.RecoveryBatch.Outcome;
import ai.neargo.shop.spi.pay.CollectionStatusPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.store.entity.OrdTerminalPayment;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus;
import ai.neargo.shop.trade.service.CollectionAttempts;
import ai.neargo.shop.trade.service.CollectionEntry;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreOrderSplitService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@link CollectionAttempts} 的实现：收款码、付款链接在 {@code ord_terminal_payment} 里的行（entry = COLLECT_QR / COLLECT_LINK，
 * terminal_no 为空，attempt_no = SOC 单号）。入账仍走 {@link StoreOrderSettlementService#attachCollection}（按支付单号去重，
 * 与推送谁先到都一样）；本类只让这笔尝试的状态跟上，并和终端收款共用 {@code active_key} 互斥。
 */
@Service
public class CollectionAttemptsImpl implements CollectionAttempts {

    private static final Logger log = LoggerFactory.getLogger(CollectionAttemptsImpl.class);
    private static final String TENANT = "MAIN";
    /** 建单结果不明又没拿到支付单号：过期后再等这么久就放开子单（真付了的由收款码补漏任务按订单号入账） */
    private static final Duration UNCONFIRMED_GRACE = Duration.ofMinutes(5);
    private static final Duration RECONCILE_GRACE = Duration.ofSeconds(60);
    /** 了结后还回查这么久 */
    private static final Duration RECHECK_WINDOW = Duration.ofDays(1);
    /** 收款码最长的有效期（near-pay 上限 1440 分钟）；只用来让扫描按建单时间走索引 */
    private static final Duration LONGEST_VALID = Duration.ofDays(1);
    private static final Duration RECHECK_AT_MOST = Duration.ofHours(1);
    static final String NOT_CONFIRMED = "NOT_CONFIRMED";

    private final TerminalPaymentMapper attempts;
    private final SubOrderMapper subOrders;
    private final StoreOrderSettlementService settlements;
    private final ObjectProvider<CollectionStatusPort> statuses;
    private final TransactionTemplate writes;
    private final Clock clock;

    @Autowired
    public CollectionAttemptsImpl(TerminalPaymentMapper attempts, SubOrderMapper subOrders,
            StoreOrderSettlementService settlements, ObjectProvider<CollectionStatusPort> statuses,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager) {
        this(attempts, subOrders, settlements, statuses, manager, Clock.systemDefaultZone());
    }

    CollectionAttemptsImpl(TerminalPaymentMapper attempts, SubOrderMapper subOrders,
            StoreOrderSettlementService settlements, ObjectProvider<CollectionStatusPort> statuses,
            PlatformTransactionManager manager, Clock clock) {
        this.attempts = attempts;
        this.subOrders = subOrders;
        this.settlements = settlements;
        this.statuses = statuses;
        this.writes = new TransactionTemplate(manager);
        this.writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
    }

    @Autowired(required = false)
    private ai.neargo.shop.trade.service.StoreCollectionReceipts receipts;

    /** 按份收之前关掉顾客打开着的线上付款；单测装配可为空 */
    @Autowired(required = false)
    private OnlineCheckoutGate onlineCheckout;

    // ------------------------------------------------------------------ 建

    @Override
    public Begun begin(String entityNo, String storeNo, String storeOrderNo, String presentAs, String attemptNo,
                       long amountMinor, String currency, Instant expireAt, String operatorNo, String shareNo) {
        String entry = CollectionEntry.ofPresentAs(presentAs);
        if (onlineCheckout != null) {
            onlineCheckout.requireNotPaidOnline(storeOrderNo);
            onlineCheckout.closeBeforePartial(storeOrderNo, amountMinor);
        }
        return unscoped(() -> writes.execute(tx -> {
            OrdSubOrder sub = subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                    .eq("store_no", storeNo).eq("store_order_no", storeOrderNo).last("FOR UPDATE"));
            if (sub == null) throw BizException.of(ErrorCode.NOT_FOUND);
            OrdTerminalPayment same = byAttempt(attemptNo);
            if (same != null) {
                if (!storeOrderNo.equals(same.getStoreOrderNo())) throw BizException.of(ErrorCode.CONFLICT);
                // 按份收的请求键只认这一份、只认还没了结的那笔；作废过的要换新键
                boolean byShare = shareNo != null || shareOf(same) != null;
                if (byShare && (!CollectionShares.matches(same, shareNo) || !UNRESOLVED.contains(same.getStatus()))) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
                return new Begun(attemptNo, true, null, null);
            }
            // 锁内再核一次：等锁期间可能已收清（记现金）或取消，按旧金额出码会让顾客多付一次
            if (!OrdSubOrder.WAIT_PAY.equals(sub.getStatus())) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
            if (!currency.equals(sub.getCurrency())) throw BizException.of(ErrorCode.STORE_ORDER_CURRENCY_MISMATCH);
            long paid = settlements.paidMinor(entityNo, storeNo, storeOrderNo, currency);
            long due = sub.getPayAmount() - paid;
            if (due <= 0) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
            if (shareNo != null) due = Math.min(due, splits().shareDue(entityNo, storeNo, storeOrderNo, shareNo));
            if (amountMinor != due) throw BizException.of(ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE);
            if (onlineCheckout != null) onlineCheckout.requireClosed(sub, paid + amountMinor);
            OrdTerminalPayment active = activeOf(storeOrderNo);
            if (active != null && CollectionEntry.STORED_VALUE.equals(active.getEntry())
                    && revokeStoredValue(active)) active = null;
            String replaced = null, replacedStatus = null;
            if (active != null) {
                if (!CollectionEntry.COLLECT.contains(active.getEntry())) {
                    throw BizException.of(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS);
                }
                if (!sameTarget(active, shareNo) || !PENDING.equals(active.getStatus())
                        || !transition(active.getAttemptNo(), Set.of(PENDING), REPLACED, null)) {
                    throw BizException.of(ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS);
                }
                replaced = active.getAttemptNo();
                replacedStatus = PENDING;
            }
            var row = new OrdTerminalPayment();
            row.setTenantNo(TENANT);
            row.setAttemptNo(attemptNo);
            row.setEntityNo(entityNo);
            row.setStoreNo(storeNo);
            row.setPayGroupNo(sub.getPayGroupNo());
            row.setStoreOrderNo(storeOrderNo);
            row.setEntry(entry);
            row.setPresentAs(presentAs);
            row.setAmountMinor(amountMinor);
            row.setCurrency(currency);
            row.setStatus(CREATING);
            row.setIdemKey(attemptNo);
            row.setRequestSha256(CollectionShares.collectDigest(entry, amountMinor, currency, shareNo));
            row.setExpireAt(local(expireAt));
            row.setOperatorNo(operatorNo);
            attempts.insert(row);
            return new Begun(attemptNo, false, replaced, replacedStatus);
        }));
    }

    @Override
    public void created(String attemptNo, String payOrderNo, Instant expireAt) {
        var w = update(attemptNo, Set.of(CREATING, UNKNOWN, PENDING), PENDING).set("pay_order_no", payOrderNo);
        if (expireAt != null) w.set("expire_at", local(expireAt));
        unscoped(() -> attempts.update(null, w));
    }

    @Override
    public void rejected(Begun begun, String failCode) {
        if (!begun.replayed()) transition(begun.attemptNo(), Set.of(CREATING, UNKNOWN), FAILED, failCode);
        if (begun.replaced() != null) transition(begun.replaced(), Set.of(REPLACED), begun.replacedStatus(), null);
    }

    @Override
    public void unknown(String attemptNo) {
        transition(attemptNo, Set.of(CREATING), UNKNOWN, "CREATE_UNKNOWN");
    }

    // ------------------------------------------------------------------ 撤回

    @Override
    public boolean revokeActive(String storeNo, String storeOrderNo, String operatorNo) {
        OrdTerminalPayment active = unscoped(() -> activeOf(storeOrderNo));
        if (active == null || !revocable(active)) return true;
        return revoke(active, operatorNo);
    }

    @Override
    public boolean revokeFor(String storeNo, String storeOrderNo, String shareNo, String operatorNo) {
        OrdTerminalPayment active = unscoped(() -> activeOf(storeOrderNo));
        if (active == null || !revocable(active)) return true;
        // 等顾客确认的储值付款收的总是整单，换成别的方式收就撤掉它
        if (CollectionEntry.STORED_VALUE.equals(active.getEntry())) return revoke(active, operatorNo);
        return unscoped(() -> sameTarget(active, shareNo)) && revoke(active, operatorNo);
    }

    @Override
    public java.util.Optional<Collected> collected(String attemptNo, String storeOrderNo, String shareNo) {
        OrdTerminalPayment row = unscoped(() -> byAttempt(attemptNo));
        if (row == null) return java.util.Optional.empty();
        if (!storeOrderNo.equals(row.getStoreOrderNo()) || !CollectionShares.matches(row, shareNo)) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return SUCCEEDED.equals(row.getStatus()) ? java.util.Optional.of(new Collected(row.getPayOrderNo(),
                row.getAmountMinor(), row.getCurrency(), row.getEntry(),
                row.getExpireAt().atZone(clock.getZone()).toInstant())) : java.util.Optional.empty();
    }

    /** 分帐（TDD-餐饮分账收款）；没装分帐服务的装配里没有按份收款 */
    private ObjectProvider<StoreOrderSplitService> splitService;

    @Autowired(required = false)
    public void setSplits(ObjectProvider<StoreOrderSplitService> splits) {
        this.splitService = splits;
    }

    private StoreOrderSplitService splits() {
        var found = splitService == null ? null : splitService.getIfAvailable();
        if (found == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        return found;
    }

    /** 待付的那笔与这次收的是不是同一个目标：同一份，或者都不是按份收 */
    private boolean sameTarget(OrdTerminalPayment active, String shareNo) {
        return java.util.Objects.equals(shareNo, shareOf(active));
    }

    /** 这笔收的是当前方案的哪一份；没分帐、没按份收为 null */
    private String shareOf(OrdTerminalPayment row) {
        var found = splitService == null ? null : splitService.getIfAvailable();
        if (found == null) return null;
        var plan = found.current(new StoreOrderSplitService.Scope(row.getEntityNo(), row.getStoreNo(), "SYSTEM"),
                row.getStoreOrderNo());
        return plan == null ? null : CollectionShares.shareOf(row,
                plan.shares().stream().map(StoreOrderSplitService.ShareView::shareNo).toList());
    }

    @Override
    public void cancel(String attemptNo, String operatorNo) {
        OrdTerminalPayment row = unscoped(() -> byAttempt(attemptNo));
        if (row == null || !revocable(row)) throw BizException.of(ErrorCode.NOT_FOUND);
        if (SUCCEEDED.equals(row.getStatus())) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        if (UNRESOLVED.contains(row.getStatus()) && !revoke(row, operatorNo)) {
            throw BizException.of(ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS);
        }
    }

    /**
     * 按支付单号作废这一张（near-pay 先向渠道补查收口），作废成功才放开这一行。建单结果不明、还没拿到支付单号的行
     * 说不准 near-pay 那边有没有这张单，不放，等对账。作废调用不可达时停在 CLOSING（仍占子单），对账回查后收尾。
     */
    private boolean revoke(OrdTerminalPayment row, String operatorNo) {
        if (CollectionEntry.STORED_VALUE.equals(row.getEntry())) return revokeStoredValue(row);
        CollectionStatusPort port = statuses.getIfAvailable();
        if (port == null || row.getPayOrderNo() == null) return false;
        String before = row.getStatus();
        if (!transition(row.getAttemptNo(), Set.of(before), CLOSING, null)) return false;
        boolean voided;
        try {
            voided = port.voidOne(row.getStoreNo(), row.getPayOrderNo(), operatorNo);
        } catch (RuntimeException unavailable) {
            log.warn("[collection-attempt] 作废调用失败 attempt={} cause={}", row.getAttemptNo(), unavailable.toString());
            return false;
        }
        if (!voided) {
            transition(row.getAttemptNo(), Set.of(CLOSING), before, null);
            return false;
        }
        return transition(row.getAttemptNo(), Set.of(CLOSING), CANCELLED, null);
    }

    /** 顾客还没确认就不涉及钱，改本地状态即可。正好被确认的那笔已经收下，也不再占着订单 */
    private boolean revokeStoredValue(OrdTerminalPayment row) {
        transition(row.getAttemptNo(), Set.of(PENDING), row.getExpireAt().isAfter(now()) ? CANCELLED : EXPIRED, null);
        return !ACTIVE.contains(unscoped(() -> attempts.selectOne(new QueryWrapper<OrdTerminalPayment>()
                .eq("id", row.getId()).last("FOR UPDATE"))).getStatus());
    }

    private static boolean revocable(OrdTerminalPayment row) {
        return CollectionEntry.COLLECT.contains(row.getEntry()) || CollectionEntry.STORED_VALUE.equals(row.getEntry());
    }

    @Override
    public java.util.Optional<String> entryOf(String attemptNo) {
        return java.util.Optional.ofNullable(unscoped(() -> byAttempt(attemptNo))).map(OrdTerminalPayment::getEntry);
    }

    // ------------------------------------------------------------------ 对账

    @Override
    public RecoveryBatch.Tally reconcile(int limit) {
        CollectionStatusPort port = statuses.getIfAvailable();
        if (port == null) return new RecoveryBatch.Tally(0, 0, 0);
        LocalDateTime cutoff = now().minus(RECONCILE_GRACE);
        List<OrdTerminalPayment> due = unscoped(() -> attempts.selectList(new QueryWrapper<OrdTerminalPayment>()
                .in("status", UNRESOLVED).in("entry", CollectionEntry.COLLECT).lt("created_at", cutoff)
                .lt("updated_at", cutoff).orderByAsc("updated_at", "id").last("LIMIT " + Math.max(1, limit))));
        return RecoveryBatch.run(due, row -> Outcome.of(settle(port, row)),
                (row, e) -> log.warn("[collection-attempt] 对账回查失败 attempt={} cause={}", row.getAttemptNo(),
                        e.toString()));
    }

    private boolean settle(CollectionStatusPort port, OrdTerminalPayment row) {
        if (row.getPayOrderNo() == null) {
            // 建单结果不明且一直没拿到支付单号：过期后放开子单；真付了的由收款码补漏任务按订单号入账
            boolean stale = row.getExpireAt() != null && row.getExpireAt().plus(UNCONFIRMED_GRACE).isBefore(now());
            return stale && transition(row.getAttemptNo(), UNRESOLVED, EXPIRED, NOT_CONFIRMED);
        }
        var found = port.status(row.getStoreNo(), row.getStoreOrderNo(), row.getPayOrderNo());
        if (found.isEmpty()) return false;
        var s = found.get();
        switch (s.state()) {
            case CollectionStatusPort.PAID -> {
                return s.paid() != null && collect(row, s.paid(), UNRESOLVED);
            }
            case CollectionStatusPort.VOIDED -> {
                return transition(row.getAttemptNo(), UNRESOLVED, CANCELLED, null);
            }
            case CollectionStatusPort.EXPIRED -> {
                return transition(row.getAttemptNo(), UNRESOLVED, CLOSING.equals(row.getStatus()) ? CANCELLED : EXPIRED, null);
            }
            default -> {
                // 还开着：建单结果不明的补成待付；作废中（上次作废不可达）照旧，等店员或下一次作废
                if (!PENDING.equals(row.getStatus()) && !CLOSING.equals(row.getStatus())) {
                    transition(row.getAttemptNo(), Set.of(CREATING, UNKNOWN), PENDING, null);
                }
                return false;
            }
        }
    }

    /** 查到付成：入账，再把 {@code from} 里的这笔尝试记成已收 */
    private boolean collect(OrdTerminalPayment row, PaidCollection paid, Set<String> from) {
        settlements.attachCollection(paid);
        if (receipts != null) receipts.record(paid);
        return unscoped(() -> attempts.update(null, update(row.getAttemptNo(), from, SUCCEEDED)
                .set("paid_minor", paid.paidMinor()).set("pay_channel", paid.payChannel())
                .set("payment_method", paid.paymentMethod()).set("paid_at", now()))) == 1;
    }

    @Override
    public RecoveryBatch.Tally recheckEnded(int limit) {
        CollectionStatusPort port = statuses.getIfAvailable();
        if (port == null) return new RecoveryBatch.Tally(0, 0, 0);
        LocalDateTime now = now();
        List<OrdTerminalPayment> ended = unscoped(() -> attempts.selectList(new QueryWrapper<OrdTerminalPayment>()
                .in("status", ENDED).in("entry", CollectionEntry.COLLECT).isNotNull("pay_order_no")
                .ge("created_at", now.minus(RECHECK_WINDOW).minus(LONGEST_VALID))
                .ge("settled_at", now.minus(RECHECK_WINDOW)).lt("updated_at", now.minus(RECONCILE_GRACE))
                // updated_at 是上次查的时间：距上次查的时长赶上那时已了结的时长才再查，间隔因此逐次加倍
                .apply("(updated_at < {0} OR TIMESTAMPDIFF(SECOND,settled_at,updated_at)"
                        + " <= TIMESTAMPDIFF(SECOND,updated_at,{1}))", now.minus(RECHECK_AT_MOST), now)
                .notExists("SELECT 1 FROM ord_payment p WHERE p.pay_order_no=ord_terminal_payment.pay_order_no"
                        + " AND p.deleted=0")
                .orderByAsc("updated_at", "id").last("LIMIT " + Math.max(1, limit))));
        return RecoveryBatch.run(ended, row -> Outcome.of(paidAfterAll(port, row)),
                (row, e) -> log.warn("[collection-attempt] 已了结的码复查失败 attempt={} cause={}", row.getAttemptNo(),
                        e.toString()));
    }

    private boolean paidAfterAll(CollectionStatusPort port, OrdTerminalPayment row) {
        // 先记下查过再问：问不成的也等下一次，不会每轮都撞同一笔
        int claimed = unscoped(() -> attempts.update(null, new UpdateWrapper<OrdTerminalPayment>()
                .eq("id", row.getId()).in("status", ENDED).set("updated_at", now())));
        if (claimed != 1) return false;
        var paid = port.status(row.getStoreNo(), row.getStoreOrderNo(), row.getPayOrderNo())
                .filter(s -> CollectionStatusPort.PAID.equals(s.state())).map(CollectionStatusPort.Status::paid);
        if (paid.isEmpty()) return false;
        log.warn("[collection-attempt] {} 的收款码 {} 已是 {}，之后又付成 {}", row.getStoreOrderNo(), row.getAttemptNo(),
                row.getStatus(), paid.get().paidMinor());
        return collect(row, paid.get(), ENDED);
    }

    // ------------------------------------------------------------------ helpers

    /** 占着订单的那笔；异常收款与在收的并存时先给异常的 —— 它没处理完就不许换码 */
    private OrdTerminalPayment activeOf(String storeOrderNo) {
        return attempts.selectOne(new QueryWrapper<OrdTerminalPayment>().eq("tenant_no", TENANT)
                .eq("store_order_no", storeOrderNo).in("status", ACTIVE)
                .last("ORDER BY (status='EXCEPTION') DESC, id LIMIT 1"));
    }

    private OrdTerminalPayment byAttempt(String attemptNo) {
        return attempts.selectOne(new QueryWrapper<OrdTerminalPayment>().eq("tenant_no", TENANT)
                .eq("attempt_no", attemptNo));
    }

    private UpdateWrapper<OrdTerminalPayment> update(String attemptNo, Set<String> from, String to) {
        return CollectionAttemptStatus.move(TENANT, attemptNo, from, to, now());
    }

    private boolean transition(String attemptNo, Set<String> from, String to, String failCode) {
        var w = update(attemptNo, from, to);
        if (failCode != null) w.set("fail_code", failCode);
        return unscoped(() -> attempts.update(null, w)) == 1;
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private LocalDateTime local(Instant at) {
        return LocalDateTime.ofInstant(at, clock.getZone());
    }

    private static <T> T unscoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }
}

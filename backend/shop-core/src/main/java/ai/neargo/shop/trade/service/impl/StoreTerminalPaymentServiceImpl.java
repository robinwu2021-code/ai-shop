package ai.neargo.shop.trade.service.impl;

import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.ACTIVE;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.CANCELLED;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.CLOSING;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.CREATING;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.EXCEPTION;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.EXPIRED;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.FAILED;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.PENDING;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.RETURNED;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.SUCCEEDED;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.UNKNOWN;
import static ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus.UNRESOLVED;

import ai.neargo.shop.job.RecoveryBatch;
import ai.neargo.shop.numbering.BizNumber;
import ai.neargo.shop.numbering.SequenceNumbers;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.settle.StoreTerminalPaymentPort;
import ai.neargo.shop.spi.settle.StoreTerminalPaymentPort.Payment;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort.Outcome;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort.PaidFacts;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort.RefundFacts;
import ai.neargo.shop.store.entity.OrdTerminalPayment;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus;
import ai.neargo.shop.trade.payment.OrderPaymentTimes;
import ai.neargo.shop.trade.service.CollectionAttempts;
import ai.neargo.shop.trade.service.CollectionEntry;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreOrderSplitService;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService.CardView;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@link StoreTerminalPaymentService} 的实现（TDD-门店销售单指定终端收款 §2；状态与占用规则见审查单 §5）。
 *
 * <p><b>先落库再调支付服务</b>：CREATING 行先提交，再按尝试号建单（near-pay 按 outOrderNo 幂等），进程在两者之间崩溃时
 * 重放或补偿任务用同一尝试号重建 / 回查，不会出现两张支付单。建单超时置 UNKNOWN，只有明确拒绝才置 FAILED。
 *
 * <p><b>占用</b>：有 CREATING / PENDING / UNKNOWN / CLOSING / EXCEPTION 的行就不再发起（子单行锁内查，前四种另有
 * 生成列 {@code active_key} + 唯一键兜底；EXCEPTION 不进唯一键，晚到的付款才记得下来）；
 * 只有支付服务确认已关单 / 过期未付才释放，已付但核对不过（EXCEPTION）留给人工：整笔退回成功后置 RETURNED 才释放
 * （P3 review B5，经 {@code StoreTerminalRefundService#returnException}）。
 *
 * <p><b>入账</b>：子单行锁下调 {@link StoreOrderSettlementService#attachCollection}（同一交易事务），按支付单号去重。
 */
@Service
public class StoreTerminalPaymentServiceImpl implements StoreTerminalPaymentService {

    private static final Logger log = LoggerFactory.getLogger(StoreTerminalPaymentServiceImpl.class);
    private static final String TENANT = "MAIN";

    /** CREATING 回查不到支付单、超过这么久就当没建成（释放） */
    private static final Duration CREATE_GRACE = Duration.ofMinutes(2);
    private static final Duration RECONCILE_GRACE = Duration.ofSeconds(60);

    private final TerminalPaymentMapper attempts;
    private final OrderMapper orders;
    private final SubOrderMapper subOrders;
    private final OfflinePaymentMapper offlinePayments;
    private final StoreOrderSettlementService settlements;
    private final ObjectProvider<StoreTerminalPaymentPort> pay;
    private final CashSteps cashSteps;
    private final TransactionTemplate writes;
    private final Clock clock;
    private final Duration expireAfter;

    @Autowired
    public StoreTerminalPaymentServiceImpl(TerminalPaymentMapper attempts, OrderMapper orders, SubOrderMapper subOrders,
            OfflinePaymentMapper offlinePayments, StoreOrderSettlementService settlements,
            ObjectProvider<StoreTerminalPaymentPort> pay, CashSteps cashSteps,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            @Value("${shop.store-terminal-payment.expire-minutes:10}") long expireMinutes) {
        this(attempts, orders, subOrders, offlinePayments, settlements, pay, cashSteps, manager,
                Clock.systemDefaultZone(),
                Duration.ofMinutes(expireMinutes));
    }

    StoreTerminalPaymentServiceImpl(TerminalPaymentMapper attempts, OrderMapper orders, SubOrderMapper subOrders,
            OfflinePaymentMapper offlinePayments, StoreOrderSettlementService settlements,
            ObjectProvider<StoreTerminalPaymentPort> pay, CashSteps cashSteps, PlatformTransactionManager manager,
            Clock clock, Duration expireAfter) {
        this.attempts = attempts;
        this.orders = orders;
        this.subOrders = subOrders;
        this.offlinePayments = offlinePayments;
        this.settlements = settlements;
        this.pay = pay;
        this.cashSteps = cashSteps;
        this.writes = new TransactionTemplate(manager);
        this.writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
        this.expireAfter = expireAfter;
    }

    /** 按份收之前关掉顾客打开着的线上付款；单测装配可为空 */
    @Autowired(required = false)
    private OnlineCheckoutGate onlineCheckout;

    // ------------------------------------------------------------------ 发起

    @Override
    public AttemptView create(Scope scope, String storeOrderNo, CreateCmd cmd) {
        // near-pay 送渠道前核对 X-Staff-No 等于支付单 operator（AS-A3）：没有操作人就不建单，也不占子单
        if (scope.operatorNo() == null || scope.operatorNo().isBlank()) throw BizException.of(ErrorCode.PAY_OPERATOR_REQUIRED);
        StoreTerminalPaymentPort port = port();
        if (onlineCheckout != null) onlineCheckout.requireNotPaidOnline(storeOrderNo);
        // ADR-071 Q2：同单有待付的收款码 / 付款链接就先作废它；顾客可能正在付款时不发起
        if (collections != null && !collections.revokeFor(scope.storeNo(), storeOrderNo, cmd.splitShareNo(),
                scope.operatorNo())) {
            throw BizException.of(ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS);
        }
        // 没给金额就是收剩下的；按份收时那一份多少还没算，先当部分款
        if (onlineCheckout != null && (cmd.amountMinor() != null || cmd.splitShareNo() != null)) {
            onlineCheckout.closeBeforePartial(storeOrderNo, cmd.amountMinor() == null ? 0 : cmd.amountMinor());
        }
        // 摘要末段原是 productCode（S-5 起恒为空串），现放收款方式：刷卡仍为空串，已落库尝试的同 key 重放不会误判冲突
        String sha = CollectionShares.terminalDigest(cmd.terminalNo(), cmd.amountMinor(), cmd.currency(),
                productCode(cmd.method()), cmd.splitShareNo());
        OrdTerminalPayment row;
        boolean replayed;
        try {
            Reserved reserved = unscoped(() -> writes.execute(tx -> reserve(scope, storeOrderNo, cmd, sha)));
            row = reserved.row();
            replayed = reserved.replayed();
        } catch (DuplicateKeyException race) {
            // 同 key 并发首发，或另一台终端同时占了这张子单
            var same = byIdem(scope.storeNo(), cmd.idemKey());
            if (same == null) throw BizException.of(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS);
            if (!sha.equals(same.getRequestSha256())) throw BizException.of(ErrorCode.CONFLICT);
            row = same;
            replayed = true;
        }
        if (row.getPayOrderNo() == null && Set.of(CREATING, UNKNOWN).contains(row.getStatus())) {
            row = createRemote(port, row);
        }
        return view(row, replayed);
    }

    private record Reserved(OrdTerminalPayment row, boolean replayed) { }

    /** 子单行锁下校验并占位（CREATING）；同 key 重放返回原行 */
    private Reserved reserve(Scope scope, String storeOrderNo, CreateCmd cmd, String sha) {
        var same = byIdem(scope.storeNo(), cmd.idemKey());
        if (same != null && !sha.equals(same.getRequestSha256())) throw BizException.of(ErrorCode.CONFLICT);
        OrdSubOrder sub = lockSub(requireOrder(scope, storeOrderNo));
        OrdSubOrder order = sub;
        if (same != null) {
            if (!same.getStoreOrderNo().equals(sub.getStoreOrderNo())) throw BizException.of(ErrorCode.CONFLICT);
            return new Reserved(same, true);
        }
        if (!OrdSubOrder.WAIT_PAY.equals(sub.getStatus()) || !StoreOrderGate.counter(sub)) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        if (!order.getCurrency().equals(cmd.currency())) throw BizException.of(ErrorCode.STORE_ORDER_CURRENCY_MISMATCH);
        long paid = settlements.paidMinor(order.getEntityNo(), order.getStoreNo(), sub.getStoreOrderNo(),
                order.getCurrency()), due = order.getPayAmount() - paid;
        if (due <= 0) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        if (cmd.splitShareNo() != null) {
            var split = splits == null ? null : splits.getIfAvailable();
            if (split == null) throw BizException.of(ErrorCode.BAD_REQUEST);
            due = Math.min(due, split.shareDue(order.getEntityNo(), order.getStoreNo(), sub.getStoreOrderNo(),
                    cmd.splitShareNo()));
        }
        long amount = cmd.amountMinor() == null ? due : cmd.amountMinor();
        if (amount != due) throw BizException.of(ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE);
        if (onlineCheckout != null) onlineCheckout.requireClosed(sub, paid + amount);
        // near-pay 对 TWD 只收整数元（G4）：建单前就拦，不留一行注定失败的占位
        if (!cashSteps.onStep(amount, cmd.currency())) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (hasActive(sub.getStoreOrderNo())) throw BizException.of(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS);

        var row = new OrdTerminalPayment();
        row.setTenantNo(TENANT);
        row.setAttemptNo(sequences == null ? BizKey.next(BizKey.TERMINAL_PAYMENT_ATTEMPT)
                : sequences.next(BizNumber.TERMINAL_PAYMENT,
                        no -> unscoped(() -> attempts.selectCount(new QueryWrapper<OrdTerminalPayment>()
                                .eq("tenant_no", TENANT).eq("attempt_no", no))) > 0));
        row.setEntityNo(order.getEntityNo());
        row.setStoreNo(order.getStoreNo());
        row.setStoreOrderNo(sub.getStoreOrderNo());
        row.setTerminalNo(cmd.terminalNo());
        row.setAmountMinor(amount);
        row.setCurrency(order.getCurrency());
        row.setStatus(CREATING);
        row.setIdemKey(cmd.idemKey());
        row.setRequestSha256(sha);
        row.setExpireAt(now().plus(expireAfter));
        row.setOperatorNo(scope.operatorNo());
        row.setEntry(CollectionEntry.ofTerminalMethod(cmd.method()));
        attempts.insert(row);
        return new Reserved(row, false);
    }

    /** 按尝试号在支付服务建单；明确拒绝置 FAILED 并报错，调用失败置 UNKNOWN 留给回查 */
    private OrdTerminalPayment createRemote(StoreTerminalPaymentPort port, OrdTerminalPayment row) {
        StoreTerminalPaymentPort.Created created;
        try {
            created = port.create(new StoreTerminalPaymentPort.Create(row.getAttemptNo(), row.getStoreOrderNo(),
                    row.getEntityNo(), row.getStoreNo(), row.getTerminalNo(), row.getAmountMinor(), row.getCurrency(),
                    "门店销售 " + row.getStoreOrderNo(), row.getExpireAt().atZone(clock.getZone()).toInstant(),
                    row.getOperatorNo(), method(row)));
        } catch (BizException rejected) {
            transition(row, Set.of(CREATING, UNKNOWN), FAILED, rejected.errorCode().name(), null);
            throw rejected;
        } catch (RuntimeException unknown) {
            log.warn("[terminal-payment] 建单结果不明 attempt={} cause={}", row.getAttemptNo(), unknown.toString());
            transition(row, Set.of(CREATING), UNKNOWN, "CREATE_UNKNOWN", null);
            return reload(row.getAttemptNo());
        }
        if (created.rejectCode() != null) {
            transition(row, Set.of(CREATING, UNKNOWN), FAILED, created.rejectCode(), null);
            throw BizException.of(created.rejectCode().startsWith("PAY_CHANNEL")
                    ? ErrorCode.PAY_CHANNEL_UNAVAILABLE : ErrorCode.STORE_ORDER_TERMINAL_UNAVAILABLE);
        }
        transition(row, Set.of(CREATING, UNKNOWN), PENDING, null, created.payment().payOrderNo());
        return reload(row.getAttemptNo());
    }

    // ------------------------------------------------------------------ 读

    @Override
    public List<AttemptView> list(Scope scope, String storeOrderNo) {
        OrdSubOrder order = unscoped(() -> requireOrder(scope, storeOrderNo));
        return unscoped(() -> attempts.selectList(new QueryWrapper<OrdTerminalPayment>().eq("tenant_no", TENANT)
                .eq("store_order_no", order.getStoreOrderNo()).orderByDesc("id"))).stream().map(r -> view(r, false)).toList();
    }

    @Override
    public AttemptView get(Scope scope, String storeOrderNo, String attemptNo, boolean refresh) {
        OrdTerminalPayment row = requireAttempt(scope, storeOrderNo, attemptNo);
        if (refresh && UNRESOLVED.contains(row.getStatus())) {
            try {
                apply(attemptNo, null);
            } catch (RuntimeException unavailable) {
                // 端上主动刷新：支付服务暂时不可达就返回现状，补偿任务会接着查
                log.warn("[terminal-payment] 刷新回查失败 attempt={} cause={}", attemptNo, unavailable.toString());
            }
            row = reload(attemptNo);
        }
        return view(row, false);
    }

    // ------------------------------------------------------------------ 撤回

    @Override
    public AttemptView cancel(Scope scope, String storeOrderNo, String attemptNo) {
        OrdTerminalPayment row = requireAttempt(scope, storeOrderNo, attemptNo);
        if (!CollectionEntry.TERMINAL.contains(row.getEntry())) {
            if (collections == null) throw BizException.of(ErrorCode.PAY_CHANNEL_UNAVAILABLE);
            collections.cancel(attemptNo, scope.operatorNo());
            return view(reload(attemptNo), false);
        }
        if (SUCCEEDED.equals(row.getStatus())) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        if (!UNRESOLVED.contains(row.getStatus())) return view(row, false);
        String before = row.getStatus();
        transition(row, UNRESOLVED, CLOSING, null, null);
        Optional<Payment> closed;
        try {
            closed = port().close(row.getEntityNo(), row.getStoreNo(), row.getPayOrderNo(), attemptNo);
        } catch (BizException rejected) {
            // 支付服务明确拒绝关单：撤回没发生，退回原状态（否则停在 CLOSING 占住子单，补偿任务也只会照旧查）
            transition(row, Set.of(CLOSING), before, null, null);
            throw rejected;
        } catch (RuntimeException unavailable) {
            // 支付服务不可达：停在 CLOSING 继续占住子单，补偿任务回查确认后再释放
            log.warn("[terminal-payment] 关单调用失败 attempt={} cause={}", attemptNo, unavailable.toString());
            return view(reload(attemptNo), false);
        }
        if (closed.isPresent()) {
            Payment p = closed.get();
            if (p.paid()) {
                apply(attemptNo, null);
                throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
            }
            if ("CLOSED".equals(p.status())) {
                transition(row, Set.of(CLOSING), CANCELLED, null, p.payOrderNo());
            } else if (p.missing()) {
                // 查无此单：建单宽限期已过就当没建成（CANCELLED 释放），否则留给补偿任务
                closeMissing(reload(attemptNo));
            }
        }
        return view(reload(attemptNo), false);
    }

    /**
     * CLOSING 且支付服务查无此单：只在从没拿到支付单号、且建单已过宽限期时置 CANCELLED。
     * 有支付单号却查无此单是异常（归属不符等），不放，留给人工。
     */
    private boolean closeMissing(OrdTerminalPayment row) {
        if (row.getPayOrderNo() != null || row.getCreatedAt() == null
                || !row.getCreatedAt().plus(CREATE_GRACE).isBefore(now())) {
            return false;
        }
        return transition(row, Set.of(CLOSING), CANCELLED, "NOT_CREATED", null);
    }

    // ------------------------------------------------------------------ 应用结果

    @Override
    public Outcome apply(String attemptNo, String eventId, PaidFacts pushed) {
        return apply(attemptNo, eventId, pushed, false);
    }

    /** {@code refresh}：补偿对账时让支付服务先向渠道补查（AS-5）；推送与用户操作只读支付服务的现状 */
    private Outcome apply(String attemptNo, String eventId, PaidFacts pushed, boolean refresh) {
        OrdTerminalPayment row = unscoped(() -> byAttempt(attemptNo));
        // 收款码 / 付款链接（ADR-071）不经终端收款的推送与回查，由 CollectionAttempts 收尾
        if (row == null || !CollectionEntry.TERMINAL.contains(row.getEntry())) return Outcome.IGNORED;
        // 已退回的异常收款：钱已还给顾客，收款推送重到不再挂单
        if (SUCCEEDED.equals(row.getStatus()) || RETURNED.equals(row.getStatus())) return Outcome.DUPLICATE;
        if (EXCEPTION.equals(row.getStatus())) return Outcome.EXCEPTION;
        Optional<Payment> found = port().query(row.getEntityNo(), row.getStoreNo(), row.getPayOrderNo(), attemptNo, refresh);
        if (found.isEmpty()) {
            if (CREATING.equals(row.getStatus()) || UNKNOWN.equals(row.getStatus()) && row.getPayOrderNo() == null) {
                // 支付服务根本没有这张单：超过宽限期就当没建成，放开子单
                if (row.getCreatedAt() != null && row.getCreatedAt().plus(CREATE_GRACE).isBefore(now())) {
                    transition(row, Set.of(CREATING, UNKNOWN), FAILED, "NOT_CREATED", null);
                    return Outcome.APPLIED;
                }
            }
            // 撤回的是没建成的单（CREATING / UNKNOWN 撤回）：同一宽限期后 CANCELLED
            if (CLOSING.equals(row.getStatus()) && closeMissing(row)) return Outcome.APPLIED;
            return Outcome.PENDING;
        }
        Payment p = found.get();
        if (p.paid()) return settle(row, p, eventId, pushed);
        if ("CLOSED".equals(p.status())) {
            // 已是终态（撤回 / 过期 / 建单失败已收尾）：关单推送晚到，送达即可
            if (!UNRESOLVED.contains(row.getStatus())) return Outcome.DUPLICATE;
            // 只有支付服务确认已关单 / 过期未付才释放
            String to = CLOSING.equals(row.getStatus()) ? CANCELLED : EXPIRED;
            return transition(row, UNRESOLVED, to, null, p.payOrderNo()) ? Outcome.APPLIED : Outcome.PENDING;
        }
        if (row.getPayOrderNo() == null) {
            // 补记支付单号；建单中 / 结果不明的转待刷卡，撤回中的保持撤回中
            if (CLOSING.equals(row.getStatus())) transition(row, Set.of(CLOSING), CLOSING, null, p.payOrderNo());
            else transition(row, Set.of(CREATING, UNKNOWN), PENDING, null, p.payOrderNo());
        }
        // 撤回中但支付服务的单还开着（撤回时建单才到达，或上次关单不可达）：再请一次关单
        if (CLOSING.equals(row.getStatus())) return retryClose(reload(row.getAttemptNo()), eventId);
        return Outcome.PENDING;
    }

    private Outcome retryClose(OrdTerminalPayment row, String eventId) {
        Optional<Payment> closed;
        try {
            closed = port().close(row.getEntityNo(), row.getStoreNo(), row.getPayOrderNo(), row.getAttemptNo());
        } catch (RuntimeException notNow) {
            log.warn("[terminal-payment] 补关单失败 attempt={} cause={}", row.getAttemptNo(), notNow.toString());
            return Outcome.PENDING;
        }
        if (closed.isEmpty()) return Outcome.PENDING;
        Payment p = closed.get();
        if (p.paid()) return settle(row, p, eventId, null);
        if ("CLOSED".equals(p.status())) {
            return transition(row, Set.of(CLOSING), CANCELLED, null, p.payOrderNo()) ? Outcome.APPLIED : Outcome.PENDING;
        }
        return Outcome.PENDING;
    }

    /** 已付：核对后挂单；核对不过或销售单已不收款 → EXCEPTION（不改子单为已付，待人工） */
    private Outcome settle(OrdTerminalPayment row, Payment p, String eventId, PaidFacts pushed) {
        String mismatch = !row.getStoreNo().equals(p.storeNo()) ? "STORE_MISMATCH"
                : !row.getCurrency().equals(p.currency()) ? "CURRENCY_MISMATCH"
                : !row.getStoreOrderNo().equals(p.bizNo()) ? "BIZ_NO_MISMATCH"
                : !Objects.equals(row.getAmountMinor(), p.paidMinor()) ? "AMOUNT_MISMATCH"
                : row.getPayOrderNo() != null && !row.getPayOrderNo().equals(p.payOrderNo()) ? "PAY_ORDER_MISMATCH"
                // 契约 §3.2：以回查到的终端核对（推送里的终端只留痕）；回查没带终端号时不判
                : p.terminalNo() != null && !p.terminalNo().equals(row.getTerminalNo()) ? "TERMINAL_MISMATCH"
                : null;
        if (mismatch != null) {
            log.warn("[terminal-payment] 已付但核对不过 attempt={} payOrder={} reason={}", row.getAttemptNo(),
                    p.payOrderNo(), mismatch);
            markException(row, p, mismatch, eventId, CardFacts.of(p, pushed, now(), clock.getZone()));
            return Outcome.EXCEPTION;
        }
        return unscoped(() -> writes.execute(tx -> {
            // 锁序：合并支付单（行业先付单才有）→ 子单 → 尝试；下面入账要锁合并支付单，后锁会与现金收款、关单互等
            settlements.lockPayGroup(row.getStoreOrderNo());
            OrdSubOrder sub = subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                    .eq("store_order_no", row.getStoreOrderNo()).last("LIMIT 1 FOR UPDATE"));
            OrdTerminalPayment locked = attempts.selectOne(new QueryWrapper<OrdTerminalPayment>()
                    .eq("tenant_no", TENANT).eq("attempt_no", row.getAttemptNo()).last("LIMIT 1 FOR UPDATE"));
            if (SUCCEEDED.equals(locked.getStatus()) || RETURNED.equals(locked.getStatus())) return Outcome.DUPLICATE;
            if (EXCEPTION.equals(locked.getStatus())) return Outcome.EXCEPTION;
            if (pushed != null && pushed.terminalNo() != null && !pushed.terminalNo().equals(locked.getTerminalNo())) {
                // 以回查为准（入账按尝试号定子单，不按终端），只留痕
                log.warn("[terminal-payment] 推送的终端与发起时不同 attempt={} sent={} pushed={}", locked.getAttemptNo(),
                        locked.getTerminalNo(), pushed.terminalNo());
            }
            // 卡资料先写：付清时的收银小票事实按支付单号连到这一行取卡组织与末四位
            CardFacts card = CardFacts.of(p, pushed, now(), clock.getZone());
            card.write(attempts, locked.getId());
            boolean waiting = sub != null && OrdSubOrder.WAIT_PAY.equals(sub.getStatus());
            if (waiting && replaced(sub)) {
                // 22 号 D2：收银端已「保留原單，另開新單」，原单这笔才付成功 = 顾客可能被扣两次。不挂原单，留给 B5 退回或退新单
                log.warn("[terminal-payment] 原单已另开新单，这笔判为重复收款 attempt={} order={} payOrder={}",
                        locked.getAttemptNo(), sub.getStoreOrderNo(), p.payOrderNo());
                update(locked, EXCEPTION, DUPLICATE_AFTER_REORDER, p, eventId);
                return Outcome.EXCEPTION;
            }
            boolean attached = settlements.attachCollection(new PaidCollection(p.payOrderNo(), row.getStoreNo(),
                    row.getStoreOrderNo(), p.currency(), p.paidMinor(), p.payChannel(), card.paymentMethod(),
                    pushed == null ? null : pushed.payEntry()));
            String exception = attached && !waiting ? (sub != null && OrdSubOrder.CANCELLED.equals(sub.getStatus())
                    ? "LATE_PAYMENT" : "OVERPAID")
                    : !attached && offlinePayments.countCollection(p.payOrderNo()) == 0 ? "ATTACH_REJECTED" : null;
            update(locked, exception == null ? SUCCEEDED : EXCEPTION, exception, p, eventId);
            return exception == null ? Outcome.APPLIED : Outcome.EXCEPTION;
        }));
    }

    /** 22 号 D1：TPA 由统一号码工具发号（前缀 + yyMMdd + 6 位）；没有这个 bean 的装配（单测）退回 BizKey 随机号 */
    private SequenceNumbers sequences;

    @Autowired(required = false)
    public void setSequenceNumbers(SequenceNumbers sequences) {
        this.sequences = sequences;
    }

    /** 同一张表里的收款码 / 付款链接（ADR-071）；没有这个 bean 的装配（单测）只管终端收款 */
    private CollectionAttempts collections;

    @Autowired(required = false)
    public void setCollectionAttempts(CollectionAttempts collections) {
        this.collections = collections;
    }

    /** 分帐（TDD-餐饮分账收款）；没有这个 bean 的装配里不能按份收 */
    private ObjectProvider<StoreOrderSplitService> splits;

    @Autowired(required = false)
    public void setSplits(ObjectProvider<StoreOrderSplitService> splits) {
        this.splits = splits;
    }

    /** 22 号 D2 的异常原因：原单已被收银端另开的新单替代（新单未取消） */
    static final String DUPLICATE_AFTER_REORDER = "DUPLICATE_AFTER_REORDER";

    /**
     * 本店有没有一张还有效（未取消）的新单声明替代了这张原单。订单改造 K3：替代关系记在门店订单的
     * {@code replaces_store_order_no}（旧单由第 2 波从合并支付单的 {@code replaces_pay_group_no} 回填）
     */
    private boolean replaced(OrdSubOrder sub) {
        return subOrders.selectCount(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                .eq("store_no", sub.getStoreNo()).eq("replaces_store_order_no", sub.getStoreOrderNo())
                .ne("status", OrdSubOrder.CANCELLED)) > 0;
    }

    private void markException(OrdTerminalPayment row, Payment p, String reason, String eventId, CardFacts card) {
        unscoped(() -> writes.execute(tx -> {
            // 先锁子单（锁序与发起一致）：发起时在这把锁内查有没有异常收款，唯一键不管异常
            subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                    .eq("store_order_no", row.getStoreOrderNo()).last("LIMIT 1 FOR UPDATE"));
            OrdTerminalPayment locked = attempts.selectOne(new QueryWrapper<OrdTerminalPayment>()
                    .eq("tenant_no", TENANT).eq("attempt_no", row.getAttemptNo()).last("LIMIT 1 FOR UPDATE"));
            if (!SUCCEEDED.equals(locked.getStatus()) && !RETURNED.equals(locked.getStatus())) {
                card.write(attempts, locked.getId());
                update(locked, EXCEPTION, reason, p, eventId);
            }
            return null;
        }));
    }

    /**
     * 卡资料、授权码、付款时间（P3 刷卡任务书 S-6）。<b>不信任推送</b>：回查（near-pay 查单）给了的字段用回查的，
     * 回查没有的才取推送值，此时来源记 EVENT，事后按 {@code card_source='EVENT'} 补核。只存卡组织、末四位、进卡方式，
     * 末四位不是 4 位数字就不存（防把卡号写进来）。
     */
    record CardFacts(String brand, String masked, String entryMode, String authCode, String source,
                     LocalDateTime paidAt, String paymentMethod) {

        static CardFacts of(Payment p, PaidFacts pushed, LocalDateTime fallbackPaidAt, java.time.ZoneId zone) {
            boolean queried = p.card() != null || p.authCode() != null;
            String brand = p.card() != null ? p.card().brand() : pushed == null ? null : pushed.cardBrand();
            String last4 = p.card() != null ? p.card().last4() : pushed == null ? null : pushed.cardLast4();
            String entry = p.card() != null ? p.card().entryMode() : pushed == null ? null : pushed.entryMode();
            String auth = p.authCode() != null ? p.authCode() : pushed == null ? null : pushed.authCode();
            boolean fromEvent = pushed != null && (p.card() == null && (pushed.cardBrand() != null
                    || pushed.cardLast4() != null) || p.authCode() == null && pushed.authCode() != null);
            String source = fromEvent ? "EVENT" : queried ? "QUERY" : null;
            Long millis = p.paidAt() != null ? p.paidAt() : pushed == null ? null : pushed.paidAt();
            LocalDateTime paidAt = millis == null ? fallbackPaidAt
                    : LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone);
            String method = clip(p.paymentMethod() != null ? p.paymentMethod()
                    : pushed == null ? null : pushed.paymentMethod(), 16);
            // 只收 PaymentMethods 里的值（扫码篇 AS-4）；别的不落库（记日志），视图按空处理
            if (method != null && !ai.neargo.shop.spi.pay.PaymentMethods.known(method)) {
                log.warn("[terminal-payment] 不认识的付款方式 payOrder={} method={}", p.payOrderNo(), method);
                method = null;
            }
            return new CardFacts(clip(brand, 16), last4 != null && last4.matches("[0-9]{4}") ? "**** " + last4 : null,
                    clip(entry, 16), clip(auth, 16), source, paidAt, method);
        }

        void write(TerminalPaymentMapper attempts, Long id) {
            var w = new UpdateWrapper<OrdTerminalPayment>().eq("id", id).set("paid_at", paidAt);
            if (paymentMethod != null) w.set("payment_method", paymentMethod);
            if (source != null) {
                w.set("card_brand", brand).set("card_masked", masked).set("entry_mode", entryMode)
                        .set("auth_code", authCode).set("card_source", source);
            }
            attempts.update(null, w);
        }

        private static String clip(String v, int max) {
            return v == null || v.isBlank() ? null : v.length() > max ? null : v.trim().toUpperCase(java.util.Locale.ROOT);
        }
    }

    private void update(OrdTerminalPayment locked, String status, String failCode, Payment p, String eventId) {
        // 行已在锁内，当前状态就是 locked 的。同状态重送（异常原因更新）只改回执资料，不算一次状态变化
        var w = status.equals(locked.getStatus())
                ? new UpdateWrapper<OrdTerminalPayment>().eq("id", locked.getId()).set("settled_at", now())
                        .set("updated_at", now()).setSql("version=version+1")
                : CollectionAttemptStatus.settle(TENANT, locked.getAttemptNo(), Set.of(locked.getStatus()), status,
                        now());
        attempts.update(null, w.set("fail_code", failCode).set("pay_order_no", p.payOrderNo())
                .set("paid_minor", p.paidMinor()).set("pay_channel", p.payChannel())
                .set("channel_trade_no", p.channelTradeNo()).set("last_event_id", eventId));
    }

    // ------------------------------------------------------------------ 关单 / 退款推送（契约 §3.2）

    @Override
    public Outcome closed(String attemptNo, String eventId) {
        return apply(attemptNo, eventId, null);
    }

    /**
     * 不信推送：回查原单须已是 PARTIALLY_REFUNDED / REFUNDED，且回查给了已退累计时不小于推送的累计，否则 PENDING（让推送重试）。
     * 子单行锁下按退款单号去重；累计超过实收（金额不符）不记，回 EXCEPTION 留给人工。
     */
    @Override
    public Outcome refunded(String attemptNo, String eventId, RefundFacts f) {
        OrdTerminalPayment row = unscoped(() -> byAttempt(attemptNo));
        if (row == null) return Outcome.IGNORED;
        if (EXCEPTION.equals(row.getStatus()) || RETURNED.equals(row.getStatus())) return returned(row, eventId, f);
        // 已按退款单号入过账的先认（推送与退款回查谁后到都走这里）：后到者算出的累计会超过实收，不能先当金额不符
        if (SUCCEEDED.equals(row.getStatus()) && f.refundNo() != null && !f.refundNo().isBlank()
                && unscoped(() -> offlinePayments.countRefund(row.getEntityNo(), f.refundNo())) > 0) {
            return Outcome.DUPLICATE;
        }
        String mismatch = !SUCCEEDED.equals(row.getStatus()) ? "ATTEMPT_" + row.getStatus()
                : f.payOrderNo() != null && !f.payOrderNo().equals(row.getPayOrderNo()) ? "PAY_ORDER_MISMATCH"
                : !row.getCurrency().equals(f.currency()) ? "CURRENCY_MISMATCH"
                : f.refundMinor() <= 0 || f.refundedMinorTotal() < f.refundMinor() ? "AMOUNT_INVALID"
                // 推送累计超过实收，回查永远跟不上：直接不记，免得推送无限重试
                : row.getPaidMinor() == null || f.refundedMinorTotal() > row.getPaidMinor() ? "AMOUNT_OVER_PAID"
                : f.refundNo() == null || f.refundNo().isBlank() || f.refundNo().length() > 64 ? "REFUND_NO_INVALID"
                : null;
        if (mismatch != null) {
            log.warn("[terminal-payment] 退款推送不入账 attempt={} refund={} reason={}", attemptNo, f.refundNo(), mismatch);
            return Outcome.EXCEPTION;
        }
        Payment p = port().query(row.getEntityNo(), row.getStoreNo(), row.getPayOrderNo(), attemptNo).orElse(null);
        if (p == null || !Set.of("PARTIALLY_REFUNDED", "REFUNDED").contains(p.orderStatus())
                || p.refundedMinor() != null && p.refundedMinor() < f.refundedMinorTotal()) {
            log.warn("[terminal-payment] 退款推送回查未跟上 attempt={} refund={} query={}", attemptNo, f.refundNo(),
                    p == null ? null : p.orderStatus() + "/" + p.refundedMinor());
            return Outcome.PENDING;
        }
        return unscoped(() -> writes.execute(tx -> {
            // 锁序与发起、入账一致：先子单、后尝试
            subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                    .eq("store_order_no", row.getStoreOrderNo()).last("LIMIT 1 FOR UPDATE"));
            OrdTerminalPayment locked = attempts.selectOne(new QueryWrapper<OrdTerminalPayment>()
                    .eq("tenant_no", TENANT).eq("attempt_no", attemptNo).last("LIMIT 1 FOR UPDATE"));
            if (offlinePayments.countRefund(locked.getEntityNo(), f.refundNo()) > 0) return Outcome.DUPLICATE;
            long paid = locked.getPaidMinor() == null ? 0 : locked.getPaidMinor();
            long next = (locked.getRefundedMinor() == null ? 0 : locked.getRefundedMinor()) + f.refundMinor();
            // 回查带了已退累计时以它为准：本地流水累计超过支付服务的累计 = 两边对不上，不记、待人工
            if (p.refundedMinor() != null && next > p.refundedMinor()) {
                log.warn("[terminal-payment] 退款累计超过回查值 attempt={} refund={} 本地+本次={} 回查={}", attemptNo,
                        f.refundNo(), next, p.refundedMinor());
                return Outcome.EXCEPTION;
            }
            if (next > paid || f.refundedMinorTotal() > paid) {
                log.warn("[terminal-payment] 退款金额对不上 attempt={} refund={} 已退+本次={} 推送累计={} 实收={}", attemptNo,
                        f.refundNo(), next, f.refundedMinorTotal(), paid);
                return Outcome.EXCEPTION;
            }
            if (next != f.refundedMinorTotal()) {
                // 多笔部分退款乱序到达时会出现，按本地流水累计；留痕便于对账
                log.info("[terminal-payment] 退款累计与推送不同 attempt={} refund={} 本地={} 推送={}", attemptNo,
                        f.refundNo(), next, f.refundedMinorTotal());
            }
            attempts.update(null, new UpdateWrapper<OrdTerminalPayment>().eq("id", locked.getId())
                    .set("refunded_minor", next).set("last_event_id", eventId).set("updated_at", now())
                    .setSql("version=version+1"));
            settlements.recordTerminalRefund(new StoreOrderSettlementService.TerminalRefund(locked.getStoreOrderNo(),
                    locked.getPayOrderNo(), locked.getPayChannel(), f.refundNo(), f.refundMinor(), next, next == paid,
                    f.kind(), OrderPaymentTimes.utc(f.refundedAt(), clock), f.operator()));
            return Outcome.APPLIED;
        }));
    }

    /**
     * 异常收款的退款 = 整笔退回（P3 review B5）。不信推送：回查原单须已 REFUNDED 且已退累计不小于实收，否则 PENDING。
     * 部分退款对不上任何一种处置（钱没进订单，无从折让），回 EXCEPTION 留给人工。子单、尝试两把锁下置 RETURNED；
     * 那笔已挂进订单的（{@code ord_payment} 有原收款行）记一行负数流水抵掉，否则不碰流水。
     */
    private Outcome returned(OrdTerminalPayment row, String eventId, RefundFacts f) {
        if (RETURNED.equals(row.getStatus())) return Outcome.DUPLICATE;
        long paid = row.getPaidMinor() == null ? 0 : row.getPaidMinor();
        String mismatch = paid <= 0 || row.getPayOrderNo() == null ? "NOT_PAID"
                : f.payOrderNo() != null && !f.payOrderNo().equals(row.getPayOrderNo()) ? "PAY_ORDER_MISMATCH"
                : !row.getCurrency().equals(f.currency()) ? "CURRENCY_MISMATCH"
                : f.refundNo() == null || f.refundNo().isBlank() || f.refundNo().length() > 64 ? "REFUND_NO_INVALID"
                : f.refundMinor() != paid || f.refundedMinorTotal() != paid ? "RETURN_NOT_FULL"
                : null;
        if (mismatch != null) {
            log.warn("[terminal-payment] 异常收款的退款不处置 attempt={} refund={} reason={}", row.getAttemptNo(),
                    f.refundNo(), mismatch);
            return Outcome.EXCEPTION;
        }
        Payment p = port().query(row.getEntityNo(), row.getStoreNo(), row.getPayOrderNo(), row.getAttemptNo()).orElse(null);
        if (p == null || !"REFUNDED".equals(p.orderStatus()) || p.refundedMinor() != null && p.refundedMinor() < paid) {
            log.warn("[terminal-payment] 异常收款退回回查未跟上 attempt={} refund={} query={}", row.getAttemptNo(),
                    f.refundNo(), p == null ? null : p.orderStatus() + "/" + p.refundedMinor());
            return Outcome.PENDING;
        }
        return unscoped(() -> writes.execute(tx -> {
            subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                    .eq("store_order_no", row.getStoreOrderNo()).last("LIMIT 1 FOR UPDATE"));
            OrdTerminalPayment locked = attempts.selectOne(new QueryWrapper<OrdTerminalPayment>()
                    .eq("tenant_no", TENANT).eq("attempt_no", row.getAttemptNo()).last("LIMIT 1 FOR UPDATE"));
            if (RETURNED.equals(locked.getStatus())) return Outcome.DUPLICATE;
            if (!EXCEPTION.equals(locked.getStatus())) return Outcome.EXCEPTION;
            if (offlinePayments.countCollection(locked.getPayOrderNo()) > 0
                    && offlinePayments.countRefund(locked.getEntityNo(), f.refundNo()) == 0) {
                settlements.recordTerminalReturn(new StoreOrderSettlementService.TerminalRefund(locked.getStoreOrderNo(),
                        locked.getPayOrderNo(), locked.getPayChannel(), f.refundNo(), paid, paid, true, f.kind(),
                        OrderPaymentTimes.utc(f.refundedAt(), clock), f.operator()));
            }
            // fail_code 保留原异常原因，运营端已退回列表据此对账
            attempts.update(null, CollectionAttemptStatus.move(TENANT, locked.getAttemptNo(), Set.of(EXCEPTION),
                    RETURNED, now()).set("refunded_minor", paid).set("last_event_id", eventId));
            log.info("[terminal-payment] 异常收款已整笔退回 attempt={} refund={} reason={}", locked.getAttemptNo(),
                    f.refundNo(), locked.getFailCode());
            return Outcome.APPLIED;
        }));
    }

    // ------------------------------------------------------------------ 补偿

    /**
     * 扫描走既有索引 {@code idx_otp_reconcile(status, created_at)}，不为补偿另加索引（交易库 DDL 要另走审查）：
     * 未决尝试最多活到 near-pay 过期（默认 10 分钟）后被收尾，集合很小；{@code updated_at} 只作行内过滤
     * （刚迁移过的行等一轮宽限期），按它排序让最久没变的先查。
     */
    @Override
    public RecoveryBatch.Tally reconcile(int limit) {
        LocalDateTime cutoff = now().minus(RECONCILE_GRACE);
        List<OrdTerminalPayment> due = unscoped(() -> attempts.selectList(new QueryWrapper<OrdTerminalPayment>()
                .in("status", UNRESOLVED).in("entry", CollectionEntry.TERMINAL).lt("created_at", cutoff)
                .lt("updated_at", cutoff).orderByAsc("updated_at", "id").last("LIMIT " + Math.max(1, limit))));
        // ADR-071 第 4 条：同一个对账任务也收尾收款码 / 付款链接
        var none = new RecoveryBatch.Tally(0, 0, 0);
        var collected = collections == null ? none : collections.reconcile(limit);
        var rechecked = collections == null ? none : collections.recheckEnded(limit);
        var terminal = RecoveryBatch.run(due,
                row -> RecoveryBatch.Outcome.of(apply(row.getAttemptNo(), null, null, true) != Outcome.PENDING),
                (row, e) -> log.warn("[terminal-payment] 补偿回查失败 attempt={} cause={}", row.getAttemptNo(),
                        e.toString()));
        return new RecoveryBatch.Tally(collected.done() + rechecked.done() + terminal.done(),
                collected.pending() + rechecked.pending() + terminal.pending(),
                collected.failed() + rechecked.failed() + terminal.failed());
    }

    @Override
    public boolean hasActive(String subOrderNo) {
        return unscoped(() -> attempts.selectCount(new QueryWrapper<OrdTerminalPayment>().eq("tenant_no", TENANT)
                .eq("store_order_no", subOrderNo).in("status", ACTIVE))) > 0;
    }

    // ------------------------------------------------------------------ helpers

    private StoreTerminalPaymentPort port() {
        StoreTerminalPaymentPort port = pay.getIfAvailable();
        if (port == null) throw BizException.of(ErrorCode.PAY_CHANNEL_UNAVAILABLE);
        return port;
    }

    /** 条件迁移：当前状态在 {@code from} 里才改；返回是否改到 */
    private boolean transition(OrdTerminalPayment row, Set<String> from, String to, String failCode, String payOrderNo) {
        var w = CollectionAttemptStatus.move(TENANT, row.getAttemptNo(), from, to, now());
        if (failCode != null) w.set("fail_code", failCode);
        if (payOrderNo != null) w.set("pay_order_no", payOrderNo);
        return unscoped(() -> attempts.update(null, w)) == 1;
    }

    private OrdSubOrder requireOrder(Scope scope, String storeOrderNo) {
        OrdSubOrder sub = subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                .eq("entity_no", scope.entityNo()).eq("store_no", scope.storeNo())
                .apply(StoreOrderGate.ATTACHABLE).eq("store_order_no", storeOrderNo));
        if (sub == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return sub;
    }

    private OrdSubOrder lockSub(OrdSubOrder sub) {
        OrdSubOrder locked = subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("id", sub.getId()).last("FOR UPDATE"));
        if (locked == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return locked;
    }

    private OrdTerminalPayment requireAttempt(Scope scope, String storeOrderNo, String attemptNo) {
        OrdSubOrder order = unscoped(() -> requireOrder(scope, storeOrderNo));
        OrdTerminalPayment row = unscoped(() -> byAttempt(attemptNo));
        if (row == null || !row.getStoreOrderNo().equals(order.getStoreOrderNo())) throw BizException.of(ErrorCode.NOT_FOUND);
        return row;
    }

    private OrdTerminalPayment byAttempt(String attemptNo) {
        return attempts.selectOne(new QueryWrapper<OrdTerminalPayment>().eq("tenant_no", TENANT)
                .eq("attempt_no", attemptNo));
    }

    private OrdTerminalPayment byIdem(String storeNo, String idemKey) {
        return unscoped(() -> attempts.selectOne(new QueryWrapper<OrdTerminalPayment>().eq("tenant_no", TENANT)
                .eq("store_no", storeNo).eq("idem_key", idemKey)));
    }

    private OrdTerminalPayment reload(String attemptNo) {
        return unscoped(() -> byAttempt(attemptNo));
    }

    /** 与 AuditMetaObjectHandler 填 created_at / updated_at 同一口径（JVM 时区；生产 -Duser.timezone=UTC） */
    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    /** 请求摘要末段（06 号契约 §7.2，原 product_code）：刷卡为空串，钱包扫码 {@code WALLET_QR}；已落库尝试的同 key 重放照旧 */
    static String productCode(String method) {
        return StoreTerminalPaymentPort.WALLET_QR.equals(CollectionEntry.terminalMethod(CollectionEntry.ofTerminalMethod(method)))
                ? StoreTerminalPaymentPort.WALLET_QR : "";
    }

    /** 终端建单的 method；收款码 / 付款链接没有（ADR-071） */
    private static String method(OrdTerminalPayment r) {
        return CollectionEntry.terminalMethod(r.getEntry());
    }

    /**
     * 实际付款方式。已存的照用；历史行（已付、刷卡方式、没存）只可能是 P3 刷卡，回 {@code CARD}；其余空就是空
     */
    private static String paymentMethod(OrdTerminalPayment r) {
        if (r.getPaymentMethod() != null) return r.getPaymentMethod();
        boolean paid = SUCCEEDED.equals(r.getStatus()) || EXCEPTION.equals(r.getStatus()) && r.getPaidMinor() != null;
        return paid && CollectionEntry.TERMINAL_READER.equals(r.getEntry()) ? StoreTerminalPaymentPort.CARD : null;
    }

    private AttemptView view(OrdTerminalPayment r, boolean replayed) {
        String paymentMethod = paymentMethod(r);
        // 06 号契约 §7.2：card 只在 P3 刷卡时给；钱包没有卡号，CARD_WEB 一期 near-pay 不给末四位
        CardView card = paymentMethod != null && !StoreTerminalPaymentPort.CARD.equals(paymentMethod)
                || r.getCardBrand() == null && r.getCardMasked() == null ? null
                : new CardView(r.getCardBrand(), r.getCardMasked() == null ? null
                        : r.getCardMasked().substring(Math.max(0, r.getCardMasked().length() - 4)), r.getEntryMode());
        return new AttemptView(r.getAttemptNo(), r.getStoreOrderNo(), r.getPayOrderNo(), r.getTerminalNo(),
                r.getAmountMinor(), r.getCurrency(), r.getStatus(), instant(r.getExpireAt()), r.getFailCode(), replayed,
                card, r.getAuthCode(), instant(r.getPaidAt()), r.getRefundedMinor() == null ? 0 : r.getRefundedMinor(),
                method(r), paymentMethod, r.getOperatorNo(), r.getEntry(), r.getPresentAs());
    }

    private Instant instant(LocalDateTime at) {
        return at == null ? null : at.atZone(clock.getZone()).toInstant();
    }

    private static <T> T unscoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }
}

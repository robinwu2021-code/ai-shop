package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.PageBounds;
import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.job.RecoveryBatch;
import ai.neargo.shop.numbering.BizNumber;
import ai.neargo.shop.numbering.SequenceNumbers;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.merchant.ManagerGrantPort;
import ai.neargo.shop.spi.settle.StoreTerminalRefundPort;
import ai.neargo.shop.spi.settle.StoreTerminalRefundPort.Prepared;
import ai.neargo.shop.spi.settle.StoreTerminalRefundPort.Status;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort.Outcome;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort.RefundFacts;
import ai.neargo.shop.store.entity.OrdTerminalPayment;
import ai.neargo.shop.store.entity.OrdTerminalRefund;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalRefundMapper;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService;
import ai.neargo.shop.trade.service.StoreTerminalRefundService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@link StoreTerminalRefundService} 的实现（TDD-POS统一登录与角色权限 S-7）。
 *
 * <p><b>先落库再预建</b>：PREPARING 行先提交，再按尝试号（outRefundNo）向 near-pay 预建；near-pay 按它幂等，
 * 调用失败置 UNKNOWN，刷新或补偿任务用同一尝试号重发，不会预建出两张。只有明确拒绝才置 FAILED。
 *
 * <p><b>可退额</b>：在原收款尝试行锁下按「实收 − 已退 − 未了结的退款申请」核一次，挡住同一笔的并发重复申请；
 * near-pay 预建时还会按它自己的账核一次（超额回 PAY_REFUND_EXCEEDS）。
 *
 * <p><b>权限</b>：申请人有 {@code mch:pay:refund} 直接放行；否则必须带店长授权单，在落库前核销（只能用一次），
 * 店长员工号记为审批人一并发给 near-pay。核销放在原收款行锁下、可退额复核通过之后；同 Idempotency-Key 重放
 * （含并发首发的后到者）不再核销。
 *
 * <p><b>回查到成功也入账</b>（P3 review A4）：刷新或补偿查到 near-pay 退款单已 SUCCEEDED 时，按原收款尝试走一次
 * {@link StoreTerminalPaymentService#refunded} —— 与 {@code REFUND_SUCCEEDED} 推送同一事务体，子单行锁下按退款单号去重，
 * 推送和回查谁先到都只入账一次。入了账（或已入过）才把本行改成 SUCCEEDED；回查原单还没跟上（PENDING）或金额对不上
 * （EXCEPTION）时本行不动、记 {@code fail_code}，仍占着可退额，补偿不把它当过期收尾，下一轮再试。
 *
 * <p><b>判失败后的成功</b>：near-pay 判过失败的退款，渠道后来确认已退时 near-pay 会改判并推成功；本行按推送改回 SUCCEEDED，
 * 见 {@link #succeeded}。
 */
@Service
public class StoreTerminalRefundServiceImpl implements StoreTerminalRefundService {

    /** 订单改造 K3：按门店订单找单（单店新单没有合并支付单） */
    private ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper subOrders;

    @org.springframework.beans.factory.annotation.Autowired
    public void setSubOrders(ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper subOrders) {
        this.subOrders = subOrders;
    }

    private static final Logger log = LoggerFactory.getLogger(StoreTerminalRefundServiceImpl.class);
    private static final String TENANT = "MAIN";

    static final String PREPARING = "PREPARING", UNKNOWN = "UNKNOWN", PREPARED = "PREPARED",
            PROCESSING = "PROCESSING", SUCCEEDED = "SUCCEEDED", FAILED = "FAILED", EXPIRED = "EXPIRED";
    /** 预建结果还不明，要重发预建 */
    static final Set<String> UNSENT = Set.of(PREPARING, UNKNOWN);
    /** 已预建、等终端执行 */
    static final Set<String> OUTSTANDING = Set.of(PREPARED, PROCESSING);
    /** 还占着可退额的 */
    static final Set<String> OPEN = Set.of(PREPARING, UNKNOWN, PREPARED, PROCESSING);
    private static final Set<String> KINDS = Set.of("AUTO", "VOID", "REFUND");
    /** {@code kind_requested} 的退回异常收款标记（P3 review B5）；向 near-pay 按 AUTO 预建 */
    static final String RETURN = "RETURN";
    /** near-pay 退款单状态 → 本表状态 */
    private static final Map<String, String> REMOTE = Map.of("PREPARED", PREPARED, "PROCESSING", PROCESSING,
            "SUCCEEDED", SUCCEEDED, "FAILED", FAILED, "REJECTED", FAILED, "EXPIRED", EXPIRED);
    private static final Duration RECONCILE_GRACE = Duration.ofSeconds(60);
    /** 预建结果一直不明的上限：同 near-pay 执行时限，过了按 outRefundNo 回查一次定论，不再重发 */
    private static final Duration UNSENT_LIMIT = Duration.ofMinutes(30);

    private final TerminalRefundMapper refunds;
    private final TerminalPaymentMapper payments;
    private final OrderMapper orders;
    private final ObjectProvider<StoreTerminalRefundPort> pay;
    private final ObjectProvider<ManagerGrantPort> grants;
    private final ObjectProvider<StoreTerminalPaymentService> bookings;
    private final CashSteps cashSteps;
    private final TransactionTemplate writes;
    private final Clock clock;

    @Autowired
    public StoreTerminalRefundServiceImpl(TerminalRefundMapper refunds, TerminalPaymentMapper payments,
            OrderMapper orders, ObjectProvider<StoreTerminalRefundPort> pay, ObjectProvider<ManagerGrantPort> grants,
            ObjectProvider<StoreTerminalPaymentService> bookings, CashSteps cashSteps,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager) {
        this(refunds, payments, orders, pay, grants, bookings, cashSteps, manager, Clock.systemDefaultZone());
    }

    StoreTerminalRefundServiceImpl(TerminalRefundMapper refunds, TerminalPaymentMapper payments, OrderMapper orders,
            ObjectProvider<StoreTerminalRefundPort> pay, ObjectProvider<ManagerGrantPort> grants,
            ObjectProvider<StoreTerminalPaymentService> bookings, CashSteps cashSteps, PlatformTransactionManager manager,
            Clock clock) {
        this.refunds = refunds;
        this.payments = payments;
        this.orders = orders;
        this.pay = pay;
        this.grants = grants;
        this.bookings = bookings;
        this.cashSteps = cashSteps;
        this.writes = new TransactionTemplate(manager);
        this.writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock;
    }

    // ------------------------------------------------------------------ 申请

    @Override
    public RefundView create(Scope scope, String storeOrderNo, CreateCmd cmd) {
        StoreTerminalRefundPort port = port();
        String sha = Digests.sha256Hex(cmd.payOrderNo() + "|" + cmd.amountMinor() + "|" + cmd.kind() + "|"
                + (cmd.reason() == null ? "" : cmd.reason()) + "|" + (cmd.grantNo() == null ? "" : cmd.grantNo()));
        OrdTerminalRefund same = byIdem(scope.storeNo(), cmd.idemKey());
        if (same != null) return replay(port, same, sha, storeOrderNo);

        if (!KINDS.contains(cmd.kind()) || cmd.amountMinor() <= 0) throw BizException.of(ErrorCode.BAD_REQUEST);
        // 申请人必须是员工号：找不到在职帐号时控制器留空，不拿会话主体号顶替
        if (scope.operatorNo() == null || scope.operatorNo().isBlank()) {
            throw BizException.of(ErrorCode.PAY_REFUND_OPERATOR_REQUIRED);
        }
        OrdSubOrder order = unscoped(() -> requireOrder(scope, storeOrderNo));
        OrdTerminalPayment paid = unscoped(() -> requirePaid(order, cmd.payOrderNo(), false));
        // near-pay 对 TWD 只收整数元（同终端收款 G4）
        if (!cashSteps.onStep(cmd.amountMinor(), paid.getCurrency())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        checkRefundable(paid, cmd.amountMinor());
        return open(port, scope, order, paid, lock -> requirePaid(order, cmd.payOrderNo(), lock), cmd.kind(),
                cmd.amountMinor(), cmd.reason(), cmd.grantNo(), cmd.idemKey(), sha);
    }

    @Override
    public RefundView returnException(Scope scope, String storeOrderNo, String paymentAttemptNo, ReturnCmd cmd) {
        StoreTerminalRefundPort port = port();
        String sha = Digests.sha256Hex(RETURN + "|" + paymentAttemptNo + "|" + (cmd.reason() == null ? "" : cmd.reason()) + "|"
                + (cmd.grantNo() == null ? "" : cmd.grantNo()));
        OrdTerminalRefund same = byIdem(scope.storeNo(), cmd.idemKey());
        if (same != null) return replay(port, same, sha, storeOrderNo);

        if (scope.operatorNo() == null || scope.operatorNo().isBlank()) {
            throw BizException.of(ErrorCode.PAY_REFUND_OPERATOR_REQUIRED);
        }
        OrdSubOrder order = unscoped(() -> requireOrder(scope, storeOrderNo));
        OrdTerminalPayment held = unscoped(() -> requireException(order, paymentAttemptNo, false));
        // 整笔：实收全额（near-pay 对 TWD 只收整数元，实收本来就是整数元）
        checkRefundable(held, held.getPaidMinor());
        return open(port, scope, order, held, lock -> requireException(order, paymentAttemptNo, lock), RETURN,
                held.getPaidMinor(), cmd.reason(), cmd.grantNo(), cmd.idemKey(), sha);
    }

    /** 22 号 D1：TRA 由统一号码工具发号（前缀 + yyMMdd + 6 位）；没有这个 bean 的装配（单测）退回 BizKey 随机号 */
    private SequenceNumbers sequences;

    @Autowired(required = false)
    public void setSequenceNumbers(SequenceNumbers sequences) {
        this.sequences = sequences;
    }

    /**
     * 申请与退回共用：权限 / 授权单前置检查，原收款行锁下排队、复核可退额、核销授权单、落库，再预建。
     * {@code source} 按是否加锁取原收款行（普通退款认 SUCCEEDED，退回认 EXCEPTION）。
     */
    private RefundView open(StoreTerminalRefundPort port, Scope scope, OrdSubOrder order, OrdTerminalPayment paid,
            Function<Boolean, OrdTerminalPayment> source, String kindRequested, long amount,
            String reason, String grantNo, String idemKey, String sha) {
        String attemptNo = sequences == null ? BizKey.next(BizKey.TERMINAL_REFUND_ATTEMPT)
                : sequences.next(BizNumber.TERMINAL_REFUND,
                        no -> unscoped(() -> refunds.selectCount(new QueryWrapper<OrdTerminalRefund>()
                                .eq("tenant_no", TENANT).eq("refund_attempt_no", no))) > 0);
        ManagerGrantPort grantPort = null;
        if (!scope.canRefund()) {
            grantPort = grants.getIfAvailable();
            if (grantNo == null || grantNo.isBlank() || grantPort == null) {
                throw BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN, BizPerms.labelOf(BizPerms.PAY_REFUND));
            }
        }

        var row = new OrdTerminalRefund();
        row.setTenantNo(TENANT);
        row.setRefundAttemptNo(attemptNo);
        row.setEntityNo(order.getEntityNo());
        row.setStoreNo(order.getStoreNo());
        row.setStoreOrderNo(paid.getStoreOrderNo());
        row.setPaymentAttemptNo(paid.getAttemptNo());
        row.setPayOrderNo(paid.getPayOrderNo());
        row.setKindRequested(kindRequested);
        row.setAmountMinor(amount);
        row.setCurrency(paid.getCurrency());
        row.setReason(reason);
        row.setStatus(PREPARING);
        row.setOperatorNo(scope.operatorNo());
        row.setIdemKey(idemKey);
        row.setRequestSha256(sha);
        // 与补偿任务比的 now() 同一时钟（库默认值按库时区，测试库与 JVM 时区可能不同）
        row.setCreatedAt(now());
        row.setUpdatedAt(now());
        ManagerGrantPort consumer = grantPort;
        OrdTerminalRefund first;
        try {
            first = unscoped(() -> writes.execute(tx -> {
                // 原收款行锁下排队：同 key 并发首发的后到者在这里看到先到的那行，回重放（不再核销授权单）
                OrdTerminalPayment locked = source.apply(true);
                OrdTerminalRefund raced = byIdem(scope.storeNo(), idemKey);
                if (raced != null) return raced;
                // 锁下再核一次可退额，通过后才核销店长授权单：并发超额时授权单不白白用掉（P3 review）
                checkRefundable(locked, amount);
                if (consumer != null) {
                    var approval = consumer.consume(scope.entityNo(), scope.storeNo(), grantNo,
                            BizPerms.PAY_REFUND, scope.operatorNo(), attemptNo);
                    row.setApproverNo(approval.approverNo());
                    row.setGrantNo(approval.grantNo());
                }
                refunds.insert(row);
                return null;
            }));
        } catch (DuplicateKeyException race) {
            // 兜底：唯一键仍撞上时按先到的那笔回
            first = byIdem(scope.storeNo(), idemKey);
            if (first == null) throw race;
        }
        if (first != null) return replay(port, first, sha, order.getStoreOrderNo());
        return view(prepareRemote(port, row), false);
    }

    private RefundView replay(StoreTerminalRefundPort port, OrdTerminalRefund same, String sha, String storeOrderNo) {
        if (!sha.equals(same.getRequestSha256()) || !same.getStoreOrderNo().equals(storeOrderNo)) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        OrdTerminalRefund row = UNSENT.contains(same.getStatus()) ? prepareRemote(port, same) : same;
        return view(row, true);
    }

    /** 按尝试号向 near-pay 预建；明确拒绝置 FAILED 并报错，调用失败置 UNKNOWN 留给重发 */
    private OrdTerminalRefund prepareRemote(StoreTerminalRefundPort port, OrdTerminalRefund row) {
        Prepared p;
        try {
            p = port.prepare(new StoreTerminalRefundPort.Prepare(row.getEntityNo(), row.getStoreNo(),
                    row.getPayOrderNo(), row.getAmountMinor(),
                    RETURN.equals(row.getKindRequested()) ? "AUTO" : row.getKindRequested(), row.getReason(),
                    row.getOperatorNo(), row.getApproverNo(), row.getRefundAttemptNo()));
        } catch (BizException rejected) {
            update(row.getRefundAttemptNo(), UNSENT, FAILED, w -> w.set("fail_code", rejected.errorCode().name()));
            throw rejected;
        } catch (RuntimeException unknown) {
            log.warn("[terminal-refund] 预建结果不明 attempt={} cause={}", row.getRefundAttemptNo(), unknown.toString());
            update(row.getRefundAttemptNo(), Set.of(PREPARING), UNKNOWN, w -> w.set("fail_code", "PREPARE_UNKNOWN"));
            return reload(row.getRefundAttemptNo());
        }
        update(row.getRefundAttemptNo(), UNSENT, PREPARED, w -> w.set("refund_no", p.refundNo()).set("kind", p.kind())
                .set("need_card", p.needCard() ? 1 : 0).set("expire_at", local(p.expireAt())).set("fail_code", null));
        return reload(row.getRefundAttemptNo());
    }

    /** 实收 − 已退 − 未了结的退款申请（含本笔之外的 PREPARING / UNKNOWN / PREPARED / PROCESSING） */
    private void checkRefundable(OrdTerminalPayment paid, long amount) {
        long refunded = paid.getRefundedMinor() == null ? 0 : paid.getRefundedMinor();
        long open = unscoped(() -> refunds.selectList(new QueryWrapper<OrdTerminalRefund>().eq("tenant_no", TENANT)
                .eq("store_order_no", paid.getStoreOrderNo()).eq("payment_attempt_no", paid.getAttemptNo())
                .in("status", OPEN))).stream()
                .mapToLong(OrdTerminalRefund::getAmountMinor).sum();
        long refundable = paid.getPaidMinor() - refunded - open;
        if (amount > refundable) throw BizException.of(ErrorCode.PAY_REFUND_EXCEEDS, major(refundable, paid.getCurrency()));
    }

    // ------------------------------------------------------------------ 读与回查

    @Override
    public RefundView get(Scope scope, String storeOrderNo, String refundAttemptNo, boolean refresh) {
        OrdSubOrder order = unscoped(() -> requireOrder(scope, storeOrderNo));
        OrdTerminalRefund row = reload(refundAttemptNo);
        if (row == null || !row.getStoreOrderNo().equals(order.getStoreOrderNo())) throw BizException.of(ErrorCode.NOT_FOUND);
        if (refresh) {
            try {
                row = sync(row);
            } catch (RuntimeException unavailable) {
                // 端上主动刷新：被拒或暂时不可达都返回现状（被拒时行已是 FAILED），补偿任务会接着查
                log.warn("[terminal-refund] 刷新失败 attempt={} cause={}", refundAttemptNo, unavailable.toString());
                row = reload(refundAttemptNo);
            }
        }
        return view(row, false);
    }

    /** 预建结果不明的重发；已预建的回查（near-pay 没有查询时原样返回） */
    private OrdTerminalRefund sync(OrdTerminalRefund row) {
        if (UNSENT.contains(row.getStatus())) return prepareRemote(port(), row);
        if (!OUTSTANDING.contains(row.getStatus())) return row;
        Optional<Status> remote = port().query(row.getEntityNo(), row.getRefundNo(), row.getRefundAttemptNo());
        remote.ifPresent(s -> applyRemote(row, s));
        return reload(row.getRefundAttemptNo());
    }

    private void applyRemote(OrdTerminalRefund row, Status s) {
        String to = REMOTE.get(s.status());
        if (to == null) return;
        if (s.refundNo() != null && !s.refundNo().equals(row.getRefundNo())) {
            log.warn("[terminal-refund] 回查的退款单号对不上 attempt={} local={} remote={}", row.getRefundAttemptNo(),
                    row.getRefundNo(), s.refundNo());
            return;
        }
        if (SUCCEEDED.equals(to)) {
            book(row, row.getRefundNo());
            return;
        }
        if (to.equals(row.getStatus()) && java.util.Objects.equals(s.pendingReason(), row.getFailCode())) return;
        update(row.getRefundAttemptNo(), OUTSTANDING, to, w -> w.set("fail_code", reason(to, s)));
    }

    /** 失败记渠道给的原因（没给记 near-pay 状态），处理中记子原因（待人工确认） */
    private static String reason(String to, Status s) {
        if (FAILED.equals(to)) return s.failCode() != null ? s.failCode() : s.status();
        return PROCESSING.equals(to) ? s.pendingReason() : null;
    }

    /** 回查记下的入账未完成：本行不动、不当过期收尾 */
    static final String BOOK_PENDING = "BOOK_PENDING", BOOK_EXCEPTION = "BOOK_EXCEPTION";

    /**
     * near-pay 说退款已成功：按原收款尝试入账（同推送的事务体与去重），入了账或已入过才置 SUCCEEDED。
     * 回查不提供实退金额与时间：按本行申请额、本地已退累计 + 本笔、当前时间；{@code refunded} 还会回查原支付单核一次累计。
     */
    private void book(OrdTerminalRefund row, String refundNo) {
        StoreTerminalPaymentService booking = bookings.getIfAvailable();
        if (booking == null || refundNo == null) return;
        OrdTerminalPayment paid = unscoped(() -> payments.selectOne(new QueryWrapper<OrdTerminalPayment>()
                .eq("tenant_no", TENANT).eq("attempt_no", row.getPaymentAttemptNo())));
        if (paid == null) return;
        long total = (paid.getRefundedMinor() == null ? 0 : paid.getRefundedMinor()) + row.getAmountMinor();
        String kind = row.getKind() != null ? row.getKind() : "VOID".equals(row.getKindRequested()) ? "VOID" : "REFUND";
        Outcome outcome = booking.refunded(paid.getAttemptNo(), "REFUND_QUERY|" + refundNo,
                new RefundFacts(row.getPayOrderNo(), refundNo, row.getAmountMinor(), total, row.getCurrency(), kind,
                        null, row.getOperatorNo()));
        if (outcome == Outcome.APPLIED || outcome == Outcome.DUPLICATE) {
            if (update(row.getRefundAttemptNo(), OPEN, SUCCEEDED, w -> w.set("fail_code", null))) {
                log.info("[terminal-refund] 回查到退款成功并入账 attempt={} refund={} outcome={}",
                        row.getRefundAttemptNo(), refundNo, outcome);
            }
            return;
        }
        String code = outcome == Outcome.PENDING ? BOOK_PENDING : BOOK_EXCEPTION;
        log.warn("[terminal-refund] 回查到退款成功但未入账 attempt={} refund={} outcome={}", row.getRefundAttemptNo(),
                refundNo, outcome);
        unscoped(() -> refunds.update(null, new UpdateWrapper<OrdTerminalRefund>().eq("tenant_no", TENANT)
                .eq("refund_attempt_no", row.getRefundAttemptNo()).in("status", OPEN).set("fail_code", code)
                .set("updated_at", now())));
    }

    /** 判过失败、后来确认已退并已补记的：状态 SUCCEEDED，fail_code 留这个痕 */
    static final String SUCCEEDED_AFTER_FAILURE = "SUCCEEDED_AFTER_FAILURE";
    /** 判过失败、后来确认已退，但同一笔异常收款已由另一笔退回退掉（钱可能退了两次）：留在 FAILED 待人工 */
    static final String LATE_SUCCESS_NEEDS_REVIEW = "LATE_SUCCESS_NEEDS_REVIEW";

    @Override
    public void succeeded(String refundNo) {
        if (refundNo == null || refundNo.isBlank()) return;
        // EXPIRED 也改：过期收尾是在查不到 near-pay 时做的，之后到的成功推送才是事实。FAILED 另走一条边，见下
        int n = unscoped(() -> refunds.update(null, new UpdateWrapper<OrdTerminalRefund>().eq("tenant_no", TENANT)
                .eq("refund_no", refundNo).notIn("status", SUCCEEDED, FAILED).set("status", SUCCEEDED)
                .set("fail_code", null).set("settled_at", now()).set("updated_at", now()).setSql("version=version+1")));
        if (n > 0) {
            log.info("[terminal-refund] 退款成功 refund={}", refundNo);
            return;
        }
        OrdTerminalRefund row = unscoped(() -> refunds.selectOne(new QueryWrapper<OrdTerminalRefund>()
                .eq("tenant_no", TENANT).eq("refund_no", refundNo)));
        if (row != null && FAILED.equals(row.getStatus())) succeededAfterFailure(row);
    }

    /**
     * 判过失败的退款又收到成功。near-pay 会这样做（near-pay a4b5fc52，替代 2026-12-14「判失败后不再推成功」的约定）：
     * 人工或本地判失败后渠道确认已退，near-pay 把退款单改回成功、补扣可退额，再推 {@code REFUND_SUCCEEDED}；
     * 可退额不够时 near-pay 自己留在失败、不推。
     *
     * <p>调到这里时，推送已按退款单号入了账（{@link StoreTerminalPaymentService#refunded} 回 APPLIED / DUPLICATE）：
     * 退款流水、已退额、订单投影、退款计划里的那一笔都已补上，只差本行，FAILED → SUCCEEDED，fail_code 记
     * {@link #SUCCEEDED_AFTER_FAILURE} 留痕。重复推送时本行已是 SUCCEEDED，什么也不做。
     *
     * <p>例外：退回异常收款时，同一笔收款已有另一笔退回成功。入账那边回的 DUPLICATE 是「这笔收款已退回」，不是「这一笔记过」，
     * 改成功会掩盖钱退了两次：本行留在 FAILED、fail_code 记 {@link #LATE_SUCCESS_NEEDS_REVIEW}，错误日志交人工，不自动冲正。
     */
    private void succeededAfterFailure(OrdTerminalRefund row) {
        if (RETURN.equals(row.getKindRequested()) && otherReturnSucceeded(row)) {
            if (LATE_SUCCESS_NEEDS_REVIEW.equals(row.getFailCode())) return;
            update(row.getRefundAttemptNo(), Set.of(FAILED), FAILED, w -> w.set("fail_code", LATE_SUCCESS_NEEDS_REVIEW));
            log.error("[terminal-refund] 需人工核对：退回判失败后渠道确认已退，但这笔收款已由另一笔退回退掉，可能退了两次 "
                    + "attempt={} refund={} payment={} 原失败原因={}", row.getRefundAttemptNo(), row.getRefundNo(),
                    row.getPaymentAttemptNo(), row.getFailCode());
            return;
        }
        if (update(row.getRefundAttemptNo(), Set.of(FAILED), SUCCEEDED,
                w -> w.set("fail_code", SUCCEEDED_AFTER_FAILURE))) {
            log.warn("[terminal-refund] 判失败后渠道确认已退，改为已退 attempt={} refund={} order={} 原失败原因={}",
                    row.getRefundAttemptNo(), row.getRefundNo(), row.getStoreOrderNo(), row.getFailCode());
        }
    }

    private boolean otherReturnSucceeded(OrdTerminalRefund row) {
        return unscoped(() -> refunds.selectCount(new QueryWrapper<OrdTerminalRefund>().eq("tenant_no", TENANT)
                .eq("payment_attempt_no", row.getPaymentAttemptNo()).eq("kind_requested", RETURN)
                .eq("status", SUCCEEDED).ne("refund_attempt_no", row.getRefundAttemptNo()))) > 0;
    }

    /**
     * 补偿：PREPARING / UNKNOWN 过了宽限期重发预建；PREPARED / PROCESSING 过了执行时限回查，near-pay 查不到或仍没执行的
     * 置 EXPIRED，释放本端占着的可退额（near-pay 自己过期后也会释放预占）；near-pay 还在处理的接着等。
     */
    @Override
    public RecoveryBatch.Tally reconcile(int limit) {
        LocalDateTime cutoff = now().minus(RECONCILE_GRACE);
        List<OrdTerminalRefund> due = unscoped(() -> refunds.selectList(new QueryWrapper<OrdTerminalRefund>()
                .in("status", OPEN).lt("created_at", cutoff).lt("updated_at", cutoff)
                .orderByAsc("updated_at", "id").last("LIMIT " + Math.max(1, limit))));
        return RecoveryBatch.run(due, row -> reconcile(row, cutoff),
                (row, e) -> log.warn("[terminal-refund] 补偿失败 attempt={} cause={}", row.getRefundAttemptNo(),
                        e.toString()));
    }

    private RecoveryBatch.Outcome reconcile(OrdTerminalRefund row, LocalDateTime cutoff) {
        if (UNSENT.contains(row.getStatus())) {
            if (row.getCreatedAt() != null && row.getCreatedAt().isBefore(now().minus(UNSENT_LIMIT))) {
                settleUnsent(row);
                return RecoveryBatch.Outcome.DONE;
            }
            return resend(row);
        }
        if (deadline(row) == null || !deadline(row).isBefore(cutoff)) return RecoveryBatch.Outcome.SKIPPED;
        Optional<Status> remote = port().query(row.getEntityNo(), row.getRefundNo(), row.getRefundAttemptNo());
        remote.ifPresent(s -> applyRemote(row, s));
        OrdTerminalRefund after = reload(row.getRefundAttemptNo());
        // near-pay 已经送出去的（处理中、待人工确认）钱可能已退，不能当过期放掉可退额，推后再查
        if (remote.isPresent() && !PREPARED.equals(remote.get().status())) {
            if (OUTSTANDING.contains(after.getStatus())) {
                touch(after);
                return BOOK_EXCEPTION.equals(after.getFailCode()) ? RecoveryBatch.Outcome.FAILED
                        : RecoveryBatch.Outcome.PENDING;
            }
        } else if (OUTSTANDING.contains(after.getStatus()) && !booking(after)
                && update(row.getRefundAttemptNo(), OUTSTANDING, EXPIRED, w -> w.set("fail_code", null))) {
            log.info("[terminal-refund] 过了执行时限未执行 attempt={} refund={}", row.getRefundAttemptNo(),
                    row.getRefundNo());
        }
        return RecoveryBatch.Outcome.DONE;
    }

    /** 重发预建：建成了、或被明确拒绝（行已置 FAILED）都算有结果；还是联系不上算失败 */
    private RecoveryBatch.Outcome resend(OrdTerminalRefund row) {
        StoreTerminalRefundPort port = port();
        try {
            return UNSENT.contains(prepareRemote(port, row).getStatus()) ? RecoveryBatch.Outcome.FAILED
                    : RecoveryBatch.Outcome.DONE;
        } catch (BizException rejected) {
            return RecoveryBatch.Outcome.DONE;
        }
    }

    /**
     * 预建结果不明超过上限：按 outRefundNo 向 near-pay 查一次。查到就照它的状态跟上（补上退款单号，之后的成功推送才找得到）；
     * 查不到当没建成，置 FAILED（{@code PREPARE_ABANDONED}）释放可退额。查询不可用时抛出，下一轮再来。
     */
    private void settleUnsent(OrdTerminalRefund row) {
        Optional<Status> remote = port().query(row.getEntityNo(), null, row.getRefundAttemptNo());
        if (remote.isEmpty()) {
            update(row.getRefundAttemptNo(), UNSENT, FAILED, w -> w.set("fail_code", "PREPARE_ABANDONED"));
            log.warn("[terminal-refund] 预建结果长期不明且 near-pay 查无此单，置失败 attempt={}", row.getRefundAttemptNo());
            return;
        }
        Status s = remote.get();
        String to = REMOTE.getOrDefault(s.status(), FAILED);
        if (SUCCEEDED.equals(to)) {
            // 先补上退款单号、转执行中（之后的推送才找得到），再按成功入账
            update(row.getRefundAttemptNo(), UNSENT, PROCESSING, w -> w.set("refund_no", s.refundNo()).set("fail_code", null)
                    .set("expire_at", deadline(row)));
            OrdTerminalRefund fixed = reload(row.getRefundAttemptNo());
            if (fixed != null && OUTSTANDING.contains(fixed.getStatus())) book(fixed, s.refundNo());
            return;
        }
        update(row.getRefundAttemptNo(), UNSENT, to, w -> {
            w.set("refund_no", s.refundNo());
            // 查询应答没有执行时限（Status 只有单号与状态）：按 created_at + 30 分钟兜底，否则这行永远不会被回查或过期（review B4）
            if (OUTSTANDING.contains(to)) w.set("expire_at", deadline(row));
            w.set("fail_code", reason(to, s));
        });
    }

    // ------------------------------------------------------------------ 运营端只读

    private static final Set<String> CASE_STATUSES = Set.of(CollectionAttemptStatus.EXCEPTION,
            CollectionAttemptStatus.RETURNED);

    @Override
    public List<ExceptionCase> exceptions(String status, int limit) {
        String wanted = status == null || status.isBlank() ? CollectionAttemptStatus.EXCEPTION : status;
        if (!CASE_STATUSES.contains(wanted)) throw BizException.of(ErrorCode.BAD_REQUEST);
        int size = PageBounds.size(limit, 200);
        // 集合很小（只有核对不过的收款），按状态走 idx_otp_reconcile(status, created_at)
        List<OrdTerminalPayment> rows = unscoped(() -> payments.selectList(new QueryWrapper<OrdTerminalPayment>()
                .eq("tenant_no", TENANT).eq("status", wanted).orderByDesc("created_at", "id").last("LIMIT " + size)));
        if (rows.isEmpty()) return List.of();
        Map<String, OrdTerminalRefund> latest = new HashMap<>();
        unscoped(() -> refunds.selectList(new QueryWrapper<OrdTerminalRefund>().eq("tenant_no", TENANT)
                .eq("kind_requested", RETURN).in("payment_attempt_no",
                        rows.stream().map(OrdTerminalPayment::getAttemptNo).toList()).orderByAsc("id")))
                .forEach(r -> latest.put(r.getPaymentAttemptNo(), r));
        return rows.stream().map(p -> {
            OrdTerminalRefund r = latest.get(p.getAttemptNo());
            String masked = p.getCardMasked();
            return new ExceptionCase(p.getAttemptNo(), p.getEntityNo(), p.getStoreNo(),
                    p.getStoreOrderNo(), p.getPayOrderNo(), p.getTerminalNo(),
                    p.getPaidMinor() == null ? 0 : p.getPaidMinor(), p.getCurrency(), p.getStatus(), p.getFailCode(),
                    p.getCardBrand(), masked == null ? null : masked.substring(Math.max(0, masked.length() - 4)),
                    instant(p.getPaidAt()), instant(p.getSettledAt()),
                    r == null ? null : r.getRefundAttemptNo(), r == null ? null : r.getStatus());
        }).toList();
    }

    private Instant instant(LocalDateTime at) {
        return at == null ? null : at.atZone(clock.getZone()).toInstant();
    }

    // ------------------------------------------------------------------ helpers

    /** 执行时限；预建应答没给（结果不明后事后查到的）按 created_at + 30 分钟兜底 */
    private static LocalDateTime deadline(OrdTerminalRefund row) {
        if (row.getExpireAt() != null) return row.getExpireAt();
        return row.getCreatedAt() == null ? null : row.getCreatedAt().plus(UNSENT_LIMIT);
    }

    private static boolean booking(OrdTerminalRefund row) {
        return BOOK_PENDING.equals(row.getFailCode()) || BOOK_EXCEPTION.equals(row.getFailCode());
    }

    private StoreTerminalRefundPort port() {
        StoreTerminalRefundPort port = pay.getIfAvailable();
        if (port == null) throw BizException.of(ErrorCode.PAY_CHANNEL_UNAVAILABLE);
        return port;
    }

    private void touch(OrdTerminalRefund row) {
        unscoped(() -> refunds.update(null, new UpdateWrapper<OrdTerminalRefund>().eq("tenant_no", TENANT)
                .eq("refund_attempt_no", row.getRefundAttemptNo()).set("updated_at", now())));
    }

    private interface Sets {
        void apply(UpdateWrapper<OrdTerminalRefund> w);
    }

    /** 条件迁移：当前状态在 {@code from} 里才改；返回是否改到 */
    private boolean update(String attemptNo, Set<String> from, String to, Sets extra) {
        var w = new UpdateWrapper<OrdTerminalRefund>().eq("tenant_no", TENANT).eq("refund_attempt_no", attemptNo)
                .in("status", from).set("status", to).set("updated_at", now()).setSql("version=version+1");
        if (!OPEN.contains(to)) w.set("settled_at", now());
        extra.apply(w);
        return unscoped(() -> refunds.update(null, w)) == 1;
    }

    private OrdSubOrder requireOrder(Scope scope, String storeOrderNo) {
        OrdSubOrder order = subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", TENANT)
                .eq("entity_no", scope.entityNo()).eq("store_no", scope.storeNo())
                .apply(StoreOrderGate.REFUNDABLE).eq("store_order_no", storeOrderNo));
        if (order == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return order;
    }

    /** 本单在终端上收成功的那笔；不是本单的支付单回 NOT_FOUND，没收成功回 PAY_ORDER_STATE */
    private OrdTerminalPayment requirePaid(OrdSubOrder order, String payOrderNo, boolean lock) {
        var q = new QueryWrapper<OrdTerminalPayment>().eq("tenant_no", TENANT).eq("store_order_no", order.getStoreOrderNo())
                .eq("pay_order_no", payOrderNo);
        if (lock) q.last("FOR UPDATE");
        OrdTerminalPayment row = payments.selectOne(q);
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (!CollectionAttemptStatus.SUCCEEDED.equals(row.getStatus()) || row.getPaidMinor() == null) {
            throw BizException.of(ErrorCode.PAY_ORDER_STATE, row.getStatus());
        }
        return row;
    }

    /** 本单待退回的异常收款：不是本单的尝试回 NOT_FOUND，不是 EXCEPTION 或没有实收回 PAY_ORDER_STATE */
    private OrdTerminalPayment requireException(OrdSubOrder order, String attemptNo, boolean lock) {
        var q = new QueryWrapper<OrdTerminalPayment>().eq("tenant_no", TENANT).eq("store_order_no", order.getStoreOrderNo())
                .eq("attempt_no", attemptNo);
        if (lock) q.last("FOR UPDATE");
        OrdTerminalPayment row = payments.selectOne(q);
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (!CollectionAttemptStatus.EXCEPTION.equals(row.getStatus()) || row.getPaidMinor() == null
                || row.getPaidMinor() <= 0 || row.getPayOrderNo() == null) {
            throw BizException.of(ErrorCode.PAY_ORDER_STATE, row.getStatus());
        }
        return row;
    }

    /** 错误文案里的金额：按币别小数位还原（与打印事实同一口径），带币别 */
    private static String major(long minor, String currency) {
        int scale = java.util.Currency.getInstance(currency).getDefaultFractionDigits();
        return java.math.BigDecimal.valueOf(minor, Math.max(scale, 0)).toPlainString() + " " + currency;
    }

    private OrdTerminalRefund byIdem(String storeNo, String idemKey) {
        return unscoped(() -> refunds.selectOne(new QueryWrapper<OrdTerminalRefund>().eq("tenant_no", TENANT)
                .eq("store_no", storeNo).eq("idem_key", idemKey)));
    }

    private OrdTerminalRefund reload(String attemptNo) {
        return unscoped(() -> refunds.selectOne(new QueryWrapper<OrdTerminalRefund>().eq("tenant_no", TENANT)
                .eq("refund_attempt_no", attemptNo)));
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private LocalDateTime local(Instant at) {
        return at == null ? null : LocalDateTime.ofInstant(at, clock.getZone());
    }

    /**
     * {@code requestNo} 不落库、用 {@code refundNo} 填：near-pay 预建时两个字段用同一个值构造，永远相等；终端刷卡信封的
     * AAD 由 near-pay 按 terminalNo|payOrderNo|refundNo 拼，requestNo 不参与（2026-12-14 NearPay 确认）。
     */
    private RefundView view(OrdTerminalRefund r, boolean replayed) {
        return new RefundView(r.getRefundAttemptNo(), r.getStoreOrderNo(), r.getPayOrderNo(), r.getRefundNo(),
                r.getRefundNo(), r.getKind(), r.getNeedCard() == null ? null : r.getNeedCard() == 1,
                r.getAmountMinor(), r.getCurrency(), r.getStatus(),
                r.getExpireAt() == null ? null : r.getExpireAt().atZone(clock.getZone()).toInstant(), r.getFailCode(),
                r.getOperatorNo(), r.getApproverNo(), replayed);
    }

    private static <T> T unscoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }
}

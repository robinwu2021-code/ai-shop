package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.job.RecoveryBatch;
import ai.neargo.shop.spi.marketing.StoredValueReturnPort;
import ai.neargo.shop.spi.marketing.TimesCardSalePort;
import ai.neargo.shop.spi.pay.CollectionRefundPort;
import ai.neargo.shop.spi.pay.PaymentMethods;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderItemMapper;
import ai.neargo.shop.trade.order.StoreOrderIndustryPolicy;
import ai.neargo.shop.trade.order.aftersale.AfterSaleRefundSettlement;
import ai.neargo.shop.trade.order.mapper.RefundObligationMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.order.mapper.RefundLedgerMapper;
import ai.neargo.shop.trade.order.refund.service.BasicRefundPolicy;
import ai.neargo.shop.trade.payment.OfflineReceiptCodes;
import ai.neargo.shop.trade.payment.OrderPaymentCodes;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.RefundKind;
import ai.neargo.shop.trade.payment.OrderPaymentTimes;
import ai.neargo.shop.trade.payment.StoreRefundCodes;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreTerminalRefundService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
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
 * {@link StoreOrderRefundService}（订单改造 C8）。先在锁住门店订单的事务里定好计划（哪几笔收款各退多少，写进退款义务表），
 * 提交后逐笔执行：现金直接记负数流水（请店员退现金）；终端刷卡交给 {@link StoreTerminalRefundService} 预建、到终端执行；
 * 收款码、付款链接、线上收款调 near-pay 原路退。三条最后都经结算服务落帐（已退、O10、事件、退完归还库存）。
 */
@Service
public class StoreOrderRefundServiceImpl implements StoreOrderRefundService {

    private static final Logger log = LoggerFactory.getLogger(StoreOrderRefundServiceImpl.class);
    static final String CASH = "CASH", CARD = LEG_CARD, COLLECT = "COLLECT",
            STORED_VALUE = PaymentMethods.STORED_VALUE;
    /** 店里自己收的转账、外接刷卡机、其他：店员当面退，与现金同一段，不进班次，权限单独一个 */
    static final String EXTERNAL = "EXTERNAL";
    private static final String PENDING = "PENDING", PROCESSING = "PROCESSING", SUCCEEDED = "SUCCEEDED",
            FAILED = "FAILED";
    private static final Set<String> OPEN = Set.of(PENDING, PROCESSING);
    /** 待人工确认：near-pay 给的处理中子原因，记在 {@code error_code} 上 */
    static final String MANUAL_CONFIRM = StoreRefundCodes.MANUAL_CONFIRM;
    /** 首次执行的宽限：这段时间内补偿任务不来抢 */
    private static final long FIRST_CHECK_MILLIS = 60_000;
    private static final Set<String> PAID_STATES = Set.of(OrdSubOrder.WAIT_FULFILL, OrdSubOrder.FULFILLING,
            OrdSubOrder.COMPLETED);

    private final SubOrderMapper subOrders;
    private final OfflinePaymentMapper payments;
    private final StoreOrderRefundMapper plans;
    private final OrderItemMapper items;
    private final RefundLedgerMapper ledger;
    private final StoreOrderSettlementService settlements;
    private final ObjectProvider<StoreTerminalRefundService> terminal;
    private final ObjectProvider<CollectionRefundPort> collections;
    private final ServiceLineRefunds serviceLines;
    private final CashSteps cashSteps;
    private final TransactionTemplate writes;
    private final Clock clock;
    @Autowired
    private StoredValueReturnPort storedValue;
    private TimesCardSalePort timesCards;
    private AfterSaleRefundSettlement afterSales;

    /** 手工构造的测试里没有它，那时没有售后要顾 */
    @Autowired(required = false)
    public void setAfterSales(AfterSaleRefundSettlement afterSales) {
        this.afterSales = afterSales;
    }

    /** 手工构造的测试里没有它，退款其余行为不变 */
    @Autowired(required = false)
    public void setTimesCards(TimesCardSalePort timesCards) {
        this.timesCards = timesCards;
    }

    public StoreOrderRefundServiceImpl(SubOrderMapper subOrders, OfflinePaymentMapper payments,
            StoreOrderRefundMapper plans, OrderItemMapper items, RefundLedgerMapper ledger,
            StoreOrderSettlementService settlements,
            ObjectProvider<StoreTerminalRefundService> terminal, ObjectProvider<CollectionRefundPort> collections,
            ServiceLineRefunds serviceLines, CashSteps cashSteps,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            ObjectProvider<Clock> clock) {
        this.subOrders = subOrders;
        this.payments = payments;
        this.plans = plans;
        this.items = items;
        this.ledger = ledger;
        this.settlements = settlements;
        this.terminal = terminal;
        this.collections = collections;
        this.serviceLines = serviceLines;
        this.cashSteps = cashSteps;
        this.writes = new TransactionTemplate(manager);
        this.writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.clock = clock.getIfAvailable(Clock::systemDefaultZone);
    }

    @Override
    public RefundResult refund(Scope scope, RefundCmd cmd) {
        return refund(scope, cmd, false);
    }

    @Override
    public RefundResult refundLines(Scope scope, RefundCmd cmd) {
        return refund(scope, cmd, true);
    }

    private RefundResult refund(Scope scope, RefundCmd cmd, boolean industryLines) {
        String key = IdempotencyScope.requireKey(cmd.requestKey());
        if (cmd.amountMinor() != null && cmd.amountMinor() <= 0) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (scope.operatorNo() == null || scope.operatorNo().isBlank()) {
            throw BizException.of(ErrorCode.PAY_REFUND_OPERATOR_REQUIRED);
        }
        var sub = unscoped(() -> requireOrder(scope, cmd.storeOrderNo(), false));
        // 餐饮按菜退：定计划时就占住份数；零售门店单、到店服务单钱退成了才记份数（ServiceLineRefunds）
        boolean claimed = industryLines && !StoreOrderGate.lineRefundable(sub);
        String executionNo = StoreOrderRefundMapper.PREFIX + hash(scope.entityNo(), scope.storeNo(),
                sub.getStoreOrderNo(), key).substring(0, 29).toUpperCase(java.util.Locale.ROOT);
        String amount = String.valueOf(cmd.amountMinor()), reason = cmd.reason() == null ? "" : cmd.reason();
        String input = claimed ? hash("LINES", canonical(cmd.lines()), reason)
                : cmd.lines().isEmpty() ? hash(amount, reason) : hash(amount, reason, canonical(cmd.lines()));
        // 上一次退成了、记份数前断掉的，先补记再算；单独提交，下面校验不过也不撤
        closeLines(sub);
        Boolean created = writes.execute(tx -> unscoped(() -> plan(scope, sub.getStoreOrderNo(), executionNo, input,
                cmd.amountMinor(), cmd.lines(), claimed)));
        for (var leg : unscoped(() -> plans.legs(executionNo))) {
            if (PENDING.equals(col(leg, "state"))) execute(scope, sub, leg, cmd.reason());
        }
        closeLines(sub);
        return result(scope, sub, executionNo, !Boolean.TRUE.equals(created), false);
    }

    @Override
    public RefundResult get(Scope scope, String storeOrderNo, String refundNo) {
        var sub = unscoped(() -> requireOrder(scope, storeOrderNo, false));
        String executionNo = refundNo != null ? refundNo : unscoped(() -> plans.latest(sub.getStoreOrderNo()));
        if (executionNo == null) throw BizException.of(ErrorCode.NOT_FOUND);
        var legs = unscoped(() -> plans.legs(executionNo));
        if (legs.isEmpty() || !sub.getStoreOrderNo().equals(legs.getFirst().get("store_order_no"))) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        for (var leg : legs) requireLeg(scope, (String) col(leg, "kind"));
        return result(scope, sub, executionNo, true, true);
    }

    @Override
    public Preview preview(Scope scope, String storeOrderNo, Long amountMinor, List<LineQty> lines) {
        return unscoped(() -> {
            var sub = requireOrder(scope, storeOrderNo, false);
            boolean paid = PAID_STATES.contains(sub.getStatus());
            var sources = paid ? sources(sub) : List.<Source>of();
            long total = left(sources);
            var refundable = paid && total > 0 && StoreOrderGate.lineRefundable(sub) ? serviceLines.refundable(sub)
                    : List.<RefundableLine>of();
            if (total == 0 && amountMinor == null && (lines == null || lines.isEmpty())) {
                return new Preview(sub.getStoreOrderNo(), sub.getCurrency(), 0, List.of(), refundable);
            }
            Long want = lines == null || lines.isEmpty() ? amountMinor
                    : Long.valueOf(byLines(sub, sources, amountMinor, lines).amountMinor());
            // 以前付出的钱刚好够这几份：不用再付，没有要退的笔
            boolean nothing = want != null && want == 0 && lines != null && !lines.isEmpty();
            var legs = (nothing ? List.<Take>of() : allocate(sub, sources, want)).stream().map(t -> new PlanLeg(t.kind(), routeOf(t.kind()),
                    methodOf(t.row(), t.kind()), (String) col(t.row(), "pay_order_no"), t.amount())).toList();
            return new Preview(sub.getStoreOrderNo(), sub.getCurrency(), total, legs, refundable);
        });
    }

    @Override
    public Preview previewLines(Scope scope, String storeOrderNo, List<LineQty> lines) {
        return unscoped(() -> {
            var sub = requireOrder(scope, storeOrderNo, false);
            if (!PAID_STATES.contains(sub.getStatus())) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
            var sources = sources(sub);
            long amount = lineRefund(sub, lines).amountMinor();
            var takes = amount == 0 ? List.<Take>of() : allocate(sub, sources, amount);
            // 问的是 refundLines 会不会受理，没有权限的那一笔现在就说
            takes.forEach(t -> requireLeg(scope, t.kind()));
            var legs = takes.stream()
                    .map(t -> new PlanLeg(t.kind(), routeOf(t.kind()), methodOf(t.row(), t.kind()),
                            (String) col(t.row(), "pay_order_no"), t.amount())).toList();
            return new Preview(sub.getStoreOrderNo(), sub.getCurrency(), amount, legs, List.of());
        });
    }

    @Override
    public Preview previewByPayment(Scope scope, String payOrderNo, Long amountMinor) {
        String storeOrderNo = settlements.orderOfPayment(payOrderNo);
        return storeOrderNo == null ? new Preview(null, null, 0, List.of(), List.of()) : preview(scope, storeOrderNo, amountMinor);
    }

    @Override
    public RecoveryBatch.Tally reconcile(int limit) {
        var due = unscoped(() -> plans.due(clock.millis(), Math.max(1, limit)));
        var refunds = RecoveryBatch.run(due, d -> {
            var leg = leg(d.executionNo(), d.id());
            if (leg == null) return RecoveryBatch.Outcome.SKIPPED;
            var scope = new Scope(d.entityNo(), d.storeNo(), d.operatorNo(), false, false, false);
            if (!recheck(scope, orderOf(d.storeOrderNo()), leg)) return RecoveryBatch.Outcome.FAILED;
            return RecoveryBatch.Outcome.of(!OPEN.contains(col(leg(d.executionNo(), d.id()), "state")));
        }, (d, e) -> log.warn("[store-order-refund] 补偿 {} {} 失败", d.storeOrderNo(), d.executionNo(), e));
        if (afterSales == null) return refunds;
        var resources = afterSales.recoverResources(Math.max(1, limit));
        return new RecoveryBatch.Tally(refunds.done() + resources.done(), refunds.pending() + resources.pending(),
                refunds.failed() + resources.failed());
    }

    /** 计划里的这一笔；没有为空 */
    private Map<String, Object> leg(String executionNo, long id) {
        return unscoped(() -> plans.legs(executionNo)).stream().filter(x -> num(x, "id") == id).findFirst().orElse(null);
    }

    // ------------------------------------------------------------------ 替售后退

    @Override
    public void planAfterSale(OrdSubOrder sub, AfterSaleRefund refund) {
        unscoped(() -> {
            try {
                var returnable = new ArrayList<>(sources(sub).stream()
                        .filter(StoreOrderRefundServiceImpl::returnsItself).toList());
                // 线上单当面收的现金：由点退款的店员退，没有店员在场就不动
                var cash = remaining(payments.groupCashSource(sub.getStoreOrderNo()));
                if (refund.cashierNo() != null) {
                    returnable.addAll(cash);
                } else if (refund.amountMinor() > left(returnable)
                        && refund.amountMinor() <= left(returnable) + left(cash)) {
                    throw BizException.of(ErrorCode.AFTERSALE_CASH_RETURN_REQUIRED);
                }
                for (var take : allocate(sub, returnable, refund.amountMinor())) {
                    plans.insertLeg(refund.refundNo(), sub.getStoreOrderNo(), take.kind(),
                            (String) col(take.row(), "record_no"), sub.getCurrency(), take.amount(),
                            (String) col(take.row(), "pay_order_no"),
                            hash(refund.afterSaleNo(), String.valueOf(refund.amountMinor())),
                            CASH.equals(take.kind()) ? refund.cashierNo() : refund.operatorNo(),
                            clock.millis() + FIRST_CHECK_MILLIS);
                }
            } catch (BizException refused) {
                log.error("[store-order-refund] 售后 {} 要退 {}，订单 {} 上没有够退的收款：{}", refund.afterSaleNo(),
                        refund.amountMinor(), sub.getStoreOrderNo(), refused.errorCode());
                plans.insertRefused(refund.refundNo(), sub.getStoreOrderNo(), refund.afterSaleNo(), sub.getCurrency(),
                        refund.amountMinor(), refused.errorCode().name(), refund.operatorNo(), clock.millis());
            }
            return plans.linkAfterSale(refund.refundNo(), refund.afterSaleNo());
        });
    }

    @Override
    public void executePlanned(String storeOrderNo, String refundNo) {
        var sub = orderOf(storeOrderNo);
        for (var leg : unscoped(() -> plans.legs(refundNo))) {
            if (!PENDING.equals(col(leg, "state"))) continue;
            // 退款人记在计划上；要不要退由售后定过，这里不看权限
            var scope = new Scope(sub.getEntityNo(), sub.getStoreNo(), (String) col(leg, "operator_no"), false, false);
            execute(scope, sub, leg, "售后退款");
        }
    }

    /** 不用人在场就能退回去的收款：收款码、付款链接、线上付的、储值。没有支付单号的退不了 */
    private static boolean returnsItself(Source source) {
        return routeOf(kindOf(source.row())) == Route.ORIGINAL && col(source.row(), "pay_order_no") != null;
    }

    /** 已经有计划的单：定计划时核过能不能退，这里只按单号取 */
    private OrdSubOrder orderOf(String storeOrderNo) {
        return unscoped(() -> subOrders.selectOne(new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN")
                .eq("store_order_no", storeOrderNo).last("LIMIT 1")));
    }

    // ------------------------------------------------------------------ 计划

    /** 锁单、定计划；这个退款号已有计划就不再定（重放），金额或原因不同报冲突。回 true = 新定的 */
    private boolean plan(Scope scope, String storeOrderNo, String executionNo, String input, Long amountMinor,
            List<LineQty> lines, boolean claimed) {
        var sub = requireOrder(scope, storeOrderNo, true);
        var existing = plans.legs(executionNo);
        if (!existing.isEmpty()) {
            for (var leg : existing) requireLeg(scope, (String) col(leg, "kind"));
            if (!input.equals(existing.getFirst().get("input_hash"))) throw BizException.of(ErrorCode.CONFLICT);
            return false;
        }
        if (!PAID_STATES.contains(sub.getStatus())) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        // 售后正在退的那几件，到账才记份数；这时按行退会把同几件再退一次
        if (!lines.isEmpty() && afterSales != null && afterSales.waitingCash(sub)) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        // 用过的次卡不自动折算；商家自己填金额的放行，那就是人工处理
        if (timesCards != null && (amountMinor == null || !lines.isEmpty())) {
            timesCards.requireRefundable(storeOrderNo, lines.stream()
                    .collect(Collectors.toMap(l -> String.valueOf(l.orderItemId()), LineQty::qty, Integer::sum)));
        }
        var sources = sources(sub);
        if (claimed) {
            var refund = lineRefund(sub, lines);
            if (refund.amountMinor() == 0) {
                returnFree(scope, sub, sources, executionNo, input, refund);
                return true;
            }
            claim(sub, refund);
            amountMinor = refund.amountMinor();
        }
        var byLines = claimed || lines.isEmpty() ? null : byLines(sub, sources, amountMinor, lines);
        if (byLines != null && byLines.amountMinor() == 0) {
            var last = sources.getFirst().row();
            requireLeg(scope, kindOf(last));
            plans.insertNothingToPay(executionNo, sub.getStoreOrderNo(), kindOf(last), (String) col(last, "record_no"),
                    sub.getCurrency(), input, scope.operatorNo(), clock.millis());
        } else for (var take : allocate(sub, sources, byLines == null ? amountMinor : Long.valueOf(byLines.amountMinor()))) {
            requireLeg(scope, take.kind());
            plans.insertLeg(executionNo, sub.getStoreOrderNo(), take.kind(), (String) col(take.row(), "record_no"),
                    sub.getCurrency(), take.amount(), (String) col(take.row(), "pay_order_no"), input,
                    scope.operatorNo(), clock.millis() + FIRST_CHECK_MILLIS);
        }
        if (byLines != null) serviceLines.supersede(sub);
        if (byLines != null) plans.saveLines(executionNo, byLines.json());
        return true;
    }

    /** 白送的菜没有钱可退，但这几份不用再上：照样占住份数，留一行金额 0 的记录，同一个请求重发不会再占 */
    private void returnFree(Scope scope, OrdSubOrder sub, List<Source> sources, String executionNo, String input,
            LineRefund refund) {
        var source = sources.stream().map(Source::row).filter(row -> scope.allows(kindOf(row))).findFirst();
        // 一分钱没收过的单没有收款行可挂，只回 0
        if (source.isEmpty()) return;
        claim(sub, refund);
        plans.insertNothingToPay(executionNo, sub.getStoreOrderNo(), kindOf(source.get()),
                (String) col(source.get(), "record_no"), sub.getCurrency(), input, scope.operatorNo(), clock.millis());
    }

    private ServiceLineRefunds.Plan byLines(OrdSubOrder sub, List<Source> sources, Long amountMinor, List<LineQty> lines) {
        if (!StoreOrderGate.lineRefundable(sub)) throw BizException.of(ErrorCode.BAD_REQUEST);
        var plan = serviceLines.plan(sub, lines, left(sources));
        if (amountMinor != null && amountMinor != plan.amountMinor()) throw BizException.of(ErrorCode.AFTERSALE_AMOUNT_INVALID);
        return plan;
    }

    /** 同样几行不论先后，重放都算同一次 */
    private static String canonical(List<LineQty> lines) {
        return lines.stream().map(l -> l.orderItemId() + "x" + l.qty()).sorted()
                .collect(java.util.stream.Collectors.joining(","));
    }

    private static long left(List<Source> sources) {
        return sources.stream().mapToLong(Source::left).sum();
    }

    private record Source(Map<String, Object> row, long left) { }

    private record Take(Map<String, Object> row, String kind, long amount) { }

    /** 按行退的金额，和每一行该记的已退增量 */
    private record LineRefund(long amountMinor, Map<Long, long[]> claims) { }

    /**
     * 按行退多少钱：每行 = 实付分摊按件数的累计差（与售后同一算法，尾差落在最后一件）。台币只能退整元，
     * 所以拿整单已退行金额的「退前、退后」各自取整再相减，零头留给后面的行，全部退完时一元不差。
     */
    private LineRefund lineRefund(OrdSubOrder sub, List<LineQty> lines) {
        var rows = new LinkedHashMap<Long, OrdItem>();
        for (var item : items.selectList(new QueryWrapper<OrdItem>().eq("tenant_no", "MAIN")
                .eq("store_order_no", sub.getStoreOrderNo()).orderByAsc("id"))) rows.put(item.getId(), item);
        long before = rows.values().stream().mapToLong(i -> nz(i.getRefundedMinor())).sum(), after = before;
        var claims = new LinkedHashMap<Long, long[]>();
        for (var line : lines) {
            var item = rows.get(line.orderItemId());
            if (item == null) throw BizException.of(ErrorCode.NOT_FOUND);
            long refundedQty = nz(item.getRefundedQty()), share = nz(item.getPaidShareMinor());
            if (line.qty() <= 0 || refundedQty + line.qty() > item.getQty()
                    || claims.containsKey(item.getId())) {
                throw BizException.of(ErrorCode.PAY_REFUND_EXCEEDS, share - nz(item.getRefundedMinor()));
            }
            long minor = BasicRefundPolicy.prefix(share, refundedQty + line.qty(), item.getQty())
                    - nz(item.getRefundedMinor());
            claims.put(item.getId(), new long[] {line.qty(), minor});
            after = Math.addExact(after, minor);
        }
        long step = cashSteps.of(sub.getCurrency());
        return new LineRefund(after / step * step - before / step * step, claims);
    }

    private void claim(OrdSubOrder sub, LineRefund refund) {
        refund.claims().forEach((id, claim) -> {
            if (ledger.addItemRefund(id, (int) claim[0], claim[1]) != 1) {
                log.warn("[store-order-refund] {} 行 {} 记不上已退 {} 件", sub.getStoreOrderNo(), id, claim[0]);
                throw BizException.of(ErrorCode.CONFLICT);
            }
        });
    }

    /** 收款来源，最近的在前；可退 = 实收 − 已退 − 别的退款在途。线上付的还要扣掉走售后退的（售后不写负数收款行） */
    private List<Source> sources(OrdSubOrder sub) {
        long afterSale = plans.afterSaleRefunds(sub.getStoreOrderNo(), false);
        var result = new ArrayList<Source>();
        for (var source : remaining(payments.refundSources(sub.getStoreOrderNo()))) {
            long left = source.left();
            if (OrderPaymentCodes.Source.ONLINE.equals(col(source.row(), "source"))) {
                long taken = Math.min(left, afterSale);
                left -= taken;
                afterSale -= taken;
            }
            result.add(new Source(source.row(), left));
        }
        return result;
    }

    /** 每笔收款还剩多少可退：实收 − 已退 − 别的退款在途 */
    private List<Source> remaining(List<Map<String, Object>> rows) {
        return rows.stream().map(row -> new Source(row, Math.max(0, num(row, "amount_minor")
                - num(row, "refunded_minor") - plans.inFlight((String) col(row, "record_no"))))).toList();
    }

    /** 从最近的收款开始逐笔分，直到分满；{@code amountMinor} 为空 = 剩余可退全额 */
    private List<Take> allocate(OrdSubOrder sub, List<Source> sources, Long amountMinor) {
        long total = left(sources);
        long want = amountMinor == null ? total : amountMinor;
        if (want <= 0 || want > total) throw BizException.of(ErrorCode.PAY_REFUND_EXCEEDS, total);
        if (!cashSteps.onStep(want, sub.getCurrency())) throw BizException.of(ErrorCode.BAD_REQUEST);
        var takes = new ArrayList<Take>();
        for (var source : sources) {
            long amount = Math.min(want, source.left());
            if (amount <= 0) continue;
            String kind = kindOf(source.row());
            // 储值按原批次加回，第一期只能整笔退
            if (STORED_VALUE.equals(kind) && amount != num(source.row(), "amount_minor")) {
                throw BizException.of(ErrorCode.SV_PARTIAL_REFUND);
            }
            takes.add(new Take(source.row(), kind, amount));
            want -= amount;
        }
        return takes;
    }

    private static Route routeOf(String kind) {
        return switch (kind) {
            case CASH, EXTERNAL -> Route.CASH;
            case CARD -> Route.TERMINAL;
            default -> Route.ORIGINAL;
        };
    }

    /** 钱包、扫码的付款方式在渠道列，其余在方式列；店里自己收的换成对外的词 */
    static String methodOf(String kind, String method, String payChannel) {
        if (EXTERNAL.equals(kind)) return OfflineReceiptCodes.shownMethod(method);
        return method != null ? method : payChannel;
    }

    private static String methodOf(Map<String, Object> row, String kind) {
        return methodOf(kind, (String) col(row, "method"), (String) col(row, "pay_channel"));
    }

    // 在计划事务中核对每笔，任一渠道未授权时整笔回滚，不启动外部退款。
    private static void requireLeg(Scope scope, String kind) {
        if (!scope.allows(kind)) {
            throw BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN,
                    BizPerms.labelOf(switch (kind) {
                        case CASH -> BizPerms.CASH_REFUND;
                        case EXTERNAL -> BizPerms.EXTERNAL_REFUND;
                        case STORED_VALUE -> BizPerms.SV_REFUND;
                        default -> BizPerms.PAY_REFUND;
                    }));
        }
    }

    private static String kindOf(Map<String, Object> row) {
        if (OrderPaymentCodes.Source.OFFLINE.equals(col(row, "source"))) {
            return CASH.equals(col(row, "method")) ? CASH : EXTERNAL;
        }
        if (STORED_VALUE.equals(col(row, "method"))) return STORED_VALUE;
        return num(row, "terminal") == 1 ? CARD : COLLECT;
    }

    // ------------------------------------------------------------------ 执行

    /** @return {@code false} 没问到结果或没记成账，留在处理中下次再来；退成、被拒、执行方还在处理都是 {@code true} */
    private boolean execute(Scope scope, OrdSubOrder sub, Map<String, Object> leg, String reason) {
        long id = num(leg, "id");
        String kind = (String) col(leg, "kind"), source = (String) col(leg, "source_no");
        String payOrderNo = (String) col(leg, "pay_order_no");
        long amount = num(leg, "amount_minor");
        String legKey = StoreOrderRefundService.legKey((String) col(leg, "execution_no"), source);
        try {
            switch (kind) {
                case CASH, EXTERNAL -> {
                    // 退款号先记上：记流水的同一个事务里就能认出这一笔已退成，不必等下面再标
                    mark(id, PROCESSING, legKey, null);
                    settlements.recordOrderRefund(new StoreOrderSettlementService.OrderRefund(sub.getStoreOrderNo(),
                            OrderPaymentCodes.Source.OFFLINE, (String) col(leg, "method"), null, null, legKey, source,
                            amount, CASH.equals(kind) ? RefundKind.CASH : RefundKind.EXTERNAL,
                            OrderPaymentTimes.utc(clock.instant()), scope.operatorNo()));
                    mark(id, SUCCEEDED, legKey, null);
                }
                case STORED_VALUE -> {
                    return returnStoredValue(sub, leg, legKey, scope.operatorNo());
                }
                case CARD -> {
                    var port = terminal.getIfAvailable();
                    if (port == null) throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
                    var view = port.create(new StoreTerminalRefundService.Scope(scope.entityNo(), scope.storeNo(),
                                    scope.operatorNo(), true), sub.getStoreOrderNo(),
                            new StoreTerminalRefundService.CreateCmd(legKey, payOrderNo, amount, "AUTO", reason, null));
                    terminalDone(sub, id, view.refundAttemptNo(), view);
                }
                default -> {
                    var port = collections.getIfAvailable();
                    if (port == null) throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
                    boolean online = OrderPaymentCodes.Source.ONLINE.equals(col(leg, "pay_source"));
                    CollectionRefundPort.Result r;
                    try {
                        r = online
                                ? port.refundOnline(StoreOrderIndustryPolicy.industry(sub.getCaller()), payOrderNo,
                                        amount, legKey, scope.operatorNo(), reason)
                                : port.refund(scope.storeNo(), scope.operatorNo(), payOrderNo, amount, reason, legKey);
                    } catch (BizException refused) {
                        throw refused;
                    } catch (RuntimeException unknown) {
                        if (col(leg, "authority_proof") != null) throw unknown;
                        // 超时等：near-pay 可能已收下，按处理中占着额度，之后用同一个退款号重发问结果；不挡后面几笔
                        log.warn("[store-order-refund] {} 原路退 {} 结果不明，待回查：{}", sub.getStoreOrderNo(), payOrderNo,
                                unknown.toString());
                        mark(id, PROCESSING, null, null);
                        return false;
                    }
                    return collectionDone(sub, leg, r, scope.operatorNo());
                }
            }
        } catch (BizException e) {
            log.warn("[store-order-refund] {} {} {} 退 {} 失败：{}", sub.getStoreOrderNo(), kind, payOrderNo, amount,
                    e.errorCode());
            // 已有执行方单号的是重发问结果被拒，不是退款失败：状态不动
            if (!CASH.equals(kind) && col(leg, "authority_proof") != null) throw e;
            mark(id, FAILED, null, e.errorCode().name());
        }
        return true;
    }

    /** 先加回余额再记退款行。两步都能重做，哪一步断了都按处理中留给对账任务，不判失败 */
    private boolean returnStoredValue(OrdSubOrder sub, Map<String, Object> leg, String legKey, String operator) {
        long id = num(leg, "id");
        String paymentNo = (String) col(leg, "pay_order_no");
        mark(id, PROCESSING, legKey, null);
        try {
            storedValue.returnPayment(paymentNo, operator);
            settlements.recordOrderRefund(new StoreOrderSettlementService.OrderRefund(sub.getStoreOrderNo(),
                    OrderPaymentCodes.Source.STORE_COLLECT, STORED_VALUE, paymentNo, STORED_VALUE, legKey,
                    (String) col(leg, "source_no"), num(leg, "amount_minor"), RefundKind.REFUND,
                    OrderPaymentTimes.utc(clock.instant()), operator));
            mark(id, SUCCEEDED, legKey, null);
            return true;
        } catch (RuntimeException e) {
            log.warn("[store-order-refund] {} 储值付款 {} 还没退完，对账任务会接着做", sub.getStoreOrderNo(), paymentNo, e);
            return false;
        }
    }

    private boolean collectionDone(OrdSubOrder sub, Map<String, Object> leg, CollectionRefundPort.Result r,
                                   String operator) {
        long id = num(leg, "id"), amount = num(leg, "amount_minor");
        String payOrderNo = (String) col(leg, "pay_order_no");
        String state = SUCCEEDED.equals(r.status()) ? SUCCEEDED : FAILED.equals(r.status()) ? FAILED : PROCESSING;
        if (SUCCEEDED.equals(state)) {
            LocalDateTime at = OrderPaymentTimes.utc(r.succeededAt(), clock);
            // 退款号先记上：记流水的同一个事务里就能认出这一笔已退成
            mark(id, PROCESSING, r.refundNo(), null);
            try {
                if (OrderPaymentCodes.Source.ONLINE.equals(col(leg, "pay_source"))) {
                    settlements.recordOrderRefund(new StoreOrderSettlementService.OrderRefund(sub.getStoreOrderNo(),
                            OrderPaymentCodes.Source.ONLINE,
                            (String) col(leg, "method"), payOrderNo, (String) col(leg, "pay_channel"), r.refundNo(),
                            (String) col(leg, "source_no"), amount, RefundKind.REFUND, at, operator));
                } else {
                    settlements.recordCollectionRefund(payOrderNo, r.refundNo(), amount, at, operator);
                }
            } catch (BizException unrecorded) {
                // 钱已经退出去了，不能算退失败（再退一次就多退了）：留在处理中，对账任务用同一个退款号再问、再记
                log.error("[store-order-refund] {} 退款 {} 已成功，记账没成：{}", sub.getStoreOrderNo(), r.refundNo(),
                        unrecorded.errorCode());
                return false;
            }
        }
        mark(id, state, r.refundNo(), switch (state) {
            case FAILED -> r.failCode() != null ? r.failCode() : "PAY_REFUND_FAILED";
            case PROCESSING -> r.pendingReason();
            default -> null;
        });
        // 成功事件比这次应答先到时，流水已经记上了
        if (PROCESSING.equals(state)) settlements.closeRefund(sub.getStoreOrderNo());
        return true;
    }

    private void terminalDone(OrdSubOrder sub, long id, String proof, StoreTerminalRefundService.RefundView view) {
        String state = terminalState(view.status());
        if (SUCCEEDED.equals(state)) {
            // 终端结果的推送比尝试号先记上时，流水已在、计划没收：先补尝试号再收，份数与状态同一事务
            mark(id, PROCESSING, proof, null);
            settlements.closeRefund(sub.getStoreOrderNo());
        }
        mark(id, state, proof, view.failCode());
    }

    /** 有一次失败、释放了它用掉的余额，先前晚到的那次就可能够记份数了：没有流水会触发，在这里补 */
    private void closeLines(OrdSubOrder sub) {
        if (StoreOrderGate.lineRefundable(sub) || StoreOrderGate.industryPrepay(sub))
            settlements.closeRefund(sub.getStoreOrderNo());
    }

    private static String terminalState(String status) {
        return switch (status == null ? "" : status) {
            case "SUCCEEDED" -> SUCCEEDED;
            case "FAILED", "EXPIRED" -> FAILED;
            default -> PROCESSING;
        };
    }

    // ------------------------------------------------------------------ 结果

    private RefundResult result(Scope scope, OrdSubOrder sub, String executionNo, boolean replayed, boolean refresh) {
        var legs = new ArrayList<Leg>();
        long total = 0;
        for (var leg : unscoped(() -> plans.legs(executionNo))) {
            if (RefundObligationMapper.SKIPPED.equals(col(leg, "state"))) continue;
            if (refresh && OPEN.contains(col(leg, "state"))) leg = refresh(scope, sub, leg);
            String kind = (String) col(leg, "kind"), state = (String) col(leg, "state");
            String code = (String) col(leg, "error_code");
            long amount = num(leg, "amount_minor");
            total += amount;
            String outcome = FAILED.equals(state) ? FAILED
                    : routeOf(kind) == Route.CASH ? "CASH_TO_RETURN"
                    : SUCCEEDED.equals(state) ? SUCCEEDED
                    : CARD.equals(kind) && !PROCESSING.equals(col(leg, "terminal_status")) ? "TERMINAL_REQUIRED"
                    : PROCESSING;
            NextStep next = switch (outcome) {
                case "CASH_TO_RETURN" -> NextStep.RETURN_CASH;
                case "TERMINAL_REQUIRED" -> NextStep.GO_TERMINAL;
                case PROCESSING -> MANUAL_CONFIRM.equals(code) ? NextStep.MANUAL_CONFIRM : NextStep.WAIT;
                default -> NextStep.NONE;
            };
            legs.add(new Leg(kind, routeOf(kind), methodOf(leg, kind), (String) col(leg, "pay_order_no"), amount,
                    outcome, next, (String) col(leg, "authority_proof"), code,
                    FAILED.equals(state) ? RefundFailMessages.of(code) : null));
        }
        return new RefundResult(executionNo, sub.getStoreOrderNo(), total, sub.getCurrency(), List.copyOf(legs),
                replayed);
    }

    /** 在途的一笔回查：刷卡看终端退款尝试；还没拿到执行方单号的、原路退的，用同一个退款号重发（幂等，回当前状态） */
    private Map<String, Object> refresh(Scope scope, OrdSubOrder sub, Map<String, Object> leg) {
        recheck(scope, sub, leg);
        var now = leg((String) col(leg, "execution_no"), num(leg, "id"));
        return now == null ? leg : now;
    }

    /** @return {@code false} 这次没问到结果或没记成账 */
    private boolean recheck(Scope scope, OrdSubOrder sub, Map<String, Object> leg) {
        long id = num(leg, "id");
        boolean answered = true;
        String proof = (String) col(leg, "authority_proof");
        try {
            if (CARD.equals(col(leg, "kind")) && proof != null) {
                var port = terminal.getIfAvailable();
                if (port == null) return true;
                var view = port.get(new StoreTerminalRefundService.Scope(scope.entityNo(), scope.storeNo(),
                        scope.operatorNo(), true), sub.getStoreOrderNo(), proof, true);
                terminalDone(sub, id, proof, view);
            } else {
                answered = execute(scope, sub, leg, null);
            }
            closeLines(sub);
            return answered;
        } catch (RuntimeException e) {
            log.info("[store-order-refund] 回查 {} {} 失败，下次再查：{}", sub.getStoreOrderNo(), proof, e.toString());
            unscoped(() -> plans.postpone(id, clock.millis()));
            return false;
        }
    }

    // ------------------------------------------------------------------ 工具

    private void mark(long id, String state, String proof, String errorCode) {
        unscoped(() -> plans.mark(id, state, proof, errorCode, clock.millis()));
    }

    private OrdSubOrder requireOrder(Scope scope, String orderNo, boolean lock) {
        if (orderNo == null || orderNo.isBlank()) throw BizException.of(ErrorCode.BAD_REQUEST);
        var q = new QueryWrapper<OrdSubOrder>().eq("tenant_no", "MAIN").eq("entity_no", scope.entityNo())
                .eq("store_no", scope.storeNo()).apply(StoreOrderGate.REFUNDABLE)
                .eq("store_order_no", orderNo).last(lock ? "LIMIT 1 FOR UPDATE" : "LIMIT 1");
        OrdSubOrder sub = subOrders.selectOne(q);
        if (sub == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return sub;
    }

    private static String hash(String... parts) {
        return IdempotencyScope.requestHash(parts);
    }

    private static Object col(Map<String, Object> row, String name) {
        Object v = row.get(name);
        return v != null ? v : row.get(name.toUpperCase(java.util.Locale.ROOT));
    }

    private static long nz(Number value) {
        return value == null ? 0 : value.longValue();
    }

    private static long num(Map<String, Object> row, String name) {
        Object v = col(row, name);
        return v == null ? 0 : ((Number) v).longValue();
    }

    private static <T> T unscoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }
}

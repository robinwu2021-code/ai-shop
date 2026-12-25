package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.food.service.support.RowTimes;
import ai.neargo.shop.food.service.support.HandoverReports;
import ai.neargo.shop.food.service.support.WrittenOffKitchenStop;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.entity.FnbSettlementItem;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.SalesQuotaClaimService;
import ai.neargo.shop.food.service.DiningCheckoutService;
import ai.neargo.shop.food.service.DiningOrderService;
import ai.neargo.shop.food.service.DiningReturnService;
import ai.neargo.shop.food.service.DiningTransactionRecoveryService;
import ai.neargo.shop.food.service.OrderExceptionService;

import ai.neargo.shop.food.service.support.OrderRecoveryLease;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import java.time.Duration;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;

/**
 * Fair source projection queues. A claim commits before owner access; poison records retain a
 * bounded backoff.
 *
 * <p>The lease lives only in {@code next_recovery_at} and is claimed/retired by compare-and-set on
 * that column. The business {@code version} that clients echo (pay/cancel, staff cancel) is never
 * touched by a claim or a finish; only the owner services move it, under their row lock and
 * optimistic version check, when recovery actually projects a state change. A due row that is
 * merely re-leased therefore never 409s an open page (C2).
 */
public class DiningTransactionRecoveryServiceImpl implements DiningTransactionRecoveryService {
    private static final Logger LOG = LoggerFactory.getLogger(DiningTransactionRecoveryServiceImpl.class);
    static final List<String> ORDER_PENDING =
            List.of("PREPARED", "PLACING", "UNKNOWN", FnbReturn.CANCEL_PENDING);
    static final List<String> CHECKOUT_PENDING = List.of("FROZEN", "COLLECTING", "SETTLED");
    static final LocalDateTime FINISHED = LocalDateTime.of(9999, 12, 31, 23, 59, 59);
    private final OrderBatchMapper batches;
    private final SettlementMapper settlements;
    private final ReturnMapper returns;
    private final DiningOrderService orders;
    private final DiningCheckoutService checkout;
    private final DiningReturnService afterSales;
    private final Clock clock;
    private final TransactionTemplate write;
    private final OrderRecoveryLease orderLease;

    /** 单库：订单表与本模块的表同一个事务管理器。 */
    public DiningTransactionRecoveryServiceImpl(
            OrderBatchMapper batches,
            SettlementMapper settlements,
            ReturnMapper returns,
            DiningOrderService orders,
            DiningCheckoutService checkout,
            DiningReturnService afterSales,
            Clock clock,
            PlatformTransactionManager manager) {
        this(batches, settlements, returns, orders, checkout, afterSales, clock, manager, manager);
    }

    /** @param orderManager 批次、预点单所在库（行业库）的事务管理器；{@code manager} 是本模块表所在库（交易库）的 */
    public DiningTransactionRecoveryServiceImpl(
            OrderBatchMapper batches,
            SettlementMapper settlements,
            ReturnMapper returns,
            DiningOrderService orders,
            DiningCheckoutService checkout,
            DiningReturnService afterSales,
            Clock clock,
            PlatformTransactionManager manager,
            PlatformTransactionManager orderManager) {
        this.batches = batches;
        this.settlements = settlements;
        this.returns = returns;
        this.orders = orders;
        this.checkout = checkout;
        this.afterSales = afterSales;
        this.clock = clock;
        write = new TransactionTemplate(manager);
        orderLease = new OrderRecoveryLease(batches, orderManager);
    }

    private enum Kind {
        ORDER,
        CHECKOUT,
        RETURN
    }

    private record Candidate(
            Kind kind,
            long id,
            String entity,
            String store,
            String number,
            LocalDateTime due,
            LocalDateTime created) {
        LocalDateTime effectiveDue() {
            return due != null
                    ? due
                    : created != null ? created : LocalDateTime.of(1970, 1, 1, 0, 0);
        }
    }

    @Override
    public Report recoverDue(int limit) {
        if (limit < 1 || limit > 200) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Recovery dispatch cannot hold a FOOD transaction");
        }
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        List<Candidate> due = candidates(now);
        due.sort(
                Comparator.comparing(Candidate::effectiveDue)
                        .thenComparing(Candidate::id)
                        .thenComparing(row -> row.kind().name()));
        int claimed = 0, complete = 0, pending = 0, failed = 0;
        for (Candidate row : due) {
            if (claimed == limit) break;
            var outcome = process(row, now);
            if (outcome == Outcome.SKIPPED) continue;
            claimed++;
            switch (outcome) {
                case COMPLETE -> complete++;
                case PENDING -> pending++;
                default -> failed++;
            }
        }
        reconcilePrepaid(now);
        settleCarts();
        settleQuotas();
        dispatchMissingTickets(now);
        orderExceptions();
        writtenOffKitchens();
        // Complete counts source projections, never full-batch refund or kitchen completion.
        return new Report(claimed, complete, pending, failed, unreportedHandovers());
    }

    /** 送厨时购物车锁在「提交中」超过这么久还没有结果，就按它名下批次的情况收尾。 */
    static final Duration CART_SUBMISSION_TIMEOUT = Duration.ofMinutes(5);

    private CheckCartService carts;

    /** 装上后，每轮恢复顺带收尾停在「提交中」的购物车；不装就不做（远程实现、旧装配）。 */
    public DiningTransactionRecoveryServiceImpl withCartSettlement(CheckCartService carts) {
        this.carts = carts;
        return this;
    }

    private KitchenTaskService kitchen;

    /** 装上后，每轮恢复顺带给「受理了却没有出品单」的批次补建出品单；出品按批次防重，和受理事件撞上也只建一张。 */
    public DiningTransactionRecoveryServiceImpl withKitchenDispatch(KitchenTaskService kitchen) {
        this.kitchen = kitchen;
        return this;
    }

    private void dispatchMissingTickets(LocalDateTime now) {
        if (kitchen == null) return;
        try {
            // 只看受理后 5 分钟到 1 小时的：更早的交给受理事件自己的重试，更晚的要人看。
            var recent = batches.acceptedBetween(now.minusHours(1),
                    now.minus(CART_SUBMISSION_TIMEOUT), 200);
            var byEntity = recent.stream().collect(Collectors.groupingBy(FnbOrderBatch::getEntityNo));
            for (var group : byEntity.entrySet()) {
                var missing = kitchen.withoutMakeTicket(group.getKey(),
                        group.getValue().stream().map(FnbOrderBatch::getBatchNo).toList());
                for (var batch : group.getValue()) {
                    if (!missing.contains(batch.getBatchNo())) continue;
                    dispatch(batch);
                }
            }
        } catch (RuntimeException unavailable) {
            LOG.warn("FOOD kitchen ticket recovery skipped: {}", unavailable.toString());
        }
    }

    /** 一批建不出来不挡别的；一小时还没建成就记成异常给店员看。 */
    private void dispatch(FnbOrderBatch batch) {
        try {
            kitchen.accepted(batch.getEntityNo(), batch.getStoreNo(), batch.getBatchNo(),
                    "RECOVER:" + batch.getBatchNo());
        } catch (RuntimeException later) {
            LOG.warn("FOOD kitchen ticket not created: {} {}", batch.getBatchNo(), later.toString());
        }
    }

    private OrderExceptionService exceptions;

    /** 装上后，每轮恢复顺带把受理超过一小时还没进厨房的批次记成异常，提醒店员处理；还分不清的直接退款再认一次，整单退完还没停的再停一次。 */
    public DiningTransactionRecoveryServiceImpl withOrderExceptions(OrderExceptionService exceptions) {
        this.exceptions = exceptions;
        return this;
    }

    private void orderExceptions() {
        if (exceptions == null) return;
        try {
            exceptions.recordOverdue(50);
        } catch (RuntimeException unavailable) {
            LOG.warn("FOOD overdue batch scan skipped: {}", unavailable.toString());
        }
        try {
            exceptions.reopenWithdrawn(200);
        } catch (RuntimeException unavailable) {
            LOG.warn("FOOD exception reopening skipped: {}", unavailable.toString());
        }
        try {
            exceptions.recheckRefunds(50);
        } catch (RuntimeException unavailable) {
            LOG.warn("FOOD refund recheck skipped: {}", unavailable.toString());
        }
        try {
            exceptions.stopRefunded(200);
        } catch (RuntimeException unavailable) {
            LOG.warn("FOOD refunded orders not stopped: {}", unavailable.toString());
        }
    }

    private WrittenOffKitchenStop writtenOff;

    /** 装上后，每轮恢复顺带把作废了还没停完菜的外带接着停。 */
    public DiningTransactionRecoveryServiceImpl withWrittenOffStops(WrittenOffKitchenStop writtenOff) {
        this.writtenOff = writtenOff;
        return this;
    }

    private void writtenOffKitchens() {
        if (writtenOff == null) return;
        try {
            writtenOff.recover(200);
        } catch (RuntimeException unavailable) {
            LOG.warn("FOOD written-off pickups not stopped: {}", unavailable.toString());
        }
    }

    private HandoverReports handovers;

    /** 装上后，每轮恢复顺带把上菜后没报到零售的补报；很久没报成的批次号写进结果。 */
    public DiningTransactionRecoveryServiceImpl withHandoverReports(HandoverReports handovers) {
        this.handovers = handovers;
        return this;
    }

    private List<String> unreportedHandovers() {
        if (handovers == null) return List.of();
        try {
            return handovers.recover(50);
        } catch (RuntimeException unavailable) {
            LOG.warn("FOOD handover reports skipped: {}", unavailable.toString());
            return List.of();
        }
    }

    private SalesQuotaClaimService quotas;

    /** 装上后，每轮恢复顺带把停在「已占」而批次已有结果的限量占用转正或释放；时限同购物车。 */
    public DiningTransactionRecoveryServiceImpl withQuotaSettlement(SalesQuotaClaimService quotas) {
        this.quotas = quotas;
        return this;
    }

    private CoreOrderBindingMapper bindings;

    /** 装上后，零售的门店订单事件（已付、取消）立刻收尾对应的先付堂食批次；每轮轮询的扫描不靠它。 */
    public DiningTransactionRecoveryServiceImpl withPrepayExpiry(CoreOrderBindingMapper bindings) {
        this.bindings = bindings;
        return this;
    }

    /**
     * 先付待付批次收尾，堂食与自提（TDD-餐饮先付堂食 第 3a、5 步）：绑定后超过五分钟还待付的批次，逐个读零售一次——
     * 已关单的先取消结帐单（结帐模块），再作废批次、放限量、解锁车（下单模块）；已付的（店员当面收、顾客扫店员出的码，
     * 没有结帐单走受理）由结帐模块受理、关车；顾客自提线上付清的仍走结帐单，由结帐模块分辨。一个没做成不挡后面的，下一轮重来。
     */
    private void reconcilePrepaid(LocalDateTime now) {
        try {
            for (var batch : sql(() -> batches.unpaidPrepaid(
                    RowTimes.local(clock.instant().minus(CART_SUBMISSION_TIMEOUT)), 50)))
                reconcile(batch.getEntityNo(), batch.getStoreNo(), batch.getBatchNo(), "EXPIRED");
        } catch (RuntimeException unavailable) {
            LOG.warn("FOOD prepaid reconcile skipped: {}", unavailable.toString());
        }
    }

    /**
     * 零售的门店订单事件（已付、取消）：按门店订单号找到还待付的先付批次，同轮询一样收尾，不等下一轮；返回处理了的批次数。
     * 取消原因是餐饮撤单给的（{@link DiningOrderServiceImpl#CUSTOMER_CANCEL_REASON} 等），批次事件记 {@code CANCELLED}，否则记超时。
     */
    public int reconcileStoreOrder(String entity, String storeOrderNo, String reason) {
        if (bindings == null || entity == null || entity.isBlank() || storeOrderNo == null || storeOrderNo.isBlank())
            return 0;
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Recovery dispatch cannot hold a FOOD transaction");
        }
        String action = DiningOrderServiceImpl.CUSTOMER_CANCEL_REASON.equals(reason)
                || DiningOrderServiceImpl.STAFF_CANCEL_REASON.equals(reason) ? "CANCELLED" : "EXPIRED";
        int done = 0;
        for (var binding : sql(() -> bindings.selectList(Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                .eq(FnbCoreOrderBinding::getTenantNo, "MAIN")
                .eq(FnbCoreOrderBinding::getEntityNo, entity)
                .eq(FnbCoreOrderBinding::getStoreOrderNo, storeOrderNo)
                .eq(FnbCoreOrderBinding::getStatus, "BOUND")))) {
            var batch = sql(() -> batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                    .eq(FnbOrderBatch::getTenantNo, "MAIN")
                    .eq(FnbOrderBatch::getEntityNo, entity)
                    .eq(FnbOrderBatch::getBatchNo, binding.getBatchNo())));
            if (batch != null && reconcile(entity, batch.getStoreNo(), batch.getBatchNo(), action)) done++;
        }
        return done;
    }

    private boolean reconcile(String entity, String store, String batchNo, String action) {
        try {
            var retail = orders.unpaidPrepay(entity, store, batchNo);
            if (retail == null) return false;
            if (retail.paid()) {
                return checkout.acceptPaidPrepay(entity, store, batchNo, retail.paymentRootNo(),
                        retail.storeOrderNo());
            }
            if (!retail.closed()) return false;
            checkout.cancelClosedUnpaid(entity, store, retail.paymentRootNo());
            return orders.expirePrepaid(entity, store, batchNo, action);
        } catch (RuntimeException later) {
            LOG.warn("FOOD prepaid reconcile deferred: {} {}", batchNo, later.toString());
            return false;
        }
    }

    private void settleQuotas() {
        if (quotas == null) return;
        try {
            quotas.settleStale(clock.instant().minus(CART_SUBMISSION_TIMEOUT), 50);
        } catch (RuntimeException unavailable) {
            LOG.warn("FOOD quota claim settlement skipped: {}", unavailable.toString());
        }
    }

    private void settleCarts() {
        if (carts == null) return;
        try {
            carts.settleStaleSubmissions(clock.instant().minus(CART_SUBMISSION_TIMEOUT), 50);
        } catch (RuntimeException unavailable) {
            // 收尾没做成不影响这一轮的恢复结果，下一轮（两分钟后）再来。
            LOG.warn("FOOD cart submission settlement skipped: {}", unavailable.toString());
        }
    }

    private enum Outcome { SKIPPED, COMPLETE, PENDING, FAILED }

    /** 抢租约 → 按原请求向权威方恢复 → 终态才收尾；轮询与已付事件共用这一段。 */
    private Outcome process(Candidate row, LocalDateTime now) {
        LocalDateTime lease = now.plusMinutes(2);
        if (!transaction(() -> claim(row, now, lease))) return Outcome.SKIPPED;
        try {
            if (!recover(row)) return Outcome.PENDING;
            transaction(() -> finish(row, lease));
            return Outcome.COMPLETE;
        } catch (RuntimeException ownerUnavailableOrConflict) {
            // No second key/charge or cancellation inference; another due record can now advance.
            LOG.warn("FOOD {} recovery failed, retried after the lease: {} {}", row.kind(), row.number(),
                    ownerUnavailableOrConflict.toString());
            return Outcome.FAILED;
        }
    }

    private SettlementItemMapper items;

    /** 按门店订单号找结账单（已付事件用）；不装时 {@link #recoverPaid} 什么都不做，轮询照旧兜底。 */
    public DiningTransactionRecoveryServiceImpl withPaidLookup(SettlementItemMapper items) {
        this.items = items;
        return this;
    }

    /**
     * 门店订单已付（{@code SUB_ORDER_PAID}）：立刻恢复覆盖它的结账单，不等下一轮轮询。
     * 与轮询同一租约、同一受理，被别处持有租约或已收尾的跳过；返回收尾的结账单数。
     */
    public int recoverPaid(String entity, String storeOrderNo) {
        if (items == null || entity == null || entity.isBlank() || storeOrderNo == null || storeOrderNo.isBlank())
            return 0;
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Recovery dispatch cannot hold a FOOD transaction");
        }
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        List<Candidate> due =
                sql(() -> {
                    var numbers = items.selectList(
                                    Wrappers.<FnbSettlementItem>lambdaQuery()
                                            .eq(FnbSettlementItem::getTenantNo, "MAIN")
                                            .eq(FnbSettlementItem::getEntityNo, entity)
                                            .eq(FnbSettlementItem::getStoreOrderNo, storeOrderNo))
                            .stream().map(FnbSettlementItem::getSettlementNo).distinct().toList();
                    if (numbers.isEmpty()) return List.of();
                    return settlements.selectList(
                                    Wrappers.<FnbSettlement>lambdaQuery()
                                            .eq(FnbSettlement::getTenantNo, "MAIN")
                                            .eq(FnbSettlement::getEntityNo, entity)
                                            .in(FnbSettlement::getSettlementNo, numbers)
                                            .isNotNull(FnbSettlement::getRequestSnapshot)
                                            .in(FnbSettlement::getStatus, CHECKOUT_PENDING))
                            .stream()
                            .map(row -> new Candidate(Kind.CHECKOUT, row.getId(), row.getEntityNo(),
                                    row.getStoreNo(), row.getSettlementNo(), row.getNextRecoveryAt(),
                                    row.getCreatedAt()))
                            .toList();
                });
        int complete = 0;
        for (Candidate row : due) if (process(row, now) == Outcome.COMPLETE) complete++;
        return complete;
    }

    private List<Candidate> candidates(LocalDateTime now) {
        return sql(
                () -> {
                    List<Candidate> result = new ArrayList<>();
                    batches.selectList(
                                    Wrappers.<FnbOrderBatch>lambdaQuery()
                                            .eq(FnbOrderBatch::getTenantNo, "MAIN")
                                            .isNotNull(FnbOrderBatch::getFrozenRequest)
                                            .in(FnbOrderBatch::getStatus, ORDER_PENDING)
                                            .ne(FnbOrderBatch::getPayMode, "CHANNEL")
                                            .and(
                                                    q ->
                                                            q.isNull(
                                                                            FnbOrderBatch
                                                                                    ::getNextRecoveryAt)
                                                                    .or()
                                                                    .le(
                                                                            FnbOrderBatch
                                                                                    ::getNextRecoveryAt,
                                                                            now))
                                            .last(
                                                    "ORDER BY"
                                                        + " COALESCE(next_recovery_at,created_at),id"
                                                        + " LIMIT 200"))
                            .forEach(
                                    row ->
                                            result.add(
                                                    new Candidate(
                                                            Kind.ORDER,
                                                            row.getId(),
                                                            row.getEntityNo(),
                                                            row.getStoreNo(),
                                                            row.getBatchNo(),
                                                            row.getNextRecoveryAt(),
                                                            row.getCreatedAt())));
                    settlements
                            .selectList(
                                    Wrappers.<FnbSettlement>lambdaQuery()
                                            .eq(FnbSettlement::getTenantNo, "MAIN")
                                            .isNotNull(FnbSettlement::getRequestSnapshot)
                                            .in(FnbSettlement::getStatus, CHECKOUT_PENDING)
                                            .and(
                                                    q ->
                                                            q.isNull(
                                                                            FnbSettlement
                                                                                    ::getNextRecoveryAt)
                                                                    .or()
                                                                    .le(
                                                                            FnbSettlement
                                                                                    ::getNextRecoveryAt,
                                                                            now))
                                            .last(
                                                    "ORDER BY"
                                                        + " COALESCE(next_recovery_at,created_at),id"
                                                        + " LIMIT 200"))
                            .forEach(
                                    row ->
                                            result.add(
                                                    new Candidate(
                                                            Kind.CHECKOUT,
                                                            row.getId(),
                                                            row.getEntityNo(),
                                                            row.getStoreNo(),
                                                            row.getSettlementNo(),
                                                            row.getNextRecoveryAt(),
                                                            row.getCreatedAt())));
                    returns.selectList(
                                    Wrappers.<FnbReturn>lambdaQuery()
                                            .eq(FnbReturn::getTenantNo, "MAIN")
                                            .isNotNull(FnbReturn::getRequestSnapshot)
                                            .notIn(FnbReturn::getStatus, "CLOSED", "REFUNDED")
                                            .and(
                                                    q ->
                                                            q.isNull(FnbReturn::getFinancialStatus)
                                                                    .or()
                                                                    .ne(
                                                                            FnbReturn
                                                                                    ::getFinancialStatus,
                                                                            FnbReturn.NOT_REQUESTED))
                                            .and(
                                                    q ->
                                                            q.isNull(FnbReturn::getNextRecoveryAt)
                                                                    .or()
                                                                    .le(
                                                                            FnbReturn
                                                                                    ::getNextRecoveryAt,
                                                                            now))
                                            .last(
                                                    "ORDER BY"
                                                        + " COALESCE(next_recovery_at,created_at),id"
                                                        + " LIMIT 200"))
                            .forEach(
                                    row ->
                                            result.add(
                                                    new Candidate(
                                                            Kind.RETURN,
                                                            row.getId(),
                                                            row.getEntityNo(),
                                                            row.getStoreNo(),
                                                            row.getReturnNo(),
                                                            row.getNextRecoveryAt(),
                                                            row.getCreatedAt())));
                    return result;
                });
    }

    private boolean claim(Candidate row, LocalDateTime now, LocalDateTime lease) {
        // CAS on the lease value read by the scan; deliberately no version predicate or version
        // step.
        return switch (row.kind()) {
            case ORDER ->
                    orderLease.claim(row.id(), row.entity(), row.store(), row.due(), ORDER_PENDING, now, lease);
            case CHECKOUT ->
                    settlements.update(
                                    null,
                                    Wrappers.<FnbSettlement>lambdaUpdate()
                                            .eq(FnbSettlement::getTenantNo, "MAIN")
                                            .eq(FnbSettlement::getId, row.id())
                                            .eq(FnbSettlement::getEntityNo, row.entity())
                                            .eq(FnbSettlement::getStoreNo, row.store())
                                            .isNull(
                                                    row.due() == null,
                                                    FnbSettlement::getNextRecoveryAt)
                                            .eq(
                                                    row.due() != null,
                                                    FnbSettlement::getNextRecoveryAt,
                                                    row.due())
                                            .in(FnbSettlement::getStatus, CHECKOUT_PENDING)
                                            .and(
                                                    q ->
                                                            q.isNull(
                                                                            FnbSettlement
                                                                                    ::getNextRecoveryAt)
                                                                    .or()
                                                                    .le(
                                                                            FnbSettlement
                                                                                    ::getNextRecoveryAt,
                                                                            now))
                                            .set(FnbSettlement::getNextRecoveryAt, lease))
                            == 1;
            case RETURN ->
                    returns.update(
                                    null,
                                    Wrappers.<FnbReturn>lambdaUpdate()
                                            .eq(FnbReturn::getTenantNo, "MAIN")
                                            .eq(FnbReturn::getId, row.id())
                                            .eq(FnbReturn::getEntityNo, row.entity())
                                            .eq(FnbReturn::getStoreNo, row.store())
                                            .isNull(row.due() == null, FnbReturn::getNextRecoveryAt)
                                            .eq(
                                                    row.due() != null,
                                                    FnbReturn::getNextRecoveryAt,
                                                    row.due())
                                            .notIn(FnbReturn::getStatus, "CLOSED", "REFUNDED")
                                            .and(
                                                    q ->
                                                            q.isNull(FnbReturn::getFinancialStatus)
                                                                    .or()
                                                                    .ne(
                                                                            FnbReturn
                                                                                    ::getFinancialStatus,
                                                                            FnbReturn.NOT_REQUESTED))
                                            .and(
                                                    q ->
                                                            q.isNull(FnbReturn::getNextRecoveryAt)
                                                                    .or()
                                                                    .le(
                                                                            FnbReturn
                                                                                    ::getNextRecoveryAt,
                                                                            now))
                                            .set(FnbReturn::getNextRecoveryAt, lease))
                            == 1;
        };
    }

    private boolean recover(Candidate row) {
        return switch (row.kind()) {
            case ORDER -> {
                String status = FoodStuckOrderServiceImpl.recoverOrder(
                        orders, row.entity(), row.store(), row.number());
                yield status != null && List.of("BOUND", "ACCEPTED", "CANCELLED", "FAILED").contains(status);
            }
            case CHECKOUT -> {
                var result = checkout.recoverOriginal(row.entity(), row.store(), row.number());
                // 订单改造 V2：后付一桌结帐（没有批次）付清或门店订单取消即收尾
                if (result != null && result.batchNo() == null)
                    yield List.of("SETTLED", "CANCELLED").contains(result.status());
                // Settled cash alone cannot accept original full kitchen quantities after a partial
                // refund.
                yield result != null
                        && "ACCEPTED".equals(result.batchStatus())
                        && "SETTLED".equals(result.status());
            }
            case RETURN -> {
                var result = afterSales.recoverOriginal(row.entity(), row.store(), row.number());
                yield result != null && List.of("CLOSED", "REFUNDED").contains(result.status());
            }
        };
    }

    private boolean finish(Candidate row, LocalDateTime lease) {
        // Version can advance during the original owner's local projection; the exact lease fences
        // a later claimant.
        // Retiring the lease is bookkeeping, so it leaves the business version alone.
        return switch (row.kind()) {
            case ORDER -> orderLease.finish(row.id(), row.entity(), row.store(), lease, FINISHED);
            case CHECKOUT ->
                    settlements.update(
                                    null,
                                    Wrappers.<FnbSettlement>lambdaUpdate()
                                            .eq(FnbSettlement::getId, row.id())
                                            .eq(FnbSettlement::getEntityNo, row.entity())
                                            .eq(FnbSettlement::getTenantNo, "MAIN")
                                            .eq(FnbSettlement::getStoreNo, row.store())
                                            .eq(FnbSettlement::getNextRecoveryAt, lease)
                                            .set(FnbSettlement::getNextRecoveryAt, FINISHED))
                            == 1;
            case RETURN ->
                    returns.update(
                                    null,
                                    Wrappers.<FnbReturn>lambdaUpdate()
                                            .eq(FnbReturn::getId, row.id())
                                            .eq(FnbReturn::getEntityNo, row.entity())
                                            .eq(FnbReturn::getTenantNo, "MAIN")
                                            .eq(FnbReturn::getStoreNo, row.store())
                                            .eq(FnbReturn::getNextRecoveryAt, lease)
                                            .set(FnbReturn::getNextRecoveryAt, FINISHED))
                            == 1;
        };
    }

    private <T> T transaction(Supplier<T> action) {
        return sql(() -> write.execute(tx -> action.get()));
    }

    private static <T> T sql(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action);
    }
}

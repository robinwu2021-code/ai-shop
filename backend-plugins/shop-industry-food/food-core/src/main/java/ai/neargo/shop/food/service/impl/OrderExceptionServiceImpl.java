package ai.neargo.shop.food.service.impl;

import static ai.neargo.shop.food.dto.OrderExceptionContracts.AUTO;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.CHECKING;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.CLOSE;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.COOKED;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.HANDLED;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.KITCHEN_OVERDUE;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.OPEN;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.PREORDER_NOT_SENT;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.REFUNDED_ELSEWHERE;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.RETRY;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.RETURN;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.SEND_KITCHEN;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.SHORTAGE_UNREFUNDED;

import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.OrderExceptionContracts.ExceptionVO;
import ai.neargo.shop.food.dto.OrderExceptionContracts.HandleReq;
import ai.neargo.shop.food.dto.OrderExceptionContracts.ItemVO;
import ai.neargo.shop.food.dto.OrderExceptionContracts.ListReq;
import ai.neargo.shop.food.dto.OrderExceptionContracts.UnfinishedVO;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderException;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.entity.FnbSettlementItem;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderExceptionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.policy.OrderedSummary;
import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ApproveReq;
import ai.neargo.shop.food.service.BusinessReturnApprovalService;
import ai.neargo.shop.food.service.BusinessReturnService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.OrderExceptionService;
import ai.neargo.shop.food.service.support.OrderExceptionRecords;
import ai.neargo.shop.food.service.support.OrderExceptionRecords.Detail;
import ai.neargo.shop.food.service.support.ReservationPreorderDispatch;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Ref;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 异常只记事实与处理结果；送厨房、建退菜都交给各自的模块，它们按批次或事件防重，重做一次不会多一份。 */
public class OrderExceptionServiceImpl implements OrderExceptionService {
    private static final Logger LOG = LoggerFactory.getLogger(OrderExceptionServiceImpl.class);
    static final Duration OVERDUE = Duration.ofHours(1);
    /** 发件箱约 72 分钟后不再重投：过了这么久，这张单该来的退款事件都来过了。 */
    private static final Duration REDELIVERY = Duration.ofHours(2);
    /** 更早的不追：上线那天不把历史单全翻出来。 */
    private static final Duration LOOK_BACK = Duration.ofDays(7);

    private static final String REFUNDED_REASON = "整单已在订单中心退款";

    private final OrderExceptionMapper exceptions;
    private final OrderBatchMapper batches;
    private final OrderLineMapper lines;
    private final CoreOrderBindingMapper bindings;
    private final SettlementMapper settlements;
    private final SettlementItemMapper settlementItems;
    private final OrderExceptionRecords records;
    private final Supplier<KitchenTaskService> kitchen;
    private final Supplier<BusinessReturnService> returns;
    private final Clock clock;
    private Supplier<ReservationPreorderDispatch> preorders = () -> null;
    private Supplier<BusinessReturnApprovalService> approvals = () -> null;
    private Supplier<IndustryStoreOrderPort> storeOrders = () -> null;

    public OrderExceptionServiceImpl(OrderExceptionMapper exceptions, OrderBatchMapper batches, OrderLineMapper lines,
            CoreOrderBindingMapper bindings, SettlementMapper settlements, SettlementItemMapper settlementItems,
            OrderExceptionRecords records, Supplier<KitchenTaskService> kitchen,
            Supplier<BusinessReturnService> returns, Clock clock) {
        this.exceptions = exceptions;
        this.batches = batches;
        this.lines = lines;
        this.bindings = bindings;
        this.settlements = settlements;
        this.settlementItems = settlementItems;
        this.records = records;
        this.kitchen = kitchen;
        this.returns = returns;
        this.clock = clock;
    }

    public OrderExceptionServiceImpl withPreorders(Supplier<ReservationPreorderDispatch> preorders) {
        this.preorders = preorders;
        return this;
    }

    /** 装上后，整单已在别处退完的自动停做没开始的菜；没装就一律留给店员。 */
    public OrderExceptionServiceImpl withRefundedStops(Supplier<BusinessReturnApprovalService> approvals,
            Supplier<IndustryStoreOrderPort> storeOrders) {
        this.approvals = approvals;
        this.storeOrders = storeOrders;
        return this;
    }

    private ReservationPreorderDispatch preorders() {
        var dispatch = preorders.get();
        if (dispatch == null) throw conflict();
        return dispatch;
    }

    @Override
    public int recordOverdue(int limit) {
        var now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        int recorded = 0;
        for (var batch : scoped(() -> batches.acceptedWithoutTicket(now.minus(LOOK_BACK), now.minus(OVERDUE), limit))) {
            try {
                if (records.open(batch, KITCHEN_OVERDUE, batch.getBatchNo(),
                        Detail.NONE,
                        () -> ticketMissing(batch.getEntityNo(), batch.getBatchNo()))) recorded++;
            } catch (RuntimeException later) {
                LOG.warn("FOOD overdue batch not recorded: {} {}", batch.getBatchNo(), later.toString());
            }
        }
        return recorded;
    }

    /** 一张门店订单的菜在哪里：先付的、按批次结帐的外带是一个批次，后付的是整张预点单。 */
    private record Place(FnbOrderBatch batch, String checkNo, List<String> batchNos) { }

    /** 不是餐饮记得的单、或没成的单，回空。 */
    private Place place(String entity, String store, String storeOrderNo) {
        var bound = scoped(() -> bindings.selectList(Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                .eq(FnbCoreOrderBinding::getTenantNo, "MAIN")
                .eq(FnbCoreOrderBinding::getEntityNo, entity)
                .eq(FnbCoreOrderBinding::getStoreOrderNo, storeOrderNo)));
        if (!bound.isEmpty()) {
            var batch = batch(entity, store, bound.getFirst().getBatchNo());
            // 没成的单，零售把钱退回去是正常收场
            return batch == null || List.of("CANCELLED", "FAILED").contains(batch.getStatus()) ? null
                    : new Place(batch, null, List.of(batch.getBatchNo()));
        }
        var items = scoped(() -> settledItems(entity, store, storeOrderNo));
        if (items.isEmpty()) {
            LOG.warn("FOOD refund belongs to no known order: {}", storeOrderNo);
            return null;
        }
        // 店员后付外带按批次结的帐：没有预点单，当成那一批
        if (items.getFirst().getCheckNo() == null) {
            var batch = batch(entity, store, items.getFirst().getScopeKey()
                    .substring(DiningPostpayCheckout.BATCH_PREFIX.length()));
            return batch == null ? null : new Place(batch, null, List.of(batch.getBatchNo()));
        }
        // 拆菜、移批进来的批次，退菜记的是它原来的预点单，所以批次也要找
        return new Place(null, items.getFirst().getCheckNo(), items.stream().map(FnbSettlementItem::getScopeKey)
                .filter(Objects::nonNull).map(key -> key.substring(key.lastIndexOf(':') + 1)).distinct().toList());
    }

    @Override
    public void recordRefund(String entity, String store, String storeOrderNo, String refundNo, long refundMinor,
            long refundedTotal, String currency, String refundOrderNo) {
        var place = place(entity, store, storeOrderNo);
        if (place == null) return;
        var refund = Detail.refund(storeOrderNo, refundMinor, refundedTotal, currency, refundOrderNo);
        var known = refunds(entity, store, storeOrderNo, place);
        // 记过的不再认；核对中的由恢复任务认
        var verdict = known.stream().anyMatch(row -> refundNo.equals(row.getSourceNo())) ? Verdict.OWN
                : judge(entity, store, place, refund, known, false);
        var direct = verdict.direct();
        // 之前记的还开着：这一笔可能正好把单退完
        var left = direct != null || known.stream().anyMatch(row -> OPEN.equals(row.getStatus()))
                ? stopIfRefunded(entity, store, storeOrderNo, place) : Left.UNSETTLED;
        boolean stopped = left == Left.NOTHING, opened = false;
        if (direct != null || verdict.checking()) {
            var detail = direct != null ? direct : refund;
            String status = direct == null ? CHECKING : stopped ? HANDLED : OPEN;
            BooleanSupplier still = () -> same(known, refunds(entity, store, storeOrderNo, place));
            if (place.batch() != null) {
                opened = records.open(place.batch(), REFUNDED_ELSEWHERE, refundNo, detail, status, still);
            } else {
                opened = records.openForCheck(entity, store, place.checkNo(), REFUNDED_ELSEWHERE, refundNo, detail,
                        status, still);
            }
        }
        // 还有菜在做：一张单只留最新的一条等店员定
        if (stopped || left == Left.COOKING && direct != null && opened) settle(known);
    }

    /** 整单退完之后这张单还剩什么：没退完或还有停不了的、只剩在做的、都了了。 */
    private enum Left { UNSETTLED, COOKING, NOTHING }

    private void settle(List<FnbOrderException> rows) {
        rows.stream().filter(row -> OPEN.equals(row.getStatus()))
                .forEach(row -> records.finish(row, AUTO, "SYSTEM", null, null, () -> true));
    }

    @Override
    public int stopRefunded(int limit) {
        var byOrder = records.openRefunds(limit).stream().collect(Collectors.groupingBy(row ->
                new Ref(row.getEntityNo(), row.getStoreNo(), records.detail(row).storeOrderNo())));
        int settled = 0;
        for (var order : refunded(byOrder.keySet()).entrySet()) {
            var ref = order.getKey();
            var place = place(ref.entityNo(), ref.storeNo(), ref.storeOrderNo());
            var left = place == null ? Left.UNSETTLED : stop(ref, place, order.getValue());
            if (left == Left.UNSETTLED) continue;
            var rows = byOrder.get(ref);
            settle(left == Left.COOKING ? rows.subList(1, rows.size()) : rows);
            if (left == Left.NOTHING) settled++;
        }
        return settled;
    }

    private Left stopIfRefunded(String entity, String store, String storeOrderNo, Place place) {
        var ref = new Ref(entity, store, storeOrderNo);
        try {
            String currency = refunded(Set.of(ref)).get(ref);
            return currency == null ? Left.UNSETTLED : stop(ref, place, currency);
        } catch (RuntimeException unavailable) {
            LOG.warn("FOOD refunded order cannot be read yet: {} {}", storeOrderNo, unavailable.toString());
            return Left.UNSETTLED;
        }
    }

    /** 零售说已经整单退完的那些，带币种。事件与退款入账不是同一个事务，停菜前以零售现在的状态为准。 */
    private Map<Ref, String> refunded(Set<Ref> orders) {
        var port = storeOrders.get();
        if (port == null || orders.isEmpty()) return Map.of();
        var byNo = orders.stream().collect(Collectors.toMap(Ref::storeOrderNo, Function.identity()));
        return port.list(orders).stream().filter(view -> IndustryStoreOrderPort.View.REFUNDED.equals(view.status()))
                .collect(Collectors.toMap(view -> byNo.get(view.storeOrderNo()), IndustryStoreOrderPort.View::currency));
    }

    /** 这张单上没开始做的都停掉。还有停不了的留给店员，恢复任务再试；已经在做的不替店员停，等它上完或停掉。 */
    private Left stop(Ref order, Place place, String currency) {
        boolean all = true, cooking = false;
        for (String batchNo : place.batchNos()) {
            try {
                if (!stop(order, batchNo, currency)) all = false;
                else if (!returns.get().unfinished(order.entityNo(), order.storeNo(), order.storeOrderNo(), batchNo)
                        .isEmpty()) cooking = true;
            } catch (RuntimeException later) {
                LOG.warn("FOOD refunded batch not stopped yet: {} {}", batchNo, later.toString());
                all = false;
            }
        }
        if (!all) return Left.UNSETTLED;
        // 这批原来没进厨房的，现在也不用送了；缺货没退成的，钱也已经退了
        if (place.batch() != null) {
            var overdue = records.overdue(order.entityNo(), order.storeNo(), place.batch().getBatchNo());
            if (overdue != null) settle(List.of(overdue));
            settle(records.openShortages(order.entityNo(), order.storeNo(), place.batch().getBatchNo()));
        }
        return cooking ? Left.COOKING : Left.NOTHING;
    }

    private boolean stop(Ref order, String batchNo, String currency) {
        while (true) {
            var next = returns.get().stopRefunded(order.entityNo(), order.storeNo(), order.storeOrderNo(), batchNo,
                    currency);
            if (next.returnNo() == null) return !next.waiting();
            approvals.get().approve(order.entityNo(), order.storeNo(), "SYSTEM", next.returnNo(),
                    new ApproveReq(next.version(), REFUNDED_REASON, null), next.returnNo());
        }
    }

    @Override
    public int recheckRefunds(int limit) {
        int concluded = 0;
        for (var row : records.checking(limit)) {
            try {
                if (recheck(row)) concluded++;
                else records.postpone(row);
            } catch (RuntimeException later) {
                LOG.warn("FOOD refund stays unchecked: {} {}", row.getExceptionNo(), later.toString());
                records.postpone(row);
            }
        }
        return concluded;
    }

    @Override
    public int reopenWithdrawn(int limit) {
        var rows = records.turnedToReturn(limit);
        if (rows.isEmpty()) return 0;
        var byReturn = rows.stream().collect(Collectors.toMap(FnbOrderException::getReturnNo, Function.identity()));
        int reopened = 0;
        for (var undone : returns.get().withdrawals(List.copyOf(byReturn.keySet()))) {
            try {
                if (records.reopen(byReturn.get(undone.returnNo()), undone)) reopened++;
            } catch (RuntimeException later) {
                LOG.warn("FOOD exception not reopened: {} {}", undone.returnNo(), later.toString());
            }
        }
        return reopened;
    }

    @Override
    public List<CheckingRefund> undecidedRefunds(String entity, String store) {
        return records.undecided(entity, store).stream().map(row -> {
            var refund = records.detail(row);
            return new CheckingRefund(row.getExceptionNo(), refund.storeOrderNo(), refund.refundMinor(),
                    refund.currency(), at(row.getCreatedAt()));
        }).toList();
    }

    private boolean recheck(FnbOrderException row) {
        String entity = row.getEntityNo(), store = row.getStoreNo();
        var refund = records.detail(row);
        var place = place(entity, store, refund.storeOrderNo());
        if (place == null) return records.concluded(row, null, false, () -> true);
        var all = refunds(entity, store, refund.storeOrderNo(), place);
        var others = all.stream().filter(other -> !other.getId().equals(row.getId())).toList();
        boolean waited = row.getCreatedAt().isBefore(
                LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).minus(REDELIVERY));
        var verdict = judge(entity, store, place, refund, others, waited);
        if (verdict.checking()) return false;
        var left = verdict.direct() == null ? Left.UNSETTLED
                : stopIfRefunded(entity, store, refund.storeOrderNo(), place);
        boolean stopped = left == Left.NOTHING;
        if (!records.concluded(row, verdict.direct(), stopped,
                () -> same(all, refunds(entity, store, refund.storeOrderNo(), place)))) return false;
        if (left != Left.UNSETTLED) settle(others);
        return true;
    }

    /** {@code direct} 为空又不在核对，就是退菜自己的，或已经记过。 */
    private record Verdict(boolean checking, Detail direct) {
        static final Verdict LATER = new Verdict(true, null);
        static final Verdict OWN = new Verdict(false, null);
    }

    /**
     * 这笔退款是不是直接退的。事件带着零售的退款单号就按单号认，没带的按金额：每个事件正好是一笔退款：金额和退菜的哪一笔都不同，就一定是直接退的；
     * 相同的看累计金额，多出来的才是直接退的，但说不清是其中哪一笔，不写退款单号。
     *
     * @param others 这张单另外记过的
     * @param waited 该来的事件都来过了，对不齐也要给结论
     */
    private Verdict judge(String entity, String store, Place place, Detail refund, List<FnbOrderException> others,
            boolean waited) {
        long total = refund.refundedTotal(), amount = refund.refundMinor(), recorded = 0, sameAmount = 1;
        for (var row : others) {
            var other = records.detail(row);
            if (CHECKING.equals(row.getStatus())) {
                total = Math.max(total, other.refundedTotal());
                if (other.refundMinor() == amount) sameAmount++;
                continue;
            }
            recorded = Math.addExact(recorded, other.refundMinor());
            if (other.explainedTotal() != null && other.explainedTotal() >= refund.refundedTotal()) return Verdict.OWN;
        }
        BusinessReturnService.OwnRefunds own;
        try {
            own = returns.get().ownRefunds(entity, store, refund.storeOrderNo(), place.batchNos(), place.checkNo());
        } catch (RuntimeException unavailable) {
            LOG.warn("FOOD refund cannot be checked yet: {} {}", refund.storeOrderNo(), unavailable.toString());
            return Verdict.LATER;
        }
        if (refund.refundOrderNo() != null && own.refundNos().contains(refund.refundOrderNo())) return Verdict.OWN;
        // 有单号而不是自己的，就是直接退的；自己有一笔还没拿到单号时说不准
        if (refund.refundOrderNo() != null && !own.unknown()) return new Verdict(false, refund);
        if (own.unknown() || own.processing().contains(amount)) return Verdict.LATER;
        if (!own.done().contains(amount)) return new Verdict(false, refund);
        long left = total - recorded - own.done().stream().mapToLong(Long::longValue).sum();
        if (left <= 0) return Verdict.OWN;
        if (left % amount == 0 && left / amount <= sameAmount)
            return new Verdict(false, refund.unclear(amount, left == amount ? total : 0));
        // 多出来的钱另有事件没到
        return waited ? new Verdict(false, refund.unclear(left, total)) : Verdict.LATER;
    }

    private List<FnbOrderException> refunds(String entity, String store, String storeOrderNo, Place place) {
        return records.refunds(entity, store, storeOrderNo,
                place.batch() == null ? null : place.batch().getBatchNo(), place.checkNo());
    }

    /** 认的时候没有锁：落库前再看一次，别的事件刚记过就重来。 */
    private static boolean same(List<FnbOrderException> before, List<FnbOrderException> now) {
        Function<List<FnbOrderException>, List<String>> seen = rows -> rows.stream()
                .map(row -> row.getId() + ":" + CHECKING.equals(row.getStatus())).toList();
        if (!seen.apply(before).equals(seen.apply(now))) throw conflict();
        return true;
    }

    private List<FnbSettlementItem> settledItems(String entity, String store, String storeOrderNo) {
        var settlement = settlements.selectOne(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getEntityNo, entity)
                .eq(FnbSettlement::getStoreNo, store)
                .eq(FnbSettlement::getCoreCashierRef, storeOrderNo)
                .orderByDesc(FnbSettlement::getId).last("LIMIT 1"));
        if (settlement == null) return List.of();
        return settlementItems.selectList(Wrappers.<FnbSettlementItem>lambdaQuery()
                        .eq(FnbSettlementItem::getEntityNo, entity)
                        .eq(FnbSettlementItem::getSettlementNo, settlement.getSettlementNo())).stream()
                .filter(item -> item.getCheckNo() != null || item.getScopeKey() != null
                        && item.getScopeKey().startsWith(DiningPostpayCheckout.BATCH_PREFIX)).toList();
    }

    @Override
    public PageData<ExceptionVO> list(String entity, String store, ListReq request) {
        int page = request.page() == null ? 1 : request.page();
        int size = request.size() == null ? 20 : request.size();
        boolean open = !HANDLED.equals(request.status());
        if (open) settleResolved(entity, store);
        var found = scoped(() -> exceptions.selectPage(new Page<FnbOrderException>(page, size),
                Wrappers.<FnbOrderException>lambdaQuery()
                        .eq(FnbOrderException::getEntityNo, entity)
                        .eq(FnbOrderException::getStoreNo, store)
                        .eq(request.batchNo() != null, FnbOrderException::getBatchNo, request.batchNo())
                        .eq(FnbOrderException::getStatus, open ? OPEN : HANDLED)
                        .orderByDesc(FnbOrderException::getId)));
        var refunds = open ? refundsNow(found.getRecords()) : Map.<Long, RefundNow>of();
        return PageData.of(scoped(() -> found.getRecords().stream().map(row -> view(row, refunds.get(row.getId())))
                .toList()), found.getTotal(), page, size);
    }

    /** 直接退款的那张单现在怎样：整单退完没有、还有哪些菜没了。 */
    private record RefundNow(boolean full, List<UnfinishedVO> unfinished) { }

    private Map<Long, RefundNow> refundsNow(List<FnbOrderException> rows) {
        var result = new HashMap<Long, RefundNow>();
        var direct = rows.stream().filter(row -> REFUNDED_ELSEWHERE.equals(row.getKind())).toList();
        if (direct.isEmpty()) return result;
        try {
            Function<FnbOrderException, Ref> order = row ->
                    new Ref(row.getEntityNo(), row.getStoreNo(), records.detail(row).storeOrderNo());
            var full = refunded(direct.stream().map(order).collect(Collectors.toSet())).keySet();
            for (var row : direct) {
                var ref = order.apply(row);
                result.put(row.getId(), new RefundNow(full.contains(ref),
                        full.contains(ref) ? unfinished(ref) : List.of()));
            }
        } catch (RuntimeException unavailable) {
            LOG.warn("FOOD refunded orders cannot be read for the list: {}", unavailable.toString());
        }
        return result;
    }

    private List<UnfinishedVO> unfinished(Ref order) {
        var place = place(order.entityNo(), order.storeNo(), order.storeOrderNo());
        if (place == null) return List.of();
        var result = new ArrayList<UnfinishedVO>();
        for (String batchNo : place.batchNos()) {
            var left = returns.get().unfinished(order.entityNo(), order.storeNo(), order.storeOrderNo(), batchNo);
            if (left.isEmpty()) continue;
            var titles = OrderedSummary.titles(batch(order.entityNo(), order.storeNo(), batchNo).getFrozenRequest());
            var dishes = scoped(() -> lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                    .eq(FnbOrderLine::getEntityNo, order.entityNo())
                    .eq(FnbOrderLine::getBatchNo, batchNo))).stream()
                    .collect(Collectors.toMap(FnbOrderLine::getFoodLineNo, Function.identity()));
            for (var task : left)
                result.add(new UnfinishedVO(batchNo, task.taskNo(), task.version(), task.foodLineNo(),
                        titles.get(dishes.get(task.foodLineNo()).getSourceLineRef()), task.qty(), task.startedQty()));
        }
        return result;
    }

    @Override
    public ExceptionVO handle(String entity, String store, String actor, HandleReq request) {
        String action = request.action();
        String reason = request.reason() == null || request.reason().isBlank() ? null : request.reason().trim();
        if (CLOSE.equals(action) && reason == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        var row = row(entity, store, request.exceptionNo());
        if (HANDLED.equals(row.getStatus())) {
            if (action.equals(row.getResolution())) return scoped(() -> view(row));
            throw conflict();
        }
        if (!request.version().equals(row.getVersion())) throw conflict();
        if (!actions(row, batch(row)).contains(action)) throw conflict();
        String returnNo = null;
        switch (action) {
            case SEND_KITCHEN -> {
                if (!records.letCook(row, () -> notTurned(row))) throw conflict();
                var ticket = kitchen.get().accepted(entity, store, row.getBatchNo(), row.getExceptionNo());
                if (ticket.ticketNo() == null) throw conflict();
            }
            case RETURN -> returnNo = returns.get().returnUncooked(entity, store, actor, row.getBatchNo(),
                    row.getExceptionNo(), reason == null ? "没有送到厨房" : reason);
            case RETRY -> {
                if (PREORDER_NOT_SENT.equals(row.getKind())) preorders().retry(entity, store, row.getSourceNo());
                else returns.get().retryShortage(records.detail(row).fact());
            }
            case CLOSE -> {
                if (PREORDER_NOT_SENT.equals(row.getKind())) preorders().abandon(entity, store, actor, row.getSourceNo());
            }
            default -> { }
        }
        String turned = returnNo;
        // 锁里再看一次。说「已用别的方式送厨」的：刚建了出品单的会做两份，已经转了退菜的会又退又做；
        // 转退菜的：那张退菜可能刚被撤回
        boolean done = records.finish(row, action, actor, reason, returnNo, () -> switch (action) {
            case COOKED -> ticketMissing(entity, row.getBatchNo()) && notTurned(row);
            case RETURN -> turned == null
                    || turned.equals(returns.get().uncookedReturn(entity, store, row.getExceptionNo()));
            default -> true;
        });
        var after = row(entity, store, request.exceptionNo());
        if (!done && !action.equals(after.getResolution())) throw conflict();
        return scoped(() -> view(after));
    }

    /** 已经在别处解决的（受理事件后来送到了、店员自己退了菜）不再要人处理。 */
    private void settleResolved(String entity, String store) {
        var open = scoped(() -> exceptions.selectList(Wrappers.<FnbOrderException>lambdaQuery()
                .eq(FnbOrderException::getEntityNo, entity)
                .eq(FnbOrderException::getStoreNo, store)
                .eq(FnbOrderException::getStatus, OPEN)
                .orderByAsc(FnbOrderException::getId)
                .last("LIMIT 100")));
        for (var row : open) {
            try {
                if (resolved(row)) records.finish(row, AUTO, "SYSTEM", null, null, () -> true);
            } catch (RuntimeException undecided) {
                LOG.debug("FOOD order exception stays open: {} {}", row.getExceptionNo(), undecided.toString());
            }
        }
    }

    private boolean resolved(FnbOrderException row) {
        if (REFUNDED_ELSEWHERE.equals(row.getKind())) return false;
        if (PREORDER_NOT_SENT.equals(row.getKind()))
            return preorders().settled(row.getEntityNo(), row.getStoreNo(), row.getSourceNo());
        if (SHORTAGE_UNREFUNDED.equals(row.getKind()))
            return returns.get().shortageSettled(records.detail(row).fact());
        var batch = batch(row);
        return batch == null || !"ACCEPTED".equals(batch.getStatus())
                || !ticketMissing(row.getEntityNo(), row.getBatchNo());
    }

    /** 没有转成的退菜，或都撤回、驳回了。 */
    private boolean notTurned(FnbOrderException row) {
        return returns.get().uncookedReturn(row.getEntityNo(), row.getStoreNo(), row.getExceptionNo()) == null;
    }

    private boolean ticketMissing(String entity, String batchNo) {
        return kitchen.get().withoutMakeTicket(entity, List.of(batchNo)).contains(batchNo);
    }

    private static List<String> actions(FnbOrderException row, FnbOrderBatch batch) {
        if (!OPEN.equals(row.getStatus())) return List.of();
        // 钱已经退了，这里不能再退一次：要停做就到厨房停，然后结束
        if (REFUNDED_ELSEWHERE.equals(row.getKind())) return List.of(CLOSE);
        if (List.of(SHORTAGE_UNREFUNDED, PREORDER_NOT_SENT).contains(row.getKind())) return List.of(RETRY, CLOSE);
        // 外卖平台的退款由平台发起，这里不能转退菜
        return batch != null && List.of("PREPAY", "POSTPAY").contains(String.valueOf(batch.getPayMode()))
                ? List.of(SEND_KITCHEN, COOKED, RETURN) : List.of(SEND_KITCHEN, COOKED);
    }

    private ExceptionVO view(FnbOrderException row) {
        return view(row, null);
    }

    private ExceptionVO view(FnbOrderException row, RefundNow refund) {
        var detail = records.detail(row);
        var batch = batch(row);
        var titles = batch == null ? null : OrderedSummary.titles(batch.getFrozenRequest());
        List<ItemVO> items = row.getBatchNo() == null ? List.of() : lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                        .eq(FnbOrderLine::getEntityNo, row.getEntityNo())
                        .eq(FnbOrderLine::getBatchNo, row.getBatchNo())
                        .eq(detail.foodLineNo() != null, FnbOrderLine::getFoodLineNo, detail.foodLineNo())
                        .orderByAsc(FnbOrderLine::getFoodLineNo)).stream()
                .map(line -> new ItemVO(line.getFoodLineNo(), line.getSkuNo(),
                        titles == null ? null : titles.get(line.getSourceLineRef()),
                        detail.qty() == null ? line.getQty() : detail.qty())).toList();
        var occurred = KITCHEN_OVERDUE.equals(row.getKind()) && batch != null && batch.getAcceptedAt() != null
                ? batch.getAcceptedAt() : row.getCreatedAt();
        return new ExceptionVO(row.getExceptionNo(), row.getVersion(), row.getKind(), row.getStatus(),
                row.getBatchNo(), row.getCheckNo(), row.getTableNo(), at(occurred), items, detail.refusal(),
                actions(row, batch), row.getResolution(), row.getHandledBy(), at(row.getHandledAt()),
                row.getHandledReason(), row.getReturnNo(),
                REFUNDED_ELSEWHERE.equals(row.getKind()) && detail.explainedTotal() == null ? row.getSourceNo() : null,
                detail.refundMinor(),
                detail.currency(), refund == null ? null : refund.full(),
                refund == null ? List.of() : refund.unfinished());
    }

    private static Instant at(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC);
    }

    private FnbOrderException row(String entity, String store, String number) {
        var row = scoped(() -> exceptions.selectOne(Wrappers.<FnbOrderException>lambdaQuery()
                .eq(FnbOrderException::getEntityNo, entity)
                .eq(FnbOrderException::getStoreNo, store)
                .eq(FnbOrderException::getExceptionNo, number)));
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return row;
    }

    private FnbOrderBatch batch(FnbOrderException row) {
        return row.getBatchNo() == null ? null : batch(row.getEntityNo(), row.getStoreNo(), row.getBatchNo());
    }

    private FnbOrderBatch batch(String entity, String store, String batchNo) {
        return scoped(() -> batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .eq(FnbOrderBatch::getBatchNo, batchNo)));
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }

    private static <T> T scoped(Supplier<T> work) {
        return DataScopeContext.executeWithoutScope(work);
    }
}

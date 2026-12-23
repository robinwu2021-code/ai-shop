package ai.neargo.shop.food.service.impl;

import static ai.neargo.shop.food.dto.OrderExceptionContracts.AUTO;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.CLOSE;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.COOKED;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.HANDLED;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.KITCHEN_OVERDUE;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.OPEN;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.REFUNDED_ELSEWHERE;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.RETRY;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.RETURN;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.SEND_KITCHEN;
import static ai.neargo.shop.food.dto.OrderExceptionContracts.SHORTAGE_UNREFUNDED;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.OrderExceptionContracts.ExceptionVO;
import ai.neargo.shop.food.dto.OrderExceptionContracts.HandleReq;
import ai.neargo.shop.food.dto.OrderExceptionContracts.ItemVO;
import ai.neargo.shop.food.dto.OrderExceptionContracts.ListReq;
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
import ai.neargo.shop.food.service.BusinessReturnService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.OrderExceptionService;
import ai.neargo.shop.food.service.support.OrderExceptionRecords;
import ai.neargo.shop.food.service.support.OrderExceptionRecords.Detail;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 异常只记事实与处理结果；送厨房、建退菜都交给各自的模块，它们按批次或事件防重，重做一次不会多一份。 */
public class OrderExceptionServiceImpl implements OrderExceptionService {
    private static final Logger LOG = LoggerFactory.getLogger(OrderExceptionServiceImpl.class);
    static final Duration OVERDUE = Duration.ofHours(1);
    /** 更早的不追：上线那天不把历史单全翻出来。 */
    private static final Duration LOOK_BACK = Duration.ofDays(7);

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

    @Override
    public void recordRefund(String entity, String store, String storeOrderNo, String refundNo, long refundedTotal,
            String currency) {
        var bound = scoped(() -> bindings.selectList(Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                .eq(FnbCoreOrderBinding::getTenantNo, "MAIN")
                .eq(FnbCoreOrderBinding::getEntityNo, entity)
                .eq(FnbCoreOrderBinding::getStoreOrderNo, storeOrderNo)));
        if (!bound.isEmpty()) {
            var batch = batch(entity, store, bound.getFirst().getBatchNo());
            // 没成的单，零售把钱退回去是正常收场
            if (batch == null || List.of("CANCELLED", "FAILED").contains(batch.getStatus())) return;
            long direct = direct(entity, store, storeOrderNo, List.of(batch.getBatchNo()), null, refundedTotal);
            if (direct > 0) records.open(batch, REFUNDED_ELSEWHERE, refundNo,
                    Detail.refund(storeOrderNo, direct, currency), () -> true);
            return;
        }
        var items = scoped(() -> settledItems(entity, store, storeOrderNo));
        if (items.isEmpty()) {
            LOG.warn("FOOD refund {} belongs to no known order: {}", refundNo, storeOrderNo);
            return;
        }
        String checkNo = items.getFirst().getCheckNo();
        // 拆菜、移批进来的批次，退菜记的是它原来的预点单，所以批次也要找
        var batchNos = items.stream().map(FnbSettlementItem::getScopeKey).filter(Objects::nonNull)
                .map(key -> key.substring(key.lastIndexOf(':') + 1)).distinct().toList();
        long direct = direct(entity, store, storeOrderNo, batchNos, checkNo, refundedTotal);
        if (direct > 0) records.openForCheck(entity, store, checkNo, REFUNDED_ELSEWHERE, refundNo,
                Detail.refund(storeOrderNo, direct, currency));
    }

    /** 累计已退里，既不是餐饮发起、也还没记过异常的那部分。事件先后颠倒时少算的，下一笔事件会补上。 */
    private long direct(String entity, String store, String storeOrderNo, List<String> batchNos, String checkNo,
            long refundedTotal) {
        long started = returns.get().refundsStarted(entity, store, storeOrderNo, batchNos, checkNo);
        return refundedTotal - started - records.refundsRecorded(entity, store, storeOrderNo,
                checkNo == null ? batchNos.getFirst() : null, checkNo);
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
                .filter(item -> item.getCheckNo() != null).toList();
    }

    @Override
    public PageData<ExceptionVO> list(String entity, String store, ListReq request) {
        int page = request.page() == null ? 1 : request.page();
        int size = request.size() == null ? 20 : request.size();
        boolean open = !HANDLED.equals(request.status());
        if (open) settleResolved(entity, store);
        return scoped(() -> {
            var found = exceptions.selectPage(new Page<FnbOrderException>(page, size),
                    Wrappers.<FnbOrderException>lambdaQuery()
                            .eq(FnbOrderException::getEntityNo, entity)
                            .eq(FnbOrderException::getStoreNo, store)
                            .eq(request.batchNo() != null, FnbOrderException::getBatchNo, request.batchNo())
                            .eq(FnbOrderException::getStatus, open ? OPEN : HANDLED)
                            .orderByDesc(FnbOrderException::getId));
            return PageData.of(found.getRecords().stream().map(this::view).toList(), found.getTotal(), page, size);
        });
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
                var ticket = kitchen.get().accepted(entity, store, row.getBatchNo(), row.getExceptionNo());
                if (ticket.ticketNo() == null) throw conflict();
            }
            case RETURN -> returnNo = returns.get().returnUncooked(entity, store, actor, row.getBatchNo(),
                    row.getExceptionNo(), reason == null ? "没有送到厨房" : reason);
            case RETRY -> returns.get().retryShortage(records.detail(row).fact());
            default -> { }
        }
        // 说「已用别的方式送厨」的，锁里再看一次：刚建了出品单的会做两份
        boolean done = records.finish(row, action, actor, reason, returnNo,
                () -> !COOKED.equals(action) || ticketMissing(entity, row.getBatchNo()));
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
        if (SHORTAGE_UNREFUNDED.equals(row.getKind()))
            return returns.get().shortageSettled(records.detail(row).fact());
        var batch = batch(row);
        return batch == null || !"ACCEPTED".equals(batch.getStatus())
                || !ticketMissing(row.getEntityNo(), row.getBatchNo());
    }

    private boolean ticketMissing(String entity, String batchNo) {
        return kitchen.get().withoutMakeTicket(entity, List.of(batchNo)).contains(batchNo);
    }

    private static List<String> actions(FnbOrderException row, FnbOrderBatch batch) {
        if (HANDLED.equals(row.getStatus())) return List.of();
        // 钱已经退了，这里不能再退一次：要停做就到厨房停，然后结束
        if (REFUNDED_ELSEWHERE.equals(row.getKind())) return List.of(CLOSE);
        if (SHORTAGE_UNREFUNDED.equals(row.getKind())) return List.of(RETRY, CLOSE);
        // 外卖平台的退款由平台发起，这里不能转退菜
        return batch != null && List.of("PREPAY", "POSTPAY").contains(String.valueOf(batch.getPayMode()))
                ? List.of(SEND_KITCHEN, COOKED, RETURN) : List.of(SEND_KITCHEN, COOKED);
    }

    private ExceptionVO view(FnbOrderException row) {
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
                REFUNDED_ELSEWHERE.equals(row.getKind()) ? row.getSourceNo() : null, detail.refundMinor(),
                detail.currency());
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

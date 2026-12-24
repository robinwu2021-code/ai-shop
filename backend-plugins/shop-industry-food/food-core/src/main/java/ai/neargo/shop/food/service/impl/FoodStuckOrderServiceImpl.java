package ai.neargo.shop.food.service.impl;

import static ai.neargo.shop.food.dto.FoodStuckContracts.CHECKOUT;
import static ai.neargo.shop.food.dto.FoodStuckContracts.ORDER_BATCH;
import static ai.neargo.shop.food.dto.FoodStuckContracts.ORDER_EXCEPTION;
import static ai.neargo.shop.food.dto.FoodStuckContracts.RETURN;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.FoodStuckContracts.StuckVO;
import ai.neargo.shop.food.dto.OrderExceptionContracts;
import ai.neargo.shop.food.dto.OrderExceptionContracts.ExceptionVO;
import ai.neargo.shop.food.dto.OrderExceptionContracts.HandleReq;
import ai.neargo.shop.food.dto.OrderExceptionContracts.ListReq;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.service.DiningCheckoutService;
import ai.neargo.shop.food.service.DiningOrderService;
import ai.neargo.shop.food.service.DiningReturnService;
import ai.neargo.shop.food.service.FoodStuckOrderService;
import ai.neargo.shop.food.service.OrderExceptionService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** 只读各模块的表；重试、结束都调各模块原来的恢复，由它们自己核对和落账。 */
public class FoodStuckOrderServiceImpl implements FoodStuckOrderService {
    /** 建了这么久还没定的才算卡住，正常在走的不列。 */
    static final Duration STUCK = Duration.ofMinutes(10);
    private static final List<String> BOTH = List.of("RETRY", "CLOSE");
    private static final List<String> RETRY_ONLY = List.of("RETRY");

    private final OrderBatchMapper batches;
    private final SettlementMapper settlements;
    private final ReturnMapper returns;
    private final DiningOrderService orders;
    private final DiningCheckoutService checkout;
    private final DiningReturnService afterSales;
    private final OrderExceptionService exceptions;
    private final Clock clock;

    public FoodStuckOrderServiceImpl(OrderBatchMapper batches, SettlementMapper settlements, ReturnMapper returns,
            DiningOrderService orders, DiningCheckoutService checkout, DiningReturnService afterSales,
            OrderExceptionService exceptions, Clock clock) {
        this.batches = batches;
        this.settlements = settlements;
        this.returns = returns;
        this.orders = orders;
        this.checkout = checkout;
        this.afterSales = afterSales;
        this.exceptions = exceptions;
        this.clock = clock;
    }

    @Override
    public List<StuckVO> pending(String entity, String store) {
        var before = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).minus(STUCK);
        var result = new ArrayList<StuckVO>();
        scoped(() -> batches.selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .isNotNull(FnbOrderBatch::getFrozenRequest)
                .in(FnbOrderBatch::getStatus, DiningTransactionRecoveryServiceImpl.ORDER_PENDING)
                .ne(FnbOrderBatch::getPayMode, "CHANNEL")
                .lt(FnbOrderBatch::getCreatedAt, before)
                .orderByAsc(FnbOrderBatch::getId).last("LIMIT 100")))
                .forEach(row -> result.add(new StuckVO(ORDER_BATCH, row.getBatchNo(), row.getStatus(),
                        at(row.getCreatedAt()), BOTH)));
        scoped(() -> settlements.selectList(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getEntityNo, entity)
                .eq(FnbSettlement::getStoreNo, store)
                .isNotNull(FnbSettlement::getRequestSnapshot)
                .in(FnbSettlement::getStatus, DiningTransactionRecoveryServiceImpl.CHECKOUT_PENDING)
                .and(q -> q.isNull(FnbSettlement::getNextRecoveryAt).or()
                        .lt(FnbSettlement::getNextRecoveryAt, DiningTransactionRecoveryServiceImpl.FINISHED))
                .lt(FnbSettlement::getCreatedAt, before)
                .orderByAsc(FnbSettlement::getId).last("LIMIT 100")))
                .forEach(row -> result.add(new StuckVO(CHECKOUT, row.getSettlementNo(), row.getStatus(),
                        at(row.getCreatedAt()), RETRY_ONLY)));
        scoped(() -> returns.selectList(Wrappers.<FnbReturn>lambdaQuery()
                .eq(FnbReturn::getEntityNo, entity)
                .eq(FnbReturn::getStoreNo, store)
                .isNotNull(FnbReturn::getRequestSnapshot)
                .notIn(FnbReturn::getStatus, "CLOSED", "REFUNDED")
                .and(q -> q.isNull(FnbReturn::getFinancialStatus).or()
                        .ne(FnbReturn::getFinancialStatus, FnbReturn.NOT_REQUESTED))
                .lt(FnbReturn::getCreatedAt, before)
                .orderByAsc(FnbReturn::getId).last("LIMIT 100")))
                .forEach(row -> result.add(new StuckVO(RETURN, row.getReturnNo(), row.getStatus(),
                        at(row.getCreatedAt()), RETRY_ONLY)));
        exceptions.list(entity, store, new ListReq(null, null, 1, 100)).records()
                .forEach(row -> result.add(new StuckVO(ORDER_EXCEPTION, row.exceptionNo(), row.kind(),
                        row.occurredAt(), supportActions(row))));
        // 钱是谁退的还没分清，不能由人结束
        exceptions.undecidedRefunds(entity, store).forEach(row -> result.add(new StuckVO(ORDER_EXCEPTION,
                row.exceptionNo(), OrderExceptionContracts.CHECKING, row.createdAt(), List.of(), row.storeOrderNo(),
                row.refundMinor(), row.currency())));
        return result;
    }

    @Override
    public StuckVO retry(String entity, String store, String actor, String kind, String sourceNo) {
        return switch (kind) {
            case ORDER_BATCH -> done(kind, sourceNo, recoverOrder(orders, entity, store, sourceNo));
            case CHECKOUT -> done(kind, sourceNo, checkout.recoverOriginal(entity, store, sourceNo).status());
            case RETURN -> done(kind, sourceNo, afterSales.recoverOriginal(entity, store, sourceNo).status());
            case ORDER_EXCEPTION -> {
                var row = exception(entity, store, sourceNo);
                // 没有可重试的（在别处退了款），由异常那边回冲突
                String action = row.actions().contains(OrderExceptionContracts.SEND_KITCHEN)
                        ? OrderExceptionContracts.SEND_KITCHEN : OrderExceptionContracts.RETRY;
                yield done(kind, sourceNo, exceptions.handle(entity, store, actor,
                        new HandleReq(sourceNo, row.version(), action, null)).status());
            }
            default -> throw BizException.of(ErrorCode.BAD_REQUEST);
        };
    }

    @Override
    public StuckVO close(String entity, String store, String actor, String kind, String sourceNo, String reason) {
        return switch (kind) {
            case ORDER_BATCH -> {
                if (!orders.settleRejected(entity, store, sourceNo)) throw BizException.of(ErrorCode.CONFLICT);
                yield done(kind, sourceNo, "FAILED");
            }
            // 钱收没收、退没退还不知道，结束了就没人再查
            case CHECKOUT, RETURN -> throw BizException.of(ErrorCode.CONFLICT);
            case ORDER_EXCEPTION -> done(kind, sourceNo, exceptions.handle(entity, store, actor,
                    new HandleReq(sourceNo, exception(entity, store, sourceNo).version(),
                            OrderExceptionContracts.CLOSE, reason)).status());
            default -> throw BizException.of(ErrorCode.BAD_REQUEST);
        };
    }

    /** 按原请求补查一次下单结果；零售从来没有这张单的，标失败。回批次现在的状态。 */
    static String recoverOrder(DiningOrderService orders, String entity, String store, String batchNo) {
        try {
            var result = orders.recoverOriginal(entity, store, batchNo);
            return result == null ? null : result.status();
        } catch (BizException absent) {
            if (absent.errorCode() != ErrorCode.NOT_FOUND || !orders.settleRejected(entity, store, batchNo))
                throw absent;
            return "FAILED";
        }
    }

    private ExceptionVO exception(String entity, String store, String number) {
        return exceptions.list(entity, store, new ListReq(null, null, 1, 100)).records().stream()
                .filter(row -> number.equals(row.exceptionNo())).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
    }

    /** 菜有没有用别的方式送厨只有店员知道：没进厨房的平台只能补送，不能结束。 */
    private static List<String> supportActions(ExceptionVO row) {
        return switch (row.kind()) {
            case OrderExceptionContracts.KITCHEN_OVERDUE -> RETRY_ONLY;
            case OrderExceptionContracts.SHORTAGE_UNREFUNDED, OrderExceptionContracts.PREORDER_NOT_SENT -> BOTH;
            default -> List.of("CLOSE");
        };
    }

    private static StuckVO done(String kind, String sourceNo, String status) {
        return new StuckVO(kind, sourceNo, status, null, List.of());
    }

    private static Instant at(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC);
    }

    private static <T> T scoped(Supplier<T> work) {
        return DataScopeContext.executeWithoutScope(work);
    }
}

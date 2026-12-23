package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ShortageFact;
import ai.neargo.shop.food.dto.OrderExceptionContracts;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderException;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderExceptionMapper;
import ai.neargo.shop.food.policy.OrderedSummary;
import ai.neargo.shop.food.spi.FoodOrderExceptionChanged;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 点单异常的存取（TDD-餐饮异常处理与补做收尾 §2.1）。
 *
 * <p>有批次的，记录与处理都先锁批次，和厨房受理、退菜排同一条队：处理结果一提交，后到的受理事件或重投的停做事件就能看见。
 */
public class OrderExceptionRecords {
    /** 这两种处理之后不再送厨房：菜退掉了，或者已经用别的方式送进厨房。 */
    private static final Set<String> NOT_COOKING =
            Set.of(OrderExceptionContracts.RETURN, OrderExceptionContracts.COOKED);

    private final OrderExceptionMapper exceptions;
    private final OutboxPublisher publisher;
    private final ObjectMapper json;
    private final Clock clock;
    private final OrderBatchLock lock;
    private final TransactionTemplate tx;

    /** @param manager 行业库的事务管理器 */
    public OrderExceptionRecords(OrderExceptionMapper exceptions, OrderBatchMapper batches, OutboxPublisher publisher,
            ObjectMapper json, Clock clock, PlatformTransactionManager manager) {
        this.exceptions = exceptions;
        this.publisher = publisher;
        this.json = json;
        this.clock = clock;
        lock = new OrderBatchLock(batches, manager);
        tx = new TransactionTemplate(manager);
    }

    /** 缺货的带停做的那一行、事件原文和退不了的原因；直接退款的带金额。 */
    public record Detail(String foodLineNo, BigDecimal qty, String refusal, ShortageFact fact, Long refundMinor,
            String currency, String storeOrderNo) {
        public static final Detail NONE = new Detail(null, null, null, null, null, null, null);

        public static Detail shortage(ShortageFact fact, String foodLineNo, String refusal) {
            return new Detail(foodLineNo, fact.qty(), refusal, fact, null, null, null);
        }

        public static Detail refund(String storeOrderNo, long refundMinor, String currency) {
            return new Detail(null, null, null, null, refundMinor, currency, storeOrderNo);
        }
    }

    public Detail detail(FnbOrderException row) {
        return json.readValue(row.getDetailJson(), Detail.class);
    }

    /** 某个批次的异常。{@code still} 在批次锁里再确认一次。同一来源已经记过就什么都不做。 */
    public boolean open(FnbOrderBatch batch, String kind, String source, Detail detail, BooleanSupplier still) {
        var row = new FnbOrderException();
        row.setEntityNo(batch.getEntityNo());
        row.setStoreNo(batch.getStoreNo());
        row.setBatchNo(batch.getBatchNo());
        row.setCheckNo(batch.getCheckNo());
        row.setTableNo(batch.getTableNo() != null ? batch.getTableNo()
                : OrderedSummary.read(batch.getFrozenRequest()).tableNo());
        return open(row, kind, source, detail, still);
    }

    /** 说不出是哪一批的：后付整张结账单被退款。 */
    public boolean openForCheck(String entity, String store, String checkNo, String kind, String source,
            Detail detail) {
        var row = new FnbOrderException();
        row.setEntityNo(entity);
        row.setStoreNo(store);
        row.setCheckNo(checkNo);
        return open(row, kind, source, detail, () -> true);
    }

    private boolean open(FnbOrderException row, String kind, String source, Detail detail, BooleanSupplier still) {
        try {
            return hold(row, () -> {
                if (find(row.getEntityNo(), row.getStoreNo(), kind, source) != null || !still.getAsBoolean())
                    return false;
                row.setTenantNo("MAIN");
                row.setVersion(0L);
                row.setDeleted(0);
                row.setCreatedAt(now());
                row.setCreatedBy("SYSTEM");
                row.setUpdatedBy("SYSTEM");
                row.setExceptionNo(BizKey.next("FEXC"));
                row.setKind(kind);
                row.setSourceNo(source);
                row.setStatus(OrderExceptionContracts.OPEN);
                row.setDetailJson(json.writeValueAsString(detail));
                exceptions.insert(row);
                publish(row, "OPENED");
                return true;
            });
        } catch (DuplicateKeyException recorded) {
            return false;
        }
    }

    /**
     * 记下处理结果并通知；已经处理过、或版本变了就回否。{@code allowed} 在批次锁里判断，回否时不改。
     */
    public boolean finish(FnbOrderException row, String resolution, String actor, String reason, String returnNo,
            BooleanSupplier allowed) {
        return hold(row, () -> {
            if (!allowed.getAsBoolean()) return false;
            if (exceptions.update(null, Wrappers.<FnbOrderException>lambdaUpdate()
                    .eq(FnbOrderException::getId, row.getId())
                    .eq(FnbOrderException::getVersion, row.getVersion())
                    .eq(FnbOrderException::getStatus, OrderExceptionContracts.OPEN)
                    .set(FnbOrderException::getStatus, OrderExceptionContracts.HANDLED)
                    .set(FnbOrderException::getResolution, resolution)
                    .set(FnbOrderException::getReturnNo, returnNo)
                    .set(FnbOrderException::getHandledBy, actor)
                    .set(FnbOrderException::getHandledAt, now())
                    .set(FnbOrderException::getHandledReason, reason)
                    .set(FnbOrderException::getUpdatedBy, actor)
                    .set(FnbOrderException::getVersion, row.getVersion() + 1)) != 1) return false;
            publish(row, "HANDLED");
            return true;
        });
    }

    /** 这批的菜已经转了退菜，或店员确认已用别的方式送厨：不再建出品单。 */
    public boolean notCooking(String entity, String store, String batchNo) {
        var row = find(entity, store, OrderExceptionContracts.KITCHEN_OVERDUE, batchNo);
        return row != null && row.getResolution() != null && NOT_COOKING.contains(row.getResolution());
    }

    /** 这次缺货已由人结束（例如在别处退过款），不再自动退。 */
    public boolean shortageClosed(ShortageFact fact) {
        var row = find(fact.entityNo(), fact.storeNo(), OrderExceptionContracts.SHORTAGE_UNREFUNDED, fact.eventNo());
        return row != null && OrderExceptionContracts.CLOSE.equals(row.getResolution());
    }

    /** 这张门店订单已经记成「在别处退了款」的总额，处理过的也算。批次与预点单给一个。 */
    public long refundsRecorded(String entity, String store, String storeOrderNo, String batchNo, String checkNo) {
        return scoped(() -> exceptions.selectList(Wrappers.<FnbOrderException>lambdaQuery()
                        .eq(FnbOrderException::getEntityNo, entity)
                        .eq(FnbOrderException::getStoreNo, store)
                        .eq(FnbOrderException::getKind, OrderExceptionContracts.REFUNDED_ELSEWHERE)
                        .eq(batchNo != null, FnbOrderException::getBatchNo, batchNo)
                        .eq(batchNo == null, FnbOrderException::getCheckNo, checkNo))).stream()
                .map(this::detail).filter(d -> storeOrderNo.equals(d.storeOrderNo()))
                .mapToLong(Detail::refundMinor).sum();
    }

    private FnbOrderException find(String entity, String store, String kind, String source) {
        return scoped(() -> exceptions.selectOne(Wrappers.<FnbOrderException>lambdaQuery()
                .eq(FnbOrderException::getEntityNo, entity)
                .eq(FnbOrderException::getStoreNo, store)
                .eq(FnbOrderException::getKind, kind)
                .eq(FnbOrderException::getSourceNo, source)));
    }

    private boolean hold(FnbOrderException row, BooleanSupplier work) {
        return Boolean.TRUE.equals(scoped(() -> row.getBatchNo() == null
                ? tx.execute(status -> work.getAsBoolean())
                : lock.hold(row.getEntityNo(), row.getStoreNo(), row.getBatchNo(), null,
                        locked -> work.getAsBoolean())));
    }

    private void publish(FnbOrderException row, String action) {
        publisher.publish(new FoodOrderExceptionChanged(row.getEntityNo(), row.getStoreNo(), row.getExceptionNo(),
                        row.getKind(), row.getBatchNo(), row.getCheckNo(), row.getTableNo(), action),
                new PublishOptions("FOOD:EXCEPTION:" + row.getExceptionNo(), 1));
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    private static <T> T scoped(Supplier<T> work) {
        return DataScopeContext.executeWithoutScope(work);
    }
}

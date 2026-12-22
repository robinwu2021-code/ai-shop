package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ComponentSource;
import ai.neargo.shop.food.dto.BusinessReturnContracts.Frozen;
import ai.neargo.shop.food.dto.BusinessReturnContracts.SourceItem;
import ai.neargo.shop.food.dto.KitchenContracts.TaskActionReq;
import ai.neargo.shop.food.dto.KitchenContracts.TaskVO;
import ai.neargo.shop.food.entity.FnbActionLog;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnItem;
import ai.neargo.shop.food.mapper.FoodMappers.ActionLogMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.service.KitchenTaskService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 付过钱的退菜批准后，厨房还没处理的由这里按做到哪一步处理：没开始做的停做，开始做了的、上了桌的记报损。
 * 一道菜可能一半没做一半做了，两种都记，停掉的数量另外交给调用方（放回库存、算缺货时要用）。
 * 店员或厨房已经处理过的（留用、赠送等）不改。
 */
public final class ReturnKitchenSettlement {
    /** 停掉不做的数量；{@code componentNo} 是出品组件号，单品菜为空 */
    public record Stopped(String foodLineNo, String componentNo, String sourceComponentRef, BigDecimal qty) { }

    private final ReturnMapper returns;
    private final ReturnItemMapper items;
    private final ActionLogMapper actions;
    private final KitchenTaskService kitchen;
    private final OrderBatchLock batchLock;
    private final TransactionTemplate write;

    public ReturnKitchenSettlement(ReturnMapper returns, ReturnItemMapper items, OrderBatchMapper batches,
            ActionLogMapper actions, KitchenTaskService kitchen, PlatformTransactionManager manager) {
        this.returns = returns;
        this.items = items;
        this.actions = actions;
        this.kitchen = kitchen;
        batchLock = new OrderBatchLock(batches, manager);
        write = new TransactionTemplate(manager);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** {@code record} 与厨房处理在同一个事务里执行；已经处理过的直接返回，不会再停一次 */
    public void settle(FnbReturn source, Frozen frozen, String actor, String operation, String reason,
            Consumer<List<Stopped>> record) {
        String entity = source.getEntityNo(), store = source.getStoreNo(), number = source.getReturnNo();
        DataScopeContext.executeWithoutScope(() -> batchLock.hold(entity, store, source.getBatchNo(), null,
                batch -> write.execute(tx -> {
                    var row = returns.selectOne(Wrappers.<FnbReturn>lambdaQuery()
                            .eq(FnbReturn::getEntityNo, entity)
                            .eq(FnbReturn::getStoreNo, store)
                            .eq(FnbReturn::getReturnNo, number)
                            .last("FOR UPDATE"));
                    if ("HANDLED".equals(row.getKitchenStatus())) return null;
                    var stopped = new ArrayList<Stopped>();
                    for (var item : frozen.items()) {
                        var one = dish(row, item, actor, operation, reason);
                        stopped.addAll(one.stopped());
                        disposition(row, item, one.disposition(), actor);
                    }
                    row.setKitchenStatus("HANDLED");
                    row.setUpdatedBy(actor);
                    if (returns.updateById(row) != 1) throw conflict();
                    audit(row, actor, operation, reason);
                    record.accept(stopped);
                    return null;
                })));
    }

    private record Dish(String disposition, List<Stopped> stopped) { }

    /** 要退的里面停掉了多少；先乘后除，三份停一份不会算成 0.999999 */
    private record Share(BigDecimal stop, BigDecimal wanted) {
        BigDecimal of(BigDecimal qty) {
            return qty.multiply(stop).divide(wanted, 6, RoundingMode.DOWN);
        }
    }

    private Dish dish(FnbReturn row, SourceItem item, String actor, String operation, String reason) {
        Function<String, List<TaskVO>> tasksOf = componentNo -> kitchen.queue(row.getEntityNo(), row.getStoreNo(),
                null, row.getBatchNo()).stream()
                .filter(t -> "MAKE".equals(t.ticketKind()) && item.foodLineNo().equals(t.foodLineNo())
                        && Objects.equals(componentNo, t.componentNo())).toList();
        var stops = new LinkedHashMap<ComponentSource, BigDecimal>();
        Share main = null;
        var least = new Share(BigDecimal.ONE, BigDecimal.ONE);
        boolean made = false;
        for (var part : item.components()) {
            boolean isMain = "MAIN".equals(part.kind());
            var tasks = new ArrayList<>(tasksOf.apply(part.componentNo()));
            // 单品菜的任务不带组件号
            if (isMain && part.componentNo() != null) tasks.addAll(tasksOf.apply(null));
            if (tasks.isEmpty()) continue;
            var wanted = PaidBatchRefunds.scaled(item, part.originalQty());
            var stop = wanted;
            for (var task : tasks) stop = stop.min(settle(row, item, task, wanted, actor, operation, reason));
            made |= stop.compareTo(wanted) < 0;
            var own = new Share(stop, wanted);
            if (own.of(BigDecimal.ONE).compareTo(least.of(BigDecimal.ONE)) < 0) least = own;
            if (isMain) main = own;
            stops.put(part, stop);
        }
        // 没有自己出品任务的加料跟着主菜走；套餐的主项没有任务，跟着做得最多的那一项走
        var follow = main == null ? least : main;
        var stopped = new ArrayList<Stopped>();
        for (var part : item.components()) {
            var stop = stops.computeIfAbsent(part, p -> follow.of(PaidBatchRefunds.scaled(item, p.originalQty())));
            if (stop.signum() > 0) {
                stopped.add(new Stopped(item.foodLineNo(), "MAIN".equals(part.kind()) ? null : part.componentNo(),
                        part.sourceComponentRef(), stop.stripTrailingZeros()));
            }
        }
        return new Dish(made ? "LOSS" : "CANCEL", stopped);
    }

    /** 一个出品任务：没开始的停做，剩下的报损；回停掉的数量 */
    private BigDecimal settle(FnbReturn row, SourceItem item, TaskVO task, BigDecimal wanted, String actor,
            String operation, String reason) {
        var untouched = task.qty().subtract(task.voidQty()).subtract(task.makingQty()).max(BigDecimal.ZERO);
        var stop = wanted.min(untouched);
        var made = wanted.subtract(stop);
        if (stop.signum() > 0) act(row, item, task, task.version(), "VOID", stop, actor, operation, reason);
        if (made.signum() > 0) {
            long version = stop.signum() == 0 ? task.version() : kitchen.queue(row.getEntityNo(), row.getStoreNo(),
                    null, row.getBatchNo()).stream().filter(t -> task.taskNo().equals(t.taskNo())).findFirst()
                    .orElseThrow(ReturnKitchenSettlement::conflict).version();
            act(row, item, task, version, "RETURN_DISPOSE", made, actor, operation, reason);
        }
        return stop;
    }

    private void act(FnbReturn row, SourceItem item, TaskVO task, long version, String action, BigDecimal qty,
            String actor, String operation, String reason) {
        kitchen.act(row.getEntityNo(), row.getStoreNo(), actor, task.taskNo(),
                new TaskActionReq(version, action, qty.stripTrailingZeros(), reason),
                FoodCommandFingerprint.hash("paid-return-task:v1", operation, item.foodLineNo(), task.taskNo(),
                        action));
    }

    private void disposition(FnbReturn row, SourceItem item, String disposition, String actor) {
        if (items.update(null, Wrappers.<FnbReturnItem>lambdaUpdate()
                .eq(FnbReturnItem::getEntityNo, row.getEntityNo())
                .eq(FnbReturnItem::getReturnNo, row.getReturnNo())
                .eq(FnbReturnItem::getFoodLineNo, item.foodLineNo())
                .set(FnbReturnItem::getKitchenDisposition, disposition)
                .set(FnbReturnItem::getUpdatedBy, actor)
                .set(FnbReturnItem::getUpdatedAt, LocalDateTime.now())
                .setSql("version=version+1")) != 1) throw conflict();
    }

    private void audit(FnbReturn row, String actor, String operation, String reason) {
        var audit = new FnbActionLog();
        audit.setTenantNo("MAIN");
        audit.setEntityNo(row.getEntityNo());
        audit.setStoreNo(row.getStoreNo());
        audit.setActionNo(BizKey.next("FACT"));
        audit.setObjectType("RETURN_KITCHEN");
        audit.setObjectNo(row.getReturnNo());
        audit.setAction("HANDLED");
        audit.setOperatorNo(actor);
        audit.setRequestNo(operation);
        audit.setReason(reason);
        audit.setAfterRef(FoodCommandFingerprint.hash("HANDLED", row.getReturnNo()));
        audit.setCreatedBy(actor);
        audit.setUpdatedBy(actor);
        audit.setCreatedAt(LocalDateTime.now());
        audit.setUpdatedAt(LocalDateTime.now());
        audit.setVersion(0L);
        audit.setDeleted(0);
        actions.insert(audit);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}

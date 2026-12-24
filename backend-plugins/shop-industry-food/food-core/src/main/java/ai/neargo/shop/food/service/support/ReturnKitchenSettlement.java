package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ComponentSource;
import ai.neargo.shop.food.dto.BusinessReturnContracts.Frozen;
import ai.neargo.shop.food.dto.BusinessReturnContracts.SourceItem;
import ai.neargo.shop.food.dto.KitchenContracts.TaskVO;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnItem;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnActionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.support.ReturnKitchenClaims.Act;
import ai.neargo.shop.food.service.support.ReturnKitchenClaims.Plan;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 付过钱的退菜批准后，厨房还没处理的由这里按做到哪一步处理：没开始做的停做，开始做了的、上了桌的记报损。
 * 一道菜可能一半没做一半做了，两种都记，停掉的数量另外交给调用方（放回库存、算缺货时要用）。
 * 店员或厨房已经处理过的（留用、赠送等）不改。
 */
public final class ReturnKitchenSettlement {
    /** 停掉不做的数量；{@code componentNo} 是出品组件号，单品菜为空 */
    public record Stopped(String foodLineNo, String componentNo, String sourceComponentRef, BigDecimal qty) { }

    private final ReturnItemMapper items;
    private final KitchenTaskService kitchen;
    private final ReturnKitchenClaims claims;

    /** 单库：订单表与本模块的表同一个事务管理器。 */
    public ReturnKitchenSettlement(ReturnMapper returns, ReturnItemMapper items, OrderBatchMapper batches,
            ReturnActionMapper actions, KitchenTaskService kitchen, PlatformTransactionManager manager) {
        this(returns, items, batches, actions, kitchen, manager, manager);
    }

    /** @param orderManager 批次、预点单所在库（行业库）的事务管理器；{@code manager} 是本模块表所在库（交易库）的 */
    public ReturnKitchenSettlement(ReturnMapper returns, ReturnItemMapper items, OrderBatchMapper batches,
            ReturnActionMapper actions, KitchenTaskService kitchen, PlatformTransactionManager manager,
            PlatformTransactionManager orderManager) {
        this.items = items;
        this.kitchen = kitchen;
        claims = new ReturnKitchenClaims(returns, items, batches, actions, () -> kitchen, manager, orderManager);
    }

    /**
     * 厨房停做、报损确认做完才返回；返回之后才可以放库存、退钱。已经处理过的直接返回，不会再停一次。
     *
     * @param planned 停做的数量，和认领同一个事务写下：厨房提交后就算进程断了，恢复时也知道停了多少
     */
    public void settle(FnbReturn source, Frozen frozen, String actor, String operation, String reason,
            Consumer<List<Stopped>> planned) {
        claims.handle(source, new ReturnKitchenClaims.Request(actor, operation, null, reason), (row, batch) -> {
            if (ReturnKitchenClaims.HANDLED.equals(row.getKitchenStatus())) return null;
            // 等锁的时候被撤回了：菜不能停
            if (!FnbReturn.UNSETTLED.contains(row.getStatus())) throw conflict();
            var acts = new ArrayList<Act>();
            var stopped = new ArrayList<Stopped>();
            var dispositions = new LinkedHashMap<String, String>();
            for (var item : frozen.items()) {
                var one = dish(row, item, acts);
                stopped.addAll(one.stopped());
                dispositions.put(itemNo(row, item), one.disposition());
            }
            planned.accept(stopped);
            return new Plan(dispositions, acts);
        });
    }

    private String itemNo(FnbReturn row, SourceItem item) {
        var found = items.selectOne(Wrappers.<FnbReturnItem>lambdaQuery()
                .eq(FnbReturnItem::getEntityNo, row.getEntityNo())
                .eq(FnbReturnItem::getReturnNo, row.getReturnNo())
                .eq(FnbReturnItem::getFoodLineNo, item.foodLineNo()));
        if (found == null) throw conflict();
        return found.getReturnItemNo();
    }

    private record Dish(String disposition, List<Stopped> stopped) { }

    /** 要退的里面停掉了多少；先乘后除，三份停一份不会算成 0.999999 */
    private record Share(BigDecimal stop, BigDecimal wanted) {
        BigDecimal of(BigDecimal qty) {
            return qty.multiply(stop).divide(wanted, 6, RoundingMode.DOWN);
        }
    }

    private Dish dish(FnbReturn row, SourceItem item, List<Act> acts) {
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
            for (var task : tasks) stop = stop.min(settle(item, task, wanted, acts));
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
    private static BigDecimal settle(SourceItem item, TaskVO task, BigDecimal wanted, List<Act> acts) {
        var untouched = task.qty().subtract(task.voidQty()).subtract(task.makingQty()).max(BigDecimal.ZERO);
        var stop = wanted.min(untouched);
        var made = wanted.subtract(stop);
        if (stop.signum() > 0) acts.add(new Act(item.foodLineNo(), task, "VOID", stop.stripTrailingZeros()));
        if (made.signum() > 0) {
            acts.add(new Act(item.foodLineNo(), task, "RETURN_DISPOSE", made.stripTrailingZeros()));
        }
        return stop;
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}

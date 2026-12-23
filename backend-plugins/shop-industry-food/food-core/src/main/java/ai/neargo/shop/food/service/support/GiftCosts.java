package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.entity.FnbKitchenEvent;
import ai.neargo.shop.food.entity.FnbKitchenTask;
import ai.neargo.shop.food.entity.FnbLineGift;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.service.ProductionConsumptionService;
import ai.neargo.common.data.scope.DataScopeContext;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 赠掉的菜花了多少成本：取厨房开工时库存实扣的成本，按赠的份数摊。没开工、没扣完、没接库存的回空，不拿估算顶替。
 */
public final class GiftCosts {
    private static final Set<String> DONE = Set.of("CONFIRMED", "DISPOSED");

    private final OrderLineMapper lines;
    private final KitchenTaskMapper tasks;
    private final KitchenEventMapper events;
    private final Supplier<ProductionConsumptionService> consumption;

    public GiftCosts(OrderLineMapper lines, KitchenTaskMapper tasks, KitchenEventMapper events,
            Supplier<ProductionConsumptionService> consumption) {
        this.lines = lines;
        this.tasks = tasks;
        this.events = events;
        this.consumption = consumption;
    }

    public record Cost(long minor, String currency) { }

    /** 菜品行 → 商品编号 */
    public Map<String, String> goods(String entity, Collection<String> foodLineNos) {
        var result = new HashMap<String, String>();
        for (var line : lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery().eq(FnbOrderLine::getEntityNo, entity)
                .in(FnbOrderLine::getFoodLineNo, foodLineNos))) result.put(line.getFoodLineNo(), line.getGoodsNo());
        return result;
    }

    /** 要问库存服务，不能在事务里调 */
    public Cost of(String entity, String store, String actor, FnbLineGift gift) {
        var service = consumption.get();
        if (service == null) return null;
        var line = sql(() -> lines.selectOne(Wrappers.<FnbOrderLine>lambdaQuery()
                .eq(FnbOrderLine::getEntityNo, entity).eq(FnbOrderLine::getFoodLineNo, gift.getFoodLineNo())));
        if (line == null) return null;
        var made = sql(() -> tasks.selectList(Wrappers.<FnbKitchenTask>lambdaQuery()
                .eq(FnbKitchenTask::getEntityNo, entity).eq(FnbKitchenTask::getFoodLineNo, gift.getFoodLineNo())
                .eq(FnbKitchenTask::getTaskRole, "MAKE").ne(FnbKitchenTask::getStatus, "VOIDED")));
        if (made.isEmpty()) return null;
        var started = sql(() -> events.selectList(Wrappers.<FnbKitchenEvent>lambdaQuery()
                .eq(FnbKitchenEvent::getEntityNo, entity).eq(FnbKitchenEvent::getAction, "START")
                .in(FnbKitchenEvent::getTaskNo, made.stream().map(FnbKitchenTask::getTaskNo).toList())));
        var total = BigDecimal.ZERO;
        String currency = null;
        for (var task : made) {
            var cost = BigDecimal.ZERO;
            var qty = BigDecimal.ZERO;
            for (var event : started) {
                if (!event.getTaskNo().equals(task.getTaskNo())) continue;
                var used = used(service, entity, store, actor, event.getEventNo());
                if (used == null || currency != null && !currency.equals(used.currency())) return null;
                currency = used.currency();
                cost = cost.add(BigDecimal.valueOf(used.minor()));
                qty = qty.add(event.getQty());
            }
            // 还有要做没开工的：只扣了一部分，不按比例推
            if (qty.signum() <= 0 || qty.compareTo(task.getQty().subtract(task.getVoidQty())) < 0) return null;
            total = total.add(cost.multiply(task.getQty()).divide(qty, 8, RoundingMode.HALF_UP));
        }
        return new Cost(total.multiply(gift.getQty()).divide(line.getQty(), 0, RoundingMode.HALF_UP).longValueExact(),
                currency);
    }

    private static Cost used(ProductionConsumptionService service, String entity, String store, String actor,
            String eventNo) {
        try {
            var found = service.get(entity, store, actor, eventNo);
            return !DONE.contains(found.status()) || found.totalCostMinor() == null ? null
                    : new Cost(found.totalCostMinor(), found.costCurrency());
        } catch (BizException unprocessed) {
            // 这次开工还没处理扣料
            return null;
        }
    }

    private static <T> T sql(Supplier<T> body) {
        return DataScopeContext.executeWithoutScope(body);
    }
}

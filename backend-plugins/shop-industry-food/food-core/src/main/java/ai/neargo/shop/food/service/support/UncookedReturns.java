package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 还没进厨房就退掉的菜：没有制作任务可以作废，看退菜单上确认取消的数量。 */
public final class UncookedReturns {
    private UncookedReturns() { }

    /**
     * @param unsent 没有制作任务的菜品行与点的数量
     * @return 其中已经整行退掉、不会再做的
     */
    public static Set<String> fully(ReturnItemMapper returns, String entity, Map<String, BigDecimal> unsent) {
        if (returns == null || unsent.isEmpty()) return Set.of();
        return DataScopeContext.executeWithoutScope(() -> returns.cancelledMainQtys(entity, unsent.keySet())).stream()
                .filter(row -> row.qty().compareTo(unsent.get(row.foodLineNo())) >= 0)
                .map(ReturnItemMapper.Cancelled::foodLineNo).collect(Collectors.toSet());
    }
}

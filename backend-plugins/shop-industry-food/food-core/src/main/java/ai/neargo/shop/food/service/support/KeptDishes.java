package ai.neargo.shop.food.service.support;

import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

/** 每道菜退掉之后还要给客人几份：停做的、做好又退掉的都不算；厨房选了照做的仍要给。 */
public final class KeptDishes {
    private KeptDishes() { }

    /** @param ordered 菜品行号 → 点了几份 */
    public static Map<String, BigDecimal> of(ReturnItemMapper returns, String entity, Map<String, BigDecimal> ordered) {
        if (ordered.isEmpty()) return Map.of();
        var kept = new HashMap<>(ordered);
        returns.cancelledMainQtys(entity, ordered.keySet())
                .forEach(r -> kept.merge(r.foodLineNo(), r.qty(), BigDecimal::subtract));
        returns.lossMainQtys(entity, ordered.keySet())
                .forEach(r -> kept.merge(r.foodLineNo(), r.qty(), BigDecimal::subtract));
        kept.replaceAll((line, qty) -> qty.max(BigDecimal.ZERO));
        return kept;
    }
}

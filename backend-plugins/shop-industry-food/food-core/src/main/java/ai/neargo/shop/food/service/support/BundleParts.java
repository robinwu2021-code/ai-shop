package ai.neargo.shop.food.service.support;

import ai.neargo.shop.food.entity.FnbOrderComponent;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.policy.OrderLineDisplay;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import tools.jackson.databind.ObjectMapper;

/**
 * 套餐的制作任务做的是哪一样、同一份还有哪几样（TDD-餐饮套餐看板与厨房票）。看板、桌台明细、厨房票共用。
 * 一次查一整批；不是套餐的菜、旧单没存菜名、对不上名字的都不在结果里，调用方照原来的样子显示。
 */
public final class BundleParts {
    private BundleParts() { }

    /** 一行菜：点了几份、下单时存的显示内容。 */
    public record Line(BigDecimal qty, String displaySnapshot) { }

    /**
     * @param skuNo 这一样的规格号
     * @param dish 这一样的菜名
     * @param tastes 整份套餐选的口味与加料，没有为空串
     * @param dishes 同一份套餐的全部菜，含这一样
     * @param qty 整行共要做几个
     * @param lineQty 整行点了几份套餐
     */
    public record Part(String skuNo, String dish, String tastes, List<OrderLineDisplay.BundleDish> dishes,
            BigDecimal qty, BigDecimal lineQty) {
        /** 一份套餐的全部菜名，一份里有几个就列几次；不是整数个的只列一次。 */
        public List<String> names() {
            return dishes.stream().flatMap(dish -> Collections.nCopies(times(dish.qty()), dish.name()).stream()).toList();
        }

        /** 做这么多个是几份套餐的量，不整除时进一。 */
        public BigDecimal sets(BigDecimal made) {
            return made.multiply(lineQty).divide(qty, 0, RoundingMode.CEILING);
        }

        /** 这么多份套餐里，这一样共几个。 */
        public BigDecimal qtyFor(BigDecimal sets) {
            var count = sets.multiply(qty).divide(lineQty, 3, RoundingMode.HALF_UP).stripTrailingZeros();
            return count.scale() < 0 ? count.setScale(0) : count;
        }

        /** 同一份里除了这几样以外的菜。 */
        public List<OrderLineDisplay.BundleDish> others(Set<String> skuNos) {
            return dishes.stream().filter(dish -> !skuNos.contains(dish.skuNo())).toList();
        }
    }

    /** 组成编号 → 这一样；没有组成编号的任务可以直接拿空值来查。{@code line} 按菜品行号给出那一行。 */
    public static Map<String, Part> load(OrderComponentMapper components, ObjectMapper json, String entity,
            Collection<String> componentNos, Function<String, Line> line) {
        var wanted = componentNos.stream().filter(Objects::nonNull).distinct().toList();
        if (components == null || wanted.isEmpty()) return Collections.emptyMap();
        var result = new HashMap<String, Part>();
        for (var row : components.selectList(Wrappers.<FnbOrderComponent>lambdaQuery()
                .eq(FnbOrderComponent::getEntityNo, entity)
                .in(FnbOrderComponent::getComponentNo, wanted))) {
            if (row.getComponentKind() == null || !row.getComponentKind().startsWith("BUNDLE_")) continue;
            var owner = line.apply(row.getFoodLineNo());
            if (owner == null || !positive(owner.qty()) || !positive(row.getQty())) continue;
            var display = OrderLineDisplay.read(json, owner.displaySnapshot());
            display.bundle().stream().filter(dish -> dish.skuNo().equals(row.getSkuNo())).findFirst()
                    .ifPresent(dish -> result.put(row.getComponentNo(), new Part(row.getSkuNo(), dish.name(),
                            display.tasteText(), display.bundle(), row.getQty(), owner.qty())));
        }
        return result;
    }

    private static int times(BigDecimal qty) {
        return positive(qty) && qty.stripTrailingZeros().scale() <= 0 ? qty.intValue() : 1;
    }

    private static boolean positive(BigDecimal value) {
        return value != null && value.signum() > 0;
    }
}

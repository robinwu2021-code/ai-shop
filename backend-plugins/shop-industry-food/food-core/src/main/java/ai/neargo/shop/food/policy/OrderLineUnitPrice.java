package ai.neargo.shop.food.policy;

import ai.neargo.shop.food.dto.DiningPriceFacts;
import java.math.BigDecimal;
import java.util.List;

/** 菜品行的单价：下单时冻结的一份价钱，含口味、加料、套餐加价，不含赠送与优惠；最小货币单位。 */
public final class OrderLineUnitPrice {
    private OrderLineUnitPrice() {}

    /** @return 摊不成整数（称重的菜另加整份的料）时为空 */
    public static Long of(List<DiningPriceFacts.Unit> units, String sourceLineRef, BigDecimal qty) {
        var total = units.stream().filter(unit -> sourceLineRef.equals(unit.sourceLineNo()))
                .map(unit -> BigDecimal.valueOf(unit.unitPriceMinor()).multiply(unit.quantity()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        var each = total.divideAndRemainder(qty);
        return each[1].signum() == 0 ? each[0].longValueExact() : null;
    }
}

package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 配方菜：开工扣原料与建单模式一样，上菜不再扣；退没做的那道放回，做了的不放。单独起一套环境 */
@TestPropertySource(properties = "food.native.menu=recipe")
class FoodUnbilledRecipeStockNativeIT extends FoodUnbilledStockNativeSupport {
    @Test
    void recipeDishesConsumeOnceAtStartAndReleaseOnlyWhatWasNotMade() throws Exception {
        var table = seat();
        String batch = place(table);
        toKitchen(batch);
        cookFirstLine(batch);
        var cooked = onHand();

        returnOneDish(batch);
        assertThat(onHand()).as("放回的是占用，不是入库").isEqualByComparingTo(cooked);
        assertThat(column(batch, "stock_next_at")).as("当场做完，不留补做").isNull();
        assertThat(planQty(batch, "released_qty")).as("没做的那道放回，做了的不放").isEqualByComparingTo("1");

        finish(batch, foodLines(batch).getFirst());
        serve(batch, foodLines(batch).getFirst());
        assertThat(onHand()).as("原料开工时已经扣了").isEqualByComparingTo(cooked);
        assertThat(bill(table).path("payableMinor").asLong()).isEqualTo(dishPrice());
    }

    private static BigDecimal planQty(String batch, String column) {
        return stock().queryForObject("SELECT SUM(l." + column + ") FROM inv_demand_leaf l JOIN inv_demand_plan p"
                + " ON p.plan_no=l.plan_no WHERE p.external_ref=?", BigDecimal.class, batch);
    }
}

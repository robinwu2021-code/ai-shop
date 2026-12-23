package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 成品（酒水）：没付款也能上菜出库，分两次上累计正确；剩的只够一桌时另一桌送厨不成。菜单整类只发布一次，单独起一套环境 */
@TestPropertySource(properties = "food.native.menu=finished")
class FoodUnbilledFinishedStockNativeIT extends FoodUnbilledStockNativeSupport {
    @Override String stockKind() { return "FINISHED_SKU"; }

    @Test
    void finishedDishesLeaveStockAsTheyAreServedBeforePayment() throws Exception {
        String batch = place(seat());
        toKitchen(batch);
        var before = onHand();
        int served = 0;
        for (String line : foodLines(batch)) {
            finish(batch, line);
            assertThat(onHand()).as("做好还没上").isEqualByComparingTo(before.subtract(BigDecimal.valueOf(served)));
            serve(batch, line);
            assertThat(onHand()).isEqualByComparingTo(before.subtract(BigDecimal.valueOf(++served)));
        }
        assertThat(column(batch, "stock_next_at")).isNull();
    }

    @Test
    void theLastBottlesGoToOneTableOnly() throws Exception {
        var first = seat();
        var second = seat();
        // 只留够一桌的
        stock().update("UPDATE inv_stock_balance SET on_hand=reserved+2");
        try {
            String batch = place(first);
            assertThatThrownBy(() -> place(second)).isInstanceOf(AssertionError.class)
                    .hasMessageContaining("库存不足");
            assertThat(sql.queryForMap("SELECT status,stock_status FROM " + ind("fnb_order_batch")
                    + " WHERE check_no=?", second.check())).isEqualTo(Map.of("status", "CANCELLED",
                    "stock_status", "WITHDRAWN"));
            assertThat(sql.queryForObject("SELECT status FROM " + ind("fnb_check_cart") + " WHERE check_no=?",
                    String.class, second.check())).as("购物车可以改").isEqualTo("OPEN");
            assertThat(planStatus(batch)).isEqualTo("ACCEPTED_UNPAID");
        } finally {
            stock().update("UPDATE inv_stock_balance SET on_hand=on_hand+28");
        }
    }
}

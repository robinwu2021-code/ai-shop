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
            String cart = staffCart(Map.of("checkNo", second.check()));
            assertShort(cart, second);
            assertThat(sql.queryForMap("SELECT status,stock_status FROM " + ind("fnb_order_batch")
                    + " WHERE check_no=?", second.check())).isEqualTo(Map.of("status", "CANCELLED",
                    "stock_status", "WITHDRAWN"));
            assertThat(sql.queryForObject("SELECT status FROM " + ind("fnb_check_cart") + " WHERE check_no=?",
                    String.class, second.check())).as("购物车可以改").isEqualTo("OPEN");
            assertThat(planStatus(batch)).isEqualTo("ACCEPTED_UNPAID");
            restock();
            assertThat(submit(cart, Map.of("buyerNo", second.buyer().userNo())).path("status").asString())
                    .as("补了货，同一辆车接着送").isEqualTo("ACCEPTED");
        } finally {
            restock();
        }
    }

    /** 建零售单的走法：零售已经记了建单意图也一样当场退回，补货后同一辆车接着送 */
    @Test
    void refusalWithARetailOrderAlsoGivesTheCartBack() throws Exception {
        deferRetailOrder(false);
        var table = seat();
        stock().update("UPDATE inv_stock_balance SET on_hand=reserved+1");
        try {
            String cart = staffCart(Map.of("checkNo", table.check()));
            assertShort(cart, table);
            assertThat(sql.queryForObject("SELECT status FROM " + ind("fnb_order_batch") + " WHERE check_no=?",
                    String.class, table.check())).isEqualTo("FAILED");
            assertThat(sql.queryForObject("SELECT status FROM " + ind("fnb_check_cart") + " WHERE check_no=?",
                    String.class, table.check())).isEqualTo("OPEN");
            restock();
            assertThat(submit(cart, Map.of("buyerNo", table.buyer().userNo())).path("status").asString())
                    .isEqualTo("ACCEPTED");
        } finally {
            restock();
        }
    }

    /** 不记库存的菜：一件库存都没有也能送、能做、能上，库存不动 */
    @Test
    void untrackedDishIsSoldAndServedWithoutAnyStock() throws Exception {
        String goods = sql.queryForObject("SELECT goods_no FROM prd_sku WHERE sku_no=? AND market='TW'",
                String.class, menu.skuNo());
        String mode = sql.queryForObject("SELECT inv_mode FROM prd_goods WHERE goods_no=?", String.class, goods);
        stock().update("UPDATE inv_stock_balance SET on_hand=reserved");
        sql.update("UPDATE prd_goods SET inv_mode='OFF' WHERE goods_no=?", goods);
        try {
            var table = seat();
            String batch = staffPlace(Map.of("checkNo", table.check()), Map.of("buyerNo", table.buyer().userNo()))
                    .path("batchNo").asString();
            assertThat(column(batch, "status")).isEqualTo("ACCEPTED");
            assertThat(column(batch, "stock_status")).isNull();
            toKitchen(batch);
            var before = onHand();
            for (String line : foodLines(batch)) {
                finish(batch, line);
                serve(batch, line);
            }
            assertThat(onHand()).isEqualByComparingTo(before);
            assertThat(stock().queryForObject("SELECT COUNT(*) FROM inv_demand_plan WHERE external_ref=?",
                    Long.class, batch)).isZero();
        } finally {
            sql.update("UPDATE prd_goods SET inv_mode=? WHERE goods_no=?", mode, goods);
            restock();
        }
    }

    /** 说得出菜名，不露内部物料号 */
    private void assertShort(String cart, Seated table) {
        String dish = sql.queryForObject("SELECT g.title FROM prd_goods g JOIN prd_sku s ON s.goods_no=g.goods_no"
                + " WHERE s.sku_no=? AND s.market='TW' LIMIT 1", String.class, menu.skuNo());
        assertThatThrownBy(() -> submit(cart, Map.of("buyerNo", table.buyer().userNo())))
                .isInstanceOf(AssertionError.class).hasMessageContaining("80130").hasMessageContaining(dish);
    }

    private static void restock() {
        stock().update("UPDATE inv_stock_balance SET on_hand=reserved+30");
    }
}

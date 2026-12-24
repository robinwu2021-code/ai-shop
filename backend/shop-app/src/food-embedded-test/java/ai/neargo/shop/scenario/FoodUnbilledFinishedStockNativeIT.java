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
        withUntrackedDishAndNoStock(() -> {
            String batch = placeUntracked(seat());
            for (String line : foodLines(batch)) {
                finish(batch, line);
                serve(batch, line);
            }
        });
    }

    /** 建零售单的走法：同样卖得出去，上菜回报零售，付清后还能退 */
    @Test
    void untrackedDishWithARetailOrderIsServedPaidAndReturned() throws Exception {
        deferRetailOrder(false);
        withUntrackedDishAndNoStock(() -> {
            var table = seat();
            String batch = placeUntracked(table);
            cookAndServeUntracked(batch);
            var settlement = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", table.check()), staff,
                    host.key());
            collect(settlement.path("storeOrderNo").asString(), 2 * dishPrice());
            assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", table.check()))
                    .isEqualTo("CLOSED");
            var refund = stopAndReturn(batch, foodLines(batch).getLast()).path("refund");
            assertThat(refund.path("status").asString()).as(refund.toString()).isEqualTo("SUCCEEDED");
        });
    }

    private String placeUntracked(Seated table) throws Exception {
        String batch = staffPlace(Map.of("checkNo", table.check()), Map.of("buyerNo", table.buyer().userNo()))
                .path("batchNo").asString();
        assertThat(column(batch, "status")).isEqualTo("ACCEPTED");
        assertThat(column(batch, "stock_status")).isNull();
        toKitchen(batch);
        return batch;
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

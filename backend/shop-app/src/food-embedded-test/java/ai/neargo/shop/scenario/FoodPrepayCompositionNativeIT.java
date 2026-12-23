package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.food.FoodOutboxRouting;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 先付单点套餐加组合加料：下单 → 收款 → 各工位出单 → 开工扣原料 → 退一套。
 * 零售的先付建单还不收套餐与加料（{@code IndustryOrderCompositionFacts}）时，只核对被拒且不留单，其余跳过。
 */
@TestPropertySource(properties = {
    "shop.food.bundle-publication-enabled=true",
    "shop.food.prepay-composition-enabled=true"
})
class FoodPrepayCompositionNativeIT extends FoodPayFlowNativeSupport {
    private static final long SET = 1600;

    @Override String payPolicy() { return "PREPAY"; }

    @Test
    void dineInSetIsPaidCookedAtEachStationAndOneOfTwoIsRefunded() throws Exception {
        var dish = new FoodComplexDishNativeScenario(host).bundleWithCombo();
        var placed = place(dish, "DINE_IN", Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
        String batch = placed.path("batchNo").asString();
        String storeOrder = placed.path("subOrderNo").asString();
        assertThat(placed.path("amountMinor").asLong()).isEqualTo(2 * SET);
        assertThat(sql.queryForList("SELECT amount FROM ord_item WHERE pay_group_no=? ORDER BY amount", Long.class,
                placed.path("orderNo").asString())).containsExactly(0L, 400L, 800L, 2000L);
        assertThat(dishesInKitchen(batch)).as("没付款不进厨房").isZero();

        collect(storeOrder, 2 * SET);
        var tasks = sentToStations(batch, dish);

        var before = onHand();
        String first = tasks.getFirst().get("task_no").toString();
        act(first, "start");
        assertThat(onHand()).as("开工一份扣一份").isEqualByComparingTo(before.subtract(BigDecimal.ONE));

        var returned = returnLine(batch, foodLines(batch).getFirst(), "CANCEL");
        assertThat(returned.path("refund").path("status").asString()).as(returned.toString()).isEqualTo("SUCCEEDED");
        assertThat(returned.path("refund").path("amountMinor").asLong()).as("退一套就退一套的钱").isEqualTo(SET);
        assertThat(onHand()).as("用掉的原料不加回").isEqualByComparingTo(before.subtract(BigDecimal.ONE));
    }

    @Test
    void takeawaySetIsPaidThenEveryPortionTakesItsOwnMaterial() throws Exception {
        var dish = new FoodComplexDishNativeScenario(host).bundleWithCombo();
        var placed = place(dish, "PICKUP", Map.of("buyerNo", buyer().userNo()));
        String batch = placed.path("batchNo").asString();
        collect(placed.path("subOrderNo").asString(), 2 * SET);
        var before = onHand();
        for (var task : sentToStations(batch, dish))
            for (String step : List.of("start", "ready"))
                host.post("/biz/x/food/tasks/" + task.get("task_no") + ":" + step, Map.of("version",
                        host.taskVersion(task.get("task_no").toString()), "qty", 2, "reason", "native " + step),
                        staff, host.key());
        assertThat(onHand()).as("三份菜各两套").isEqualByComparingTo(before.subtract(new BigDecimal(6)));
        assertThat(FoodInventoryService.get().sql().queryForList("SELECT issued_qty FROM inv_demand_leaf l"
                + " JOIN inv_demand_plan p ON p.owner_id=l.owner_id AND p.plan_no=l.plan_no WHERE p.external_ref=?",
                BigDecimal.class, placed.path("orderNo").asString()))
                .hasSize(3).allSatisfy(issued -> assertThat(issued).isEqualByComparingTo("2"));
    }

    /** 点两套送单；零售还没放行就在这里停住 */
    private JsonNode place(FoodComplexDishNativeScenario.Dish dish, String fulfillment, Map<String, Object> place)
            throws Exception {
        var cart = host.post("/biz/x/food/cart/create", Map.of("storeNo", STORE, "orderSource", "POS",
                "fulfillment", fulfillment), staff, host.key()).path("cart");
        String cartNo = cart.path("cartNo").asString();
        var line = new HashMap<>(dish.line());
        line.put("qty", 2);
        host.post("/biz/x/food/cart/replace-line", Map.of("cartNo", cartNo, "sourceLineRef", "COMPLEX",
                "version", cart.path("version").asLong(), "line", line), staff, host.key());
        host.pricingConfiguration();
        host.awaitCapabilityWindow();
        long orders = orders();
        var result = host.request("POST", "/biz/x/food/batch/place", quoted(cartNo, place), staff, host.key());
        if (result.path("code").asInt() == ErrorCode.PRICING_OWNER_UNSUPPORTED.code()) {
            assertThat(orders()).as("被拒不留零售单").isEqualTo(orders);
            Assumptions.abort("零售的先付建单还不收套餐与加料");
        }
        assertThat(result.path("code").asInt()).as(result.toString()).isZero();
        return result.path("data");
    }

    private long orders() {
        return sql.queryForObject("SELECT COUNT(*) FROM ord_pay_group", Long.class);
    }

    /** 付清后受理、下达厨房，三份菜各到自己的工位 */
    private List<Map<String, Object>> sentToStations(String batch, FoodComplexDishNativeScenario.Dish dish)
            throws Exception {
        assertThat(await("ACCEPTED", "SELECT status FROM " + ind("fnb_order_batch") + " WHERE batch_no=?", batch))
                .isEqualTo("ACCEPTED");
        String root = sql.queryForObject("SELECT payment_root_no FROM " + ind("fnb_core_order_binding")
                + " WHERE batch_no=?", String.class, batch);
        host.deliver(event(root, "INV_MIRROR_ALLOCATE"), "inventory-lifecycle-svc");
        host.deliver(event(batch, "DINING_ORDER_ACCEPTED"), FoodOutboxRouting.KITCHEN_ACCEPTED_HANDLER);
        var tasks = sql.queryForList("SELECT t.task_no,t.station_no,t.qty,c.sku_no FROM " + ind("fnb_kitchen_task")
                + " t JOIN " + ind("fnb_kitchen_ticket") + " k ON k.ticket_no=t.ticket_no JOIN "
                + ind("fnb_order_component") + " c ON c.component_no=t.component_no WHERE k.batch_no=?"
                + " AND k.kind='MAKE' AND t.task_role='MAKE' ORDER BY t.task_no", batch);
        assertThat(tasks).extracting(task -> task.get("sku_no").toString())
                .containsExactlyInAnyOrderElementsOf(dish.tasks().keySet());
        assertThat(tasks).extracting(task -> task.get("station_no")).doesNotHaveDuplicates();
        assertThat(tasks).allSatisfy(task -> assertThat((BigDecimal) task.get("qty")).isEqualByComparingTo("2"));
        return tasks;
    }

    private static BigDecimal onHand() {
        return FoodInventoryService.get().sql().queryForObject("SELECT SUM(on_hand) FROM inv_stock_balance",
                BigDecimal.class);
    }
}

package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.spi.food.FoodOutboxRouting;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 先付单点套餐加组合加料：下单 → 收款（当面收、顾客线上付）→ 各工位出单 → 开工扣原料 → 退一套。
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
        boardNamesEachDish(tasks);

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

    /** 顾客扫桌码点两套、自己线上付：付清才进厨房；退一套后把剩下一套上完，订单走到完成 */
    @Test
    void customerPaysOnlineForTheSetThenOneIsRefundedAndTheOtherServed() throws Exception {
        var dish = customerSet("QR", "DINE_IN");
        var buyer = buyer();
        var session = scan(host.table(staff), buyer);
        assertThat(guestMenus(session.path("sessionNo").asString(), session.path("accessToken").asString(), buyer))
                .as("顾客看得到套餐那张餐牌").contains(dish.line().get("menuNo").toString());
        var order = customerPlace(session, buyer, List.of(twoSets(dish)));
        String batch = order.placed().path("batchNo").asString();
        String storeOrder = order.placed().path("subOrderNo").asString();
        payOnline(order);
        var tasks = sentToStations(batch, dish);

        String line = foodLines(batch).getFirst();
        var refund = returnLine(batch, line, "CANCEL").path("refund");
        assertThat(refund.path("status").asString()).as(refund.toString()).isEqualTo("SUCCEEDED");
        assertThat(refund.path("amountMinor").asLong()).as("退一套就退一套的钱").isEqualTo(SET);
        assertThat(storeOrderStatus(storeOrder)).as("还有一套没上").isNotEqualTo("COMPLETED");

        var before = onHand();
        for (var task : tasks)
            for (String step : List.of("start", "ready")) act(task.get("task_no").toString(), step);
        assertThat(onHand()).as("只扣剩下那套的三份菜").isEqualByComparingTo(before.subtract(new BigDecimal(3)));
        serve(batch, line);
        assertThat(storeOrderStatus(storeOrder)).isEqualTo("COMPLETED");
    }

    /** 顾客自己下外带、线上付：外带要等库存确认占料才受理，顾客再问一次结果就进厨房，三份菜各到自己的工位 */
    @Test
    void customerPaysOnlineForATakeawaySet() throws Exception {
        var dish = customerSet("H5", "PICKUP");
        var order = customerPickup(buyer(), List.of(twoSets(dish)));
        var settlement = payOnline(order);
        String batch = order.placed().path("batchNo").asString();
        assertThat(batchStatus(batch)).as("库存还没确认，先不受理").isEqualTo("BOUND");

        host.deliver(event(order.placed().path("orderNo").asString(), "INV_MIRROR_ALLOCATE"), "inventory-lifecycle-svc");
        var finalized = mp("/mp/x/food/settlements/" + settlement.path("settlementNo").asString() + ":finalize",
                Map.of(), order.buyer(), null);
        assertThat(finalized.path("batchStatus").asString()).as(finalized.toString()).isEqualTo("ACCEPTED");
        kitchenTasks(batch, dish);
    }

    private String batchStatus(String batch) {
        return sql.queryForObject("SELECT status FROM " + ind("fnb_order_batch") + " WHERE batch_no=?", String.class,
                batch);
    }

    private FoodComplexDishNativeScenario.Dish customerSet(String source, String fulfillment) throws Exception {
        var scenario = new FoodComplexDishNativeScenario(host);
        scenario.menuContexts = List.of(Map.of("orderSource", source, "fulfillment", fulfillment));
        var dish = scenario.bundleWithCombo();
        host.pricingConfiguration();
        host.awaitCapabilityWindow();
        return dish;
    }

    private static Map<String, Object> twoSets(FoodComplexDishNativeScenario.Dish dish) {
        var line = new HashMap<>(dish.line());
        line.put("qty", 2);
        return line;
    }

    private JsonNode payOnline(CustomerOrder order) throws Exception {
        String root = order.placed().path("orderNo").asString();
        assertThat(order.placed().path("amountMinor").asLong()).isEqualTo(2 * SET);
        assertThat(dishesInKitchen(order.placed().path("batchNo").asString())).as("没付款不进厨房").isZero();
        var settlement = settle(order);
        pay(settlement, order.buyer());
        assertThat(nearPay.markPaid(root)).as("渠道收到钱").isNotNull();
        assertThat(host.ok("GET", "/mp/order/" + root + "/pay-result", null, order.buyer().token())
                .path("status").asString()).isEqualTo("PAID");
        assertThat(sql.queryForObject("SELECT SUM(amount_minor) FROM ord_payment WHERE store_order_no=?"
                + " AND purpose='PAY' AND deleted=0", Long.class, order.placed().path("subOrderNo").asString()))
                .as("线上收的正好是两套的钱").isEqualTo(2 * SET);
        return settlement;
    }

    /** 店员点两套送单 */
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
        return submit(cartNo, place);
    }

    /** 付清后受理、下达厨房，三份菜各到自己的工位 */
    private List<Map<String, Object>> sentToStations(String batch, FoodComplexDishNativeScenario.Dish dish)
            throws Exception {
        assertThat(await("ACCEPTED", "SELECT status FROM " + ind("fnb_order_batch") + " WHERE batch_no=?", batch))
                .isEqualTo("ACCEPTED");
        String root = sql.queryForObject("SELECT payment_root_no FROM " + ind("fnb_core_order_binding")
                + " WHERE batch_no=?", String.class, batch);
        host.deliver(event(root, "INV_MIRROR_ALLOCATE"), "inventory-lifecycle-svc");
        return kitchenTasks(batch, dish);
    }

    private List<Map<String, Object>> kitchenTasks(String batch, FoodComplexDishNativeScenario.Dish dish)
            throws Exception {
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

    /** 看板上套餐的两样各写自己的菜名，带同一份的菜与份数；加料的任务照旧。 */
    private void boardNamesEachDish(List<Map<String, Object>> tasks) throws Exception {
        var bySku = new HashMap<String, JsonNode>();
        for (var made : tasks)
            for (var task : host.post("/biz/x/food/task/list", Map.of("storeNo", STORE, "stationNo",
                    made.get("station_no"), "size", 100), staff, null).path("records"))
                if (made.get("task_no").equals(task.path("taskNo").asString()))
                    bySku.put(made.get("sku_no").toString(), task);
        assertThat(bySku).hasSize(3);
        var dishes = bySku.entrySet().stream().filter(e -> e.getValue().has("componentTitle")).toList();
        assertThat(dishes).as("套餐两样，加料那个不带").hasSize(2);
        var names = dishes.stream().map(e -> e.getValue().path("componentTitle").asString()).toList();
        for (var dish : dishes) {
            // 商品名是 native + 规格号去掉 NS 前缀
            assertThat(dish.getValue().path("componentTitle").asString())
                    .startsWith("native " + dish.getKey().substring(2));
            assertThat(dish.getValue().path("componentOptionText").asString()).as("整份选的加料").startsWith("native ");
            assertThat(dish.getValue().path("bundleItems")).extracting(JsonNode::asString)
                    .containsExactlyInAnyOrderElementsOf(names);
            assertThat(dish.getValue().path("bundleQty").asInt()).isEqualTo(2);
        }
    }

    private static BigDecimal onHand() {
        return FoodInventoryService.get().sql().queryForObject("SELECT SUM(on_hand) FROM inv_stock_balance",
                BigDecimal.class);
    }
}

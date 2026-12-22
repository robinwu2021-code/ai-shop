package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 先付后吃整条链：下单 → 收款 → 受理进厨房 → 开工 → 退一道菜 → 退款。
 * 两种收款各一条（店员当面收、顾客扫桌码自己付），外加没付就撤。
 */
class FoodPrepayFlowNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }

    @Test
    void staffCollectsAtTheCounterThenCooksAndRefundsOneDish() throws Exception {
        var table = host.table(staff);
        var buyer = buyer();
        var placed = staffPlace(Map.of(), Map.of("buyerNo", buyer.userNo(),
                "tableNo", table.path("tableNo").asString()));
        String batch = placed.path("batchNo").asString();
        assertThat(placed.path("tableNo").asString()).isEqualTo(table.path("tableNo").asString());
        assertThat(dishesInKitchen(batch)).as("没付款不进厨房").isZero();

        long amount = placed.path("amountMinor").asLong();
        String storeOrder = placed.path("subOrderNo").asString();
        collect(storeOrder, amount);

        acceptPaid(batch, storeOrder);
        cookFirstLine(batch);
        refundOneDish(batch, storeOrder, amount);
    }

    @Test
    void customerScansTheTablePaysThenCooksAndRefundsOneDish() throws Exception {
        var order = customerPlace();
        var placed = order.placed();
        var buyer = order.buyer();
        String batch = placed.path("batchNo").asString();
        assertThat(dishesInKitchen(batch)).as("没付款不进厨房").isZero();

        pay(settle(order), buyer);
        String storeOrder = placed.path("subOrderNo").asString();
        String root = placed.path("orderNo").asString();
        assertThat(nearPay.markPaid(root)).as("渠道收到钱").isNotNull();
        assertThat(host.ok("GET", "/mp/order/" + root + "/pay-result", null, buyer.token()).path("status").asString())
                .isEqualTo("PAID");

        acceptPaid(batch, storeOrder);
        cookFirstLine(batch);
        refundOneDish(batch, storeOrder, placed.path("amountMinor").asLong());
    }

    /** 两道都做完、上菜：原料各扣一次，零售单随之完成，完成事件核对得上、不再扣第二次 */
    @Test
    void bothDishesAreServedAndEveryIngredientIsIssuedOnce() throws Exception {
        var placed = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
        String batch = placed.path("batchNo").asString();
        String storeOrder = placed.path("subOrderNo").asString();
        collect(storeOrder, placed.path("amountMinor").asLong());
        acceptPaid(batch, storeOrder);
        var dishes = foodLines(batch);
        for (String dish : dishes) cook(dish, batch);
        for (String task : sql.queryForList("SELECT t.task_no FROM " + ind("fnb_kitchen_task") + " t JOIN "
                + ind("fnb_kitchen_ticket") + " k ON k.ticket_no=t.ticket_no WHERE k.batch_no=? AND k.kind='MAKE'"
                + " AND t.task_role='PACK'", String.class, batch))
            for (String step : List.of("start", "ready"))
                host.post("/biz/x/food/tasks/" + task + ":" + step, Map.of("version", host.taskVersion(task), "qty", 1,
                        "reason", "native pack"), staff, host.key());

        var stock = FoodInventoryService.get().sql();
        String onHand = "SELECT SUM(on_hand) FROM inv_stock_balance";
        var cooked = stock.queryForObject(onHand, BigDecimal.class);
        var handed = host.post("/biz/x/food/batches/" + batch + ":handover", Map.of("kind", "DINE_IN", "lines",
                dishes.stream().map(dish -> Map.of("foodLineNo", dish, "qty", 1)).toList(),
                "reason", "native serve"), staff, host.key());
        assertThat(handed.path("deliveryPending").asBoolean()).as(handed.toString()).isFalse();
        assertThat(storeOrderStatus(storeOrder)).isEqualTo("COMPLETED");
        host.deliver(event(storeOrder, "SUB_ORDER_COMPLETED"), "fulfillment-stock-issue");
        assertThat(stock.queryForObject(onHand, BigDecimal.class)).as("上菜不再扣").isEqualByComparingTo(cooked);
        assertThat(stock.queryForList("SELECT issued_qty FROM inv_demand_leaf l JOIN inv_demand_plan p"
                + " ON p.owner_id=l.owner_id AND p.plan_no=l.plan_no WHERE p.external_ref=?",
                BigDecimal.class, placed.path("orderNo").asString()))
                .hasSize(2).allSatisfy(issued -> assertThat(issued).isEqualByComparingTo("1"));
    }

    @Test
    void shortIngredientsRefuseTheOrderBeforeAnyPayment() throws Exception {
        var stock = FoodInventoryService.get().sql();
        var before = stock.queryForList("SELECT id, on_hand FROM inv_stock_balance");
        long orders = sql.queryForObject("SELECT COUNT(*) FROM ord_pay_group", Long.class);
        var place = Map.<String, Object>of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString());
        stock.update("UPDATE inv_stock_balance SET on_hand=reserved");
        try {
            assertThatThrownBy(() -> staffPlace(Map.of(), place)).isInstanceOf(AssertionError.class)
                    .hasMessageContaining("20005");
        } finally {
            before.forEach(row -> stock.update("UPDATE inv_stock_balance SET on_hand=? WHERE id=?",
                    row.get("on_hand"), row.get("id")));
        }
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_pay_group", Long.class))
                .as("原料不够，不产生待付款的单").isEqualTo(orders);
    }

    @Test
    void staffCancelsAnUnpaidPrepayOrderAndTheRetailOrderCloses() throws Exception {
        var placed = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
        String batch = placed.path("batchNo").asString();
        var cancelled = host.post("/biz/x/food/batch/cancel", Map.of("batchNo", batch,
                "version", batchVersion(batch), "reason", "native cancel"), staff, host.key());
        assertThat(cancelled.path("status").asString()).isEqualTo("CANCELLED");
        assertThat(storeOrderStatus(placed.path("subOrderNo").asString())).isEqualTo("CANCELLED");
        assertThat(dishesInKitchen(batch)).isZero();

        String root = placed.path("orderNo").asString();
        var stock = FoodInventoryService.get().sql();
        assertThat(stock.queryForObject("SELECT status FROM inv_demand_plan WHERE external_ref=?", String.class, root))
                .as("下单时占的是原料").isEqualTo("HELD");
        host.deliver(event(root, "INV_MIRROR_RELEASE"), "inventory-lifecycle-svc");
        assertThat(stock.queryForObject("SELECT status FROM inv_demand_plan WHERE external_ref=?", String.class, root))
                .as("没付就撤，原料全部放回").isEqualTo("WITHDRAWN");
    }
}

package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.food.FoodOutboxRouting;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.JsonNode;

/** 外带退过一道菜，剩下的照样凭码交餐、订单走到完成，库存只扣交出去的（X53） */
@TestPropertySource(properties = "shop.food.takeaway-postpay-enabled=true")
class FoodPartialPickupNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "POSTPAY"; }

    @BeforeEach
    void matchTheRealTradeSchema() {
        dropLegacyPartyChecks();
        allowWalkInOrders();
    }

    @Test
    void prepaid() throws Exception {
        var placed = place("PREPAY");
        String batch = placed.path("batchNo").asString(), order = placed.path("subOrderNo").asString();
        collect(order, placed.path("amountMinor").asLong());
        acceptPaid(batch, order);
        assertThat(stopAndReturn(batch, foodLines(batch).getLast()).path("refund").path("status").asString())
                .isEqualTo("SUCCEEDED");
        theRestIsTaken(batch, order);
    }

    /** 还没收款就退：应收先减，收清剩下的再交餐 */
    @Test
    void returnedBeforeCollecting() throws Exception {
        var placed = place("POSTPAY");
        String batch = placed.path("batchNo").asString(), order = placed.path("subOrderNo").asString();
        toKitchen(batch);
        stopAndReturn(batch, foodLines(batch).getLast());
        assertThat(checkout(batch)).isLessThan(placed.path("amountMinor").asLong()).isPositive();
        theRestIsTaken(batch, order);
    }

    /** 收款之后才退：能交餐、库存对；点菜单停在待履约，等零售（docs/technical/零售-后付外带收款后退菜走不到完成.md） */
    @Test
    void returnedAfterCollecting() throws Exception {
        var placed = place("POSTPAY");
        String batch = placed.path("batchNo").asString(), order = placed.path("subOrderNo").asString();
        toKitchen(batch);
        checkout(batch);
        stopAndReturn(batch, foodLines(batch).getLast());
        taken(batch, order);
        assertThat(stock(batch)).isEqualTo("1/1/2");
        assertThat(storeOrderStatus(order)).isEqualTo("WAIT_FULFILL");
    }

    /** 厨房缺货停做：系统开好退菜单等店员批准。客人先取走、之后才批准，单也走到完成 */
    @Test
    void stoppedForShortageAndApprovedAfterThePickup() throws Exception {
        var placed = place("PREPAY");
        String batch = placed.path("batchNo").asString(), order = placed.path("subOrderNo").asString();
        collect(order, placed.path("amountMinor").asLong());
        acceptPaid(batch, order);
        String missing = foodLines(batch).getLast();
        act(sql.queryForObject("SELECT task_no FROM " + ind("fnb_kitchen_task") + " WHERE food_line_no=?"
                + " AND task_role='MAKE'", String.class, missing), "void");
        host.deliver(sql.queryForObject("SELECT event_no FROM sys_outbox WHERE event_type='DINING_SERVICE_EVENT'"
                + " AND payload LIKE ? AND payload LIKE '%\"action\":\"VOID\"%'"
                + " AND payload LIKE '%\"taskRole\":\"MAKE\"%'", String.class, "%" + batch + "%"),
                FoodOutboxRouting.SHORTAGE_RETURN_HANDLER);
        taken(batch, order);
        assertThat(storeOrderStatus(order)).as("缺的那道还没退钱").isEqualTo("WAIT_FULFILL");
        var refund = approve(sql.queryForObject("SELECT return_no FROM fnb_return WHERE batch_no=?", String.class,
                batch));
        assertThat(refund.path("refund").path("status").asString()).as(refund.toString()).isEqualTo("SUCCEEDED");
        completed(batch, order);
    }

    private JsonNode place(String mode) throws Exception {
        return staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("payMode", mode, "partyName", "王小姐"));
    }

    private long checkout(String batch) throws Exception {
        var bill = host.post("/biz/x/food/batch/settlement/create", Map.of("batchNo", batch, "version",
                batchVersion(batch)), staff, host.key());
        collect(bill.path("storeOrderNo").asString(), bill.path("dueMinor").asLong());
        assertThat(await("SETTLED", "SELECT status FROM fnb_settlement WHERE settlement_no=?",
                bill.path("settlementNo").asString())).isEqualTo("SETTLED");
        return bill.path("dueMinor").asLong();
    }

    private JsonNode approve(String returnNo) throws Exception {
        return host.post("/biz/x/food/return/approve", Map.of("returnNo", returnNo, "version", sql.queryForObject(
                "SELECT version FROM fnb_return WHERE return_no=?", Long.class, returnNo), "reason", "native approve"),
                staff, host.key());
    }

    private void theRestIsTaken(String batch, String order) throws Exception {
        taken(batch, order);
        completed(batch, order);
    }

    private void taken(String batch, String order) throws Exception {
        var early = takeAway(batch, order);
        assertThat(early.path("code").asInt()).as("还没做好不能交" + early).isEqualTo(ErrorCode.CONFLICT.code());
        packAndHandOver(batch, List.of(foodLines(batch).getFirst()));
        var taken = takeAway(batch, order);
        assertThat(taken.path("code").asInt()).as(taken.toString()).isZero();
    }

    private void completed(String batch, String order) throws Exception {
        assertThat(storeOrderStatus(order)).isEqualTo("COMPLETED");
        assertThat(stock(batch)).as("放回/用掉/总数").isEqualTo("1/1/2");
        String code = host.ok("GET", "/biz/order/" + order, null, staff).path("verifyCode").asString();
        if (!code.isEmpty()) takenOnlyOnce(batch, order, code);
    }

    private String stock(String batch) throws Exception {
        String root = sql.queryForObject("SELECT payment_root_no FROM " + ind("fnb_core_order_binding")
                + " WHERE batch_no=?", String.class, batch);
        return FoodInventoryService.get().sql().queryForObject("SELECT CONCAT(CAST(SUM(l.released_qty) AS SIGNED),'/',"
                + "CAST(SUM(l.issued_qty) AS SIGNED),'/',CAST(SUM(l.qty) AS SIGNED)) FROM inv_demand_leaf l JOIN "
                + "inv_demand_plan p ON p.owner_id=l.owner_id AND p.plan_no=l.plan_no WHERE p.external_ref=?",
                String.class, root);
    }
}

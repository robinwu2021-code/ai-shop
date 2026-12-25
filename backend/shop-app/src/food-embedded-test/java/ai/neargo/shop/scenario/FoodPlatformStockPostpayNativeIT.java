package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 后付与店员代客外带（首店-库存归谁管 §4 第 2、3 条） */
@TestPropertySource(properties = "shop.food.takeaway-postpay-enabled=true")
class FoodPlatformStockPostpayNativeIT extends FoodPlatformStockNativeSupport {
    @Override String payPolicy() { return "POSTPAY"; }

    @BeforeEach
    void matchTheRealTradeSchema() {
        dropLegacyPartyChecks();
        allowWalkInOrders();
    }

    private String openTable() throws Exception {
        return host.post("/biz/x/food/stores/" + STORE + "/checks", host.openBody(host.table(staff)), staff, host.key())
                .path("check").path("checkNo").asString();
    }

    @Test
    void tableEatsPaysAndReturnsOneDish() throws Exception {
        withUntrackedDishAndNoStock(() -> {
            String check = openTable();
            String batch = staffPlace(Map.of("checkNo", check), Map.of()).path("batchNo").asString();
            toKitchen(batch);
            cookAndServeUntracked(batch);
            var settlement = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", check), staff, host.key());
            collect(settlement.path("storeOrderNo").asString(), settlement.path("dueMinor").asLong());
            assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", check))
                    .isEqualTo("CLOSED");
            var refund = stopAndReturn(batch, foodLines(batch).getLast()).path("refund");
            assertThat(refund.path("status").asString()).as(refund.toString()).isEqualTo("SUCCEEDED");
        });
    }

    @Test
    void walkInTakeawayIsPaidAndPickedUp() throws Exception {
        withUntrackedDishAndNoStock(() -> {
            var placed = staffPlace(Map.of("fulfillment", "PICKUP"),
                    Map.of("payMode", "PREPAY", "partyName", "王小姐"));
            String batch = placed.path("batchNo").asString(), order = placed.path("subOrderNo").asString();
            collect(order, placed.path("amountMinor").asLong());
            accepted(batch);
            for (String role : List.of("MAKE", "PACK"))
                for (String task : sql.queryForList("SELECT t.task_no FROM " + ind("fnb_kitchen_task") + " t JOIN "
                        + ind("fnb_order_line") + " l ON l.food_line_no=t.food_line_no WHERE l.batch_no=?"
                        + " AND t.task_role=?", String.class, batch, role)) {
                    act(task, "start");
                    act(task, "ready");
                }
            var lines = foodLines(batch).stream().map(dish -> Map.of("foodLineNo", dish, "qty", 1)).toList();
            host.post("/biz/x/food/batch/confirm-packing", Map.of("batchNo", batch, "lines", lines, "reason", "native"),
                    staff, host.key());
            host.post("/biz/x/food/batch/handover", Map.of("batchNo", batch, "kind", "PICKUP", "lines", lines,
                    "reason", "native"), staff, host.key());
            String code = host.ok("GET", "/biz/order/" + order, null, staff).path("verifyCode").asString();
            host.post("/biz/x/food/batch/verify-pickup", Map.of("batchNo", batch, "expectedVersion",
                    sql.queryForObject("SELECT version FROM ord_store_order WHERE store_order_no=?", Long.class, order),
                    "verifyCode", code), staff, host.key());
            assertThat(storeOrderStatus(order)).isEqualTo("COMPLETED");
        });
    }

    /** 先付、后付外带各退一道：剩下的凭码取走，单走到完成（X53） */
    @Test
    void takeawayWithOneDishReturnedIsStillPickedUp() throws Exception {
        for (String mode : List.of("PREPAY", "POSTPAY"))
            withUntrackedDishAndNoStock(() -> {
                var placed = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("payMode", mode, "partyName", "王小姐"));
                String batch = placed.path("batchNo").asString(), order = placed.path("subOrderNo").asString();
                if ("PREPAY".equals(mode)) {
                    collect(order, placed.path("amountMinor").asLong());
                    accepted(batch);
                } else {
                    toKitchen(batch);
                }
                stopAndReturn(batch, foodLines(batch).getLast());
                if ("POSTPAY".equals(mode)) {
                    var bill = host.post("/biz/x/food/batch/settlement/create", Map.of("batchNo", batch, "version",
                            batchVersion(batch)), staff, host.key());
                    collect(bill.path("storeOrderNo").asString(), bill.path("dueMinor").asLong());
                }
                packAndHandOver(batch, List.of(foodLines(batch).getFirst()));
                var taken = takeAway(batch, order);
                assertThat(taken.path("code").asInt()).as(mode + taken).isZero();
                assertThat(storeOrderStatus(order)).as(mode).isEqualTo("COMPLETED");
            });
    }

    @Test
    void aCountedDishIsRefusedByNameAtTheTableAndForTakeaway() throws Exception {
        stockedAtThePlatform(() -> {
            refusedWithItsName(Map.of("checkNo", openTable()), Map.of());
            refusedWithItsName(Map.of("fulfillment", "PICKUP"), Map.of("payMode", "PREPAY", "partyName", "王小姐"));
        });
    }
}

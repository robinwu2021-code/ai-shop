package ai.neargo.shop.scenario;

import ai.neargo.shop.common.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 店员后付外带的整链。开关缺省关着（shop.food.takeaway-postpay-enabled），只在这个类里打开 */
@TestPropertySource(properties = "shop.food.takeaway-postpay-enabled=true")
class FoodTakeawayPostpayNativeIT extends FoodPayFlowNativeSupport {
    @Override
    String payPolicy() { return "POSTPAY"; }

    @Test
    void unpaidPickupIsStoppedReleasedAndStaysOwed() throws Exception {
        dropLegacyPartyChecks();
        allowWalkInOrders();
        var placed = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "王小姐"));
        String batch = placed.path("batchNo").asString(), storeOrder = placed.path("subOrderNo").asString();
        long due = placed.path("amountMinor").asLong();
        toKitchen(batch);
        packAndHandOver(batch);
        // 临时：零售还不给后付单发取餐码，手工补一个，只为验后半段
        sql.update("UPDATE ord_store_order SET verify_code='731905' WHERE store_order_no=? AND verify_code IS NULL",
                storeOrder);
        String code = host.ok("GET", "/biz/order/" + storeOrder, null, staff).path("verifyCode").asString();
        var pickup = Map.of("batchNo", batch, "expectedVersion", sql.queryForObject(
                "SELECT version FROM ord_store_order WHERE store_order_no=?", Long.class, storeOrder), "verifyCode", code);

        var stopped = host.request("POST", "/biz/x/food/batch/verify-pickup", pickup, staff, host.key());
        assertThat(stopped.path("code").asInt()).as(stopped.toString()).isEqualTo(ErrorCode.FOOD_PICKUP_UNPAID.code());
        assertThat(stopped.path("data").path("dueMinor").asLong()).isEqualTo(due);

        // 码输错了：没交餐，也不留放行记录
        var wrong = new java.util.HashMap<String, Object>(pickup);
        wrong.putAll(Map.of("verifyCode", "000000", "allowUnpaid", true, "reason", "熟客晚点付"));
        assertThat(host.request("POST", "/biz/x/food/batch/verify-pickup", wrong, staff, host.key()).path("code").asInt())
                .isNotZero();
        assertThat(owed(batch).path("release").isMissingNode()).isTrue();

        var release = new java.util.HashMap<String, Object>(pickup);
        release.put("allowUnpaid", true);
        release.put("reason", "熟客晚点付");
        host.post("/biz/x/food/batch/verify-pickup", release, staff, host.key());

        var owed = owed(batch);
        assertThat(owed.path("dueMinor").asLong()).isEqualTo(due);
        assertThat(owed.path("pickedUp").asBoolean()).isTrue();
        assertThat(owed.path("release").path("reason").asString()).isEqualTo("熟客晚点付");
        var payment = host.post("/biz/x/food/batch/get", Map.of("batchNo", batch), staff, host.key())
                .path("pickupPayment");
        assertThat(payment.path("dueMinor").asLong()).as(payment.toString()).isEqualTo(due);
        assertThat(payment.path("collected").asBoolean()).isFalse();

        var cancelled = host.post("/biz/x/food/batch/unpaid-pickup/cancel", Map.of("batchNo", batch, "version",
                owed.path("version").asLong(), "reason", "收不到了"), staff, host.key());
        assertThat(cancelled.path("unpaidMinor").asLong()).isEqualTo(due);
        assertThat(owed(batch)).isNull();
    }

    /** 零售现在不收餐饮的自取单：结帐单当场取消，钱仍记着没收，再收一次、作废都不受影响。零售放行后改成收清 */
    @Test
    void checkoutWaitsForRetailToAcceptPickupOrders() throws Exception {
        dropLegacyPartyChecks();
        allowWalkInOrders();
        String batch = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "李先生")).path("batchNo").asString();
        long before = owed(batch).path("dueMinor").asLong();
        var trial = host.post("/biz/x/food/batch/settlement/quote", Map.of("batchNo", batch, "version",
                owed(batch).path("version").asLong(), "activityMode", "AUTO", "manual",
                Map.of("kind", "PERCENT", "payableRateBp", 5000, "reason", "等太久")), staff, host.key());
        assertThat(trial.path("batchNo").asString()).isEqualTo(batch);
        assertThat(trial.path("dueMinor").asLong()).as(trial.toString()).isPositive().isLessThan(before);
        assertThat(owed(batch).path("dueMinor").asLong()).as("试算不改应收").isEqualTo(before);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM fnb_settlement WHERE quote_ref=?", Long.class,
                "BATCH:" + batch)).isZero();
        var refused = host.request("POST", "/biz/x/food/batch/settlement/create", Map.of("batchNo", batch, "version",
                owed(batch).path("version").asLong()), staff, host.key());
        assertThat(refused.path("code").asInt()).as(refused.toString()).isNotZero();
        assertThat(sql.queryForObject("SELECT status FROM fnb_settlement WHERE quote_ref=?", String.class,
                "BATCH:" + batch)).isEqualTo("CANCELLED");
        long due = owed(batch).path("dueMinor").asLong();
        assertThat(due).isPositive();

        // 门店订单还没建成，没人付得了：日结列为未收，确认后能关，不会卡死
        var day = java.time.LocalDate.now(java.time.ZoneOffset.UTC).minusDays(11);
        moveToEndedDay(day, java.util.List.of(batch), java.util.List.of());
        var preview = previewDay(day);
        assertThat(unresolved(preview, "issues")).isEmpty();
        assertThat(unresolved(preview, "uncollected")).containsExactly(Map.entry(batch, "PICKUP_UNPAID"));
        assertThat(preview.path("report").path("money").path("uncollectedMinor").asLong()).isEqualTo(due);
        assertThat(signDay(preview, false).path("code").asInt()).isEqualTo(ErrorCode.FOOD_DAY_UNCOLLECTED.code());
        assertThat(signDay(preview, true).path("code").asInt()).isZero();
    }

    private tools.jackson.databind.JsonNode owed(String batch) throws Exception {
        for (var row : host.post("/biz/x/food/batch/unpaid-pickup/list", Map.of("storeNo", STORE), staff, host.key())
                .path("records"))
            if (batch.equals(row.path("batchNo").asString())) return row;
        return null;
    }
}

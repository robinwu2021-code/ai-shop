package ai.neargo.shop.scenario;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.spi.FoodDeviceRefresh;
import ai.neargo.shop.food.spi.FoodDeviceRefresh.Signal;
import ai.neargo.shop.spi.food.FoodOutboxRouting;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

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
        var pickup = pickup(batch, storeOrder);

        var stopped = host.request("POST", "/biz/x/food/batch/verify-pickup", pickup, staff, host.key());
        assertThat(stopped.path("code").asInt()).as(stopped.toString()).isEqualTo(ErrorCode.FOOD_PICKUP_UNPAID.code());
        assertThat(stopped.path("data").path("dueMinor").asLong()).isEqualTo(due);

        // 码输错了：没交餐，也不留放行记录
        var wrong = new HashMap<String, Object>(pickup);
        wrong.putAll(Map.of("verifyCode", "000000", "allowUnpaid", true, "reason", "熟客晚点付"));
        assertThat(host.request("POST", "/biz/x/food/batch/verify-pickup", wrong, staff, host.key()).path("code").asInt())
                .isNotZero();
        assertThat(owed(batch).path("release").isMissingNode()).isTrue();

        var release = new HashMap<String, Object>(pickup);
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

    /** 建收款单、收清：点菜单记为已付，待收清单里没有了，凭取餐码取走 */
    @Test
    void checkoutCollectsThePickupAndTheCodeHandsItOver() throws Exception {
        dropLegacyPartyChecks();
        allowWalkInOrders();
        var placed = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "李先生"));
        String batch = placed.path("batchNo").asString(), storeOrder = placed.path("subOrderNo").asString();
        long before = owed(batch).path("dueMinor").asLong();
        var trial = host.post("/biz/x/food/batch/settlement/quote", Map.of("batchNo", batch, "version",
                owed(batch).path("version").asLong(), "activityMode", "AUTO", "manual",
                Map.of("kind", "PERCENT", "payableRateBp", 5000, "reason", "等太久")), staff, host.key());
        assertThat(trial.path("batchNo").asString()).isEqualTo(batch);
        assertThat(trial.path("dueMinor").asLong()).as(trial.toString()).isPositive().isLessThan(before);
        assertThat(owed(batch).path("dueMinor").asLong()).as("试算不改应收").isEqualTo(before);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM fnb_settlement WHERE quote_ref=?", Long.class,
                "BATCH:" + batch)).isZero();

        var settlement = host.post("/biz/x/food/batch/settlement/create", Map.of("batchNo", batch, "version",
                owed(batch).path("version").asLong()), staff, host.key());
        long due = settlement.path("dueMinor").asLong();
        assertThat(due).isEqualTo(before);
        String bill = settlement.path("storeOrderNo").asString();
        assertThat(bill).as("收款单是另一张门店订单").isNotBlank().isNotEqualTo(storeOrder);
        collect(bill, due);
        assertThat(await("SETTLED", "SELECT status FROM fnb_settlement WHERE settlement_no=?",
                settlement.path("settlementNo").asString())).isEqualTo("SETTLED");
        assertThat(sql.queryForObject("SELECT pay_state FROM ord_store_order WHERE store_order_no=?", String.class,
                storeOrder)).as("点菜单跟着记为已付").isEqualTo("PAID");
        assertThat(storeOrderStatus(bill)).isEqualTo("COMPLETED");
        assertThat(owed(batch)).as("收清就不在待收清单里").isNull();

        toKitchen(batch);
        packAndHandOver(batch);
        var picked = host.post("/biz/x/food/batch/verify-pickup", pickup(batch, storeOrder), staff, host.key());
        assertThat(picked.path("batchNo").asString()).isEqualTo(batch);
        assertThat(storeOrderStatus(storeOrder)).isEqualTo("COMPLETED");
        var payment = host.post("/biz/x/food/batch/get", Map.of("batchNo", batch), staff, host.key())
                .path("pickupPayment");
        assertThat(payment.path("collected").asBoolean()).as(payment.toString()).isTrue();
        assertThat(payment.path("pickedUp").asBoolean()).isTrue();
        takenOnlyOnce(batch, storeOrder, String.valueOf(pickup(batch, storeOrder).get("verifyCode")));
        collectedOnce(bill, due);
        var again = host.request("POST", "/biz/x/food/batch/settlement/create", Map.of("batchNo", batch, "version",
                batchVersion(batch)), staff, host.key());
        assertThat(again.path("data").path("storeOrderNo").asString("")).as("收过的不再建第二张收款单" + again)
                .isIn("", bill);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM fnb_settlement WHERE quote_ref=?", Long.class,
                "BATCH:" + batch)).isOne();
    }

    /** 外带没有桌也没有预点单：受理、出品进度各让店员端刷新一次，信号不带单号桌号 */
    @Test
    void aPickupRefreshesTheStaffScreensOnAcceptanceAndProgress() throws Exception {
        dropLegacyPartyChecks();
        allowWalkInOrders();
        String batch = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "周小姐"))
                .path("batchNo").asString();
        toKitchen(batch);
        cookFirstLine(batch);
        // 同一个任务的事件按顺序投递，取最早那条
        String progress = sql.queryForObject("SELECT event_no FROM sys_outbox WHERE event_type='DINING_SERVICE_EVENT'"
                + " AND payload LIKE ? ORDER BY id LIMIT 1", String.class, "%" + batch + "%");
        for (String event : List.of(event(batch, "DINING_ORDER_ACCEPTED"), progress)) {
            var seen = new CopyOnWriteArrayList<Signal>();
            try (var ignored = context.getBean(FoodDeviceRefresh.class).listen(seen::add)) {
                host.deliver(event, FoodOutboxRouting.TABLE_SYNC_HANDLER);
            }
            assertThat(seen).as(event).filteredOn(s -> FoodDeviceRefresh.TABLE.equals(s.kind())).isNotEmpty()
                    .allSatisfy(s -> assertThat(s.refs()).isEmpty());
        }
    }

    /** 没收款的作废：不能再收，也不再列为待收 */
    @Test
    void aWrittenOffPickupCanNoLongerBeCollected() throws Exception {
        dropLegacyPartyChecks();
        allowWalkInOrders();
        String batch = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "陈小姐"))
                .path("batchNo").asString();
        var owed = owed(batch);
        var cancelled = host.post("/biz/x/food/batch/unpaid-pickup/cancel", Map.of("batchNo", batch, "version",
                owed.path("version").asLong(), "reason", "客人没来"), staff, host.key());
        assertThat(cancelled.path("unpaidMinor").asLong()).isEqualTo(owed.path("dueMinor").asLong()).isPositive();
        assertThat(owed(batch)).isNull();
        var refused = host.request("POST", "/biz/x/food/batch/settlement/create", Map.of("batchNo", batch, "version",
                owed.path("version").asLong()), staff, host.key());
        assertThat(refused.path("code").asInt()).as(refused.toString()).isNotZero();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM fnb_settlement WHERE quote_ref=?", Long.class,
                "BATCH:" + batch)).isZero();
    }

    /** 隔天还没收的：日结列为未收，确认后能关 */
    @Test
    void anUncollectedPickupIsConfirmedAtDayClose() throws Exception {
        dropLegacyPartyChecks();
        allowWalkInOrders();
        String batch = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "林先生"))
                .path("batchNo").asString();
        long due = owed(batch).path("dueMinor").asLong();
        assertThat(due).isPositive();
        var day = LocalDate.now(ZoneOffset.UTC).minusDays(11);
        moveToEndedDay(day, List.of(batch), List.of());
        var preview = previewDay(day);
        assertThat(unresolved(preview, "issues")).isEmpty();
        assertThat(unresolved(preview, "uncollected")).containsExactly(Map.entry(batch, "PICKUP_UNPAID"));
        assertThat(preview.path("report").path("money").path("uncollectedMinor").asLong()).isEqualTo(due);
        assertThat(signDay(preview, false).path("code").asInt()).isEqualTo(ErrorCode.FOOD_DAY_UNCOLLECTED.code());
        assertThat(signDay(preview, true).path("code").asInt()).isZero();
    }

    /** 散客没有会员端可看，取餐码由店员从订单详情告诉他 */
    private Map<String, Object> pickup(String batch, String storeOrder) throws Exception {
        String code = host.ok("GET", "/biz/order/" + storeOrder, null, staff).path("verifyCode").asString();
        assertThat(code).matches("[0-9]{6}");
        return Map.of("batchNo", batch, "expectedVersion", sql.queryForObject(
                "SELECT version FROM ord_store_order WHERE store_order_no=?", Long.class, storeOrder),
                "verifyCode", code);
    }

    private JsonNode owed(String batch) throws Exception {
        for (var row : host.post("/biz/x/food/batch/unpaid-pickup/list", Map.of("storeNo", STORE), staff, host.key())
                .path("records"))
            if (batch.equals(row.path("batchNo").asString())) return row;
        return null;
    }
}

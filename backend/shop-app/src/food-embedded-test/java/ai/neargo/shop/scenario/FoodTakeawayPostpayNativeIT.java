package ai.neargo.shop.scenario;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.spi.FoodDeviceRefresh;
import ai.neargo.shop.food.spi.FoodDeviceRefresh.Signal;
import ai.neargo.shop.food.service.support.WrittenOffKitchenStop;
import ai.neargo.shop.spi.food.FoodOutboxRouting;
import ai.neargo.shop.trade.order.projection.StoreOrderProjectionJob;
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

/** 店员后付外带的整链。开关缺省关着（shop.food.takeaway-postpay-enabled），只在这个类里打开；退菜单要打印开着才有 */
@TestPropertySource(properties = {"shop.food.takeaway-postpay-enabled=true", "shop.print.enabled=true"})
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
        assertThat(retailTraded(batch)).as("零售给报表的成交等于实收").isEqualTo(due);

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

    /** 进了厨房再作废：没做的那道连打包一起停，店员端刷新、厨房出一张退菜单；在做的那道不动；重送不停两次 */
    @Test
    void writingOffAPickupStopsTheDishNotYetStarted() throws Exception {
        dropLegacyPartyChecks();
        allowWalkInOrders();
        String batch = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "吴小姐"))
                .path("batchNo").asString();
        toKitchen(batch);
        cookFirstLine(batch);
        String cooked = foodLines(batch).getFirst(), waiting = foodLines(batch).getLast();
        var request = Map.of("batchNo", batch, "version", owed(batch).path("version").asLong(), "reason", "客人没来");
        String key = host.key(), path = "/biz/x/food/batch/unpaid-pickup/cancel";
        var cancelled = host.post(path, request, staff, key);

        assertThat(voided(waiting)).as("菜和打包").hasSizeGreaterThan(1).allMatch(qty -> qty == 1);
        assertThat(voided(cooked)).as("做好的那道").containsOnly(0L);
        String stop = "SELECT event_no FROM sys_outbox WHERE event_type='DINING_SERVICE_EVENT' AND payload LIKE ?"
                + " AND payload LIKE '%\"action\":\"VOID\"%' AND payload LIKE '%\"taskRole\":\"MAKE\"%'";
        var stops = sql.queryForList(stop, String.class, "%" + batch + "%");
        assertThat(stops).hasSize(1);
        var seen = new CopyOnWriteArrayList<Signal>();
        try (var ignored = context.getBean(FoodDeviceRefresh.class).listen(seen::add)) {
            host.deliver(stops.getFirst(), FoodOutboxRouting.TABLE_SYNC_HANDLER);
            host.deliver(stops.getFirst(), "food-kds-business-events-v1");
        }
        // 停做也会走「缺货停做」那一路：已经有退菜对应，不能再生成一张
        host.deliver(stops.getFirst(), FoodOutboxRouting.SHORTAGE_RETURN_HANDLER);
        assertThat(seen).extracting(Signal::kind).contains(FoodDeviceRefresh.TABLE, FoodDeviceRefresh.KITCHEN);
        host.deliver(stops.getFirst(), "food-print-v1");
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_print_fact")
                + " WHERE source_type='KITCHEN_VOID' AND source_no=(SELECT JSON_UNQUOTE(JSON_EXTRACT(payload,"
                + "'$.eventNo')) FROM sys_outbox WHERE event_no=?)", Long.class, stops.getFirst())).isOne();

        String stock = givenBack(batch);
        assertThat(stock).as("放回/用掉/总数：停掉的一份放回，做好的那份不放").isEqualTo("1/1/2");
        assertThat(host.post(path, request, staff, key)).isEqualTo(cancelled);
        assertThat(context.getBean(WrittenOffKitchenStop.class).recover(200)).as("停完了不用补").isZero();
        assertThat(givenBack(batch)).isEqualTo(stock);
        assertThat(voided(waiting)).allMatch(qty -> qty == 1);
        assertThat(sql.queryForList(stop, String.class, "%" + batch + "%")).isEqualTo(stops);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM fnb_return WHERE batch_no=?", Long.class, batch)).isOne();
    }

    /** 先退过一道再作废：两次一共放回两份，不多不少 */
    @Test
    void writingOffAfterReturningADishGivesBackOnlyTheRest() throws Exception {
        dropLegacyPartyChecks();
        allowWalkInOrders();
        String batch = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "陈小姐"))
                .path("batchNo").asString();
        toKitchen(batch);
        stopAndReturn(batch, foodLines(batch).getFirst());
        assertThat(givenBack(batch)).isEqualTo("1/0/2");
        host.post("/biz/x/food/batch/unpaid-pickup/cancel", Map.of("batchNo", batch, "version",
                owed(batch).path("version").asLong(), "reason", "客人没来"), staff, host.key());
        assertThat(givenBack(batch)).isEqualTo("2/0/2");
        for (String dish : foodLines(batch)) assertThat(voided(dish)).allMatch(qty -> qty == 1);
    }

    /** 这张单占的库存：放回/用掉/总数 */
    private String givenBack(String batch) throws Exception {
        String root = sql.queryForObject("SELECT payment_root_no FROM " + ind("fnb_core_order_binding")
                + " WHERE batch_no=?", String.class, batch);
        return FoodInventoryService.get().sql().queryForObject("SELECT CONCAT(CAST(SUM(l.released_qty) AS SIGNED),'/',"
                + "CAST(SUM(l.issued_qty) AS SIGNED),'/',CAST(SUM(l.qty) AS SIGNED)) FROM inv_demand_leaf l JOIN "
                + "inv_demand_plan p ON p.owner_id=l.owner_id AND p.plan_no=l.plan_no WHERE p.external_ref=?",
                String.class, root);
    }

    private List<Long> voided(String dish) {
        return sql.queryForList("SELECT CAST(void_qty AS SIGNED) FROM " + ind("fnb_kitchen_task")
                + " WHERE food_line_no=?", Long.class, dish);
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
        assertThat(retailTraded(batch)).as("坏帐不是成交").isZero();
        assertThat(payStateAfterSweep(batch)).isEqualTo("CANCELLED");
    }

    /** 没收款就全退光的：没有应收，点菜单也不再算未付 */
    @Test
    void aPickupReturnedInFullIsNoLongerUnpaid() throws Exception {
        dropLegacyPartyChecks();
        allowWalkInOrders();
        String batch = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "郑小姐"))
                .path("batchNo").asString();
        toKitchen(batch);
        var dishes = foodLines(batch);
        stopAndReturn(batch, dishes.getFirst());
        assertThat(payStateAfterSweep(batch)).as("还有一道没收").isEqualTo("UNPAID");
        stopAndReturn(batch, dishes.getLast());
        assertThat(owed(batch)).isNull();
        assertThat(payStateAfterSweep(batch)).isEqualTo("CANCELLED");
    }

    /** 零售补扫一轮之后，这批的点菜单记成什么 */
    private String payStateAfterSweep(String batch) {
        var swept = context.getAutowireCapableBeanFactory().createBean(StoreOrderProjectionJob.class).run(null);
        assertThat(swept.error()).as(swept.toString()).isNull();
        return sql.queryForObject("SELECT s.pay_state FROM ord_store_order s JOIN " + ind("fnb_core_order_binding")
                + " b ON b.store_order_no=s.store_order_no WHERE b.batch_no=?", String.class, batch);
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

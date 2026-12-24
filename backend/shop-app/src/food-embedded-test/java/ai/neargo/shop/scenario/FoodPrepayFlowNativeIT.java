package ai.neargo.shop.scenario;

import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.food.service.FoodMaintenanceService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

/**
 * 先付后吃整条链：下单 → 收款 → 受理进厨房 → 开工 → 退一道菜 → 退款。
 * 两种收款各一条（店员当面收、顾客扫桌码自己付），外加没付就撤。
 */
class FoodPrepayFlowNativeIT extends FoodPayFlowNativeSupport {
    @Autowired FoodMaintenanceService maintenance;

    @Override String payPolicy() { return "PREPAY"; }

    /** 十几条用例共用一份备料，每条先补一些 */
    @BeforeEach
    void moreMaterial() {
        var stock = FoodInventoryService.get();
        for (String item : stock.sql().queryForList("SELECT DISTINCT item_id FROM inv_stock_balance", String.class))
            stock.receive("M0001", STORE, item, 100);
    }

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
        assertThat(newOrderNotices(storeOrder)).containsExactly("有新的內用單，請備餐");
        cookFirstLine(batch);
        refundOneDish(batch, storeOrder, amount);
    }

    /** 有改价权限的人自己打折，不用授权单：零售要收到他的员工号才建单 */
    @Test
    void whoeverMayRepriceDiscountsAPrepaidOrderHimself() throws Exception {
        // 人工折扣没有权益编号；旧迁移链的分摊表这一列不许空，正式库许
        assumeTrue(FoodSplitDatabases.real(), "要在正式结构上跑（FOOD_CHAIN_REAL_STRUCTURE=true）");
        var place = Map.<String, Object>of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString());
        long full = staffPlace(Map.of(), place).path("amountMinor").asLong();

        var body = quoted(staffCart(Map.of()), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()), Map.of("selection",
                Map.of("manual", Map.of("kind", "AMOUNT", "amountMinor", 500, "reason", "等太久"))));
        var placed = host.post("/biz/x/food/batch/place", body, staff, host.key());
        String storeOrder = placed.path("subOrderNo").asString();
        long due = placed.path("amountMinor").asLong();
        assertThat(due).isEqualTo(full - 500);
        assertThat(sql.queryForList("SELECT JSON_UNQUOTE(JSON_EXTRACT(evidence_snapshot,'$.approvedBy'))"
                + " FROM ord_price_quote_allocation WHERE quote_no=? AND"
                + " JSON_EXTRACT(evidence_snapshot,'$.approvedBy') IS NOT NULL", String.class, body.get("quoteNo")))
                .as("零售记下是哪位员工").isNotEmpty().containsOnly("SF-M0001");
        collect(storeOrder, due);
        acceptPaid(placed.path("batchNo").asString(), storeOrder);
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

    /** 从下单走到关帐：当面收、顾客自己付、付清后退一道都算处理完；没付的那单拦住，取消后能关；数与零售对得上 */
    @Test
    void prepaidDayClosesAndAgreesWithRetail() throws Exception {
        var before = retailMoney();
        var counter = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
        String first = counter.path("batchNo").asString();
        long amount = counter.path("amountMinor").asLong();
        collect(counter.path("subOrderNo").asString(), amount);
        acceptPaid(first, counter.path("subOrderNo").asString());
        cookFirstLine(first);
        refundOneDish(first, counter.path("subOrderNo").asString(), amount);

        var order = customerPlace();
        String second = order.placed().path("batchNo").asString();
        pay(settle(order), order.buyer());
        String root = order.placed().path("orderNo").asString();
        assertThat(nearPay.markPaid(root)).isNotNull();
        assertThat(host.ok("GET", "/mp/order/" + root + "/pay-result", null, order.buyer().token()).path("status")
                .asString()).isEqualTo("PAID");
        acceptPaid(second, order.placed().path("subOrderNo").asString());

        String unpaid = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString())).path("batchNo").asString();
        var day = LocalDate.now(ZoneOffset.UTC).minusDays(5);
        moveToEndedDay(day, List.of(first, second, unpaid), List.of());
        assertThat(unresolved(previewDay(day), "issues")).containsExactly(Map.entry(unpaid, "PREPAY_UNPAID"));
        host.post("/biz/x/food/batch/cancel", Map.of("batchNo", unpaid, "version", batchVersion(unpaid),
                "reason", "native cancel"), staff, host.key());

        var money = closeDay(day).path("money");
        long refunded = amount / 2 / 100 * 100;
        assertThat(money.path("collectedMinor").asLong()).isEqualTo(amount + order.placed().path("amountMinor").asLong());
        assertThat(money.path("refundedMinor").asLong()).isEqualTo(refunded);
        assertThat(retailMoney().since(before)).isEqualTo(new Retail(money.path("collectedMinor").asLong(), refunded));

        // 关了帐再退那天的另一道：那天不变，算在今天，看得出是退哪天的单
        String returnNo = stopAndReturn(first, foodLines(first).getFirst()).path("returnNo").asString();
        assertThat(reportOf(day).path("money")).isEqualTo(money);
        long late = 0;
        for (int offset = -1; offset <= 1; offset++) {
            var report = reportOf(LocalDate.now(ZoneOffset.UTC).plusDays(offset));
            for (var issue : report.path("lateRefunded")) {
                if (!returnNo.equals(issue.path("sourceRef").asString())) continue;
                assertThat(issue.path("businessDate").asString()).isEqualTo(day.toString());
                assertThat(report.path("money").path("refundedMinor").asLong())
                        .isGreaterThanOrEqualTo(report.path("money").path("lateRefundedMinor").asLong());
                late += issue.path("amountMinor").asLong();
            }
        }
        assertThat(late).as("只算在退的那一天").isEqualTo(retailMoney().since(before).refunded() - refunded);
    }

    private JsonNode reportOf(LocalDate day) throws Exception {
        return host.post("/biz/x/food/business-day/report/get", Map.of("businessDate", day.toString(), "currency", "TWD"),
                staff, host.key());
    }

    /** 没有会员号的客人：店员选桌代下、当面收，照样进厨房、退得了；线上付款不对这种单开放 */
    @Test
    void walkInPaysTheStaffWithoutAMemberNumber() throws Exception {
        dropLegacyPartyChecks();
        allowWalkInOrders();
        String tableNo = host.table(staff).path("tableNo").asString();
        for (var place : List.<Map<String, Object>>of(Map.of("tableNo", tableNo), Map.of())) {
            var placed = staffPlace(Map.of(), place);
            String batch = placed.path("batchNo").asString();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_order_batch") + " WHERE batch_no=?"
                    + " AND buyer_no IS NULL AND party_no IS NOT NULL", Long.class, batch)).isOne();
            assertThat(dishesInKitchen(batch)).as("没付款不进厨房").isZero();
            String storeOrder = placed.path("subOrderNo").asString();
            long amount = placed.path("amountMinor").asLong();
            var stranger = buyer();
            assertThatThrownBy(() -> settle(new CustomerOrder(placed, "0".repeat(64), stranger)))
                    .isInstanceOf(AssertionError.class);
            collect(storeOrder, amount);
            acceptPaid(batch, storeOrder);
            cookFirstLine(batch);
            refundOneDish(batch, storeOrder, amount);
        }
    }

    /** 先付桌：下单占桌，顾客能叫人，时长到了转待清，店员确认才空闲；占用留历史 */
    @Test
    void prepayTableIsOccupiedThenWaitsForCleaning() throws Exception {
        var order = customerPlace();
        String batch = order.placed().path("batchNo").asString();
        String tableNo = order.placed().path("tableNo").asString();
        assertThat(turnover(tableNo)).isEqualTo("IN_USE");
        String storeOrder = order.placed().path("subOrderNo").asString();
        collect(storeOrder, order.placed().path("amountMinor").asLong());
        acceptPaid(batch, storeOrder);

        var past = LocalDateTime.now(ZoneOffset.UTC).minusHours(2);
        sql.update("UPDATE " + ind("fnb_order_batch") + " SET accepted_at=? WHERE batch_no=?", past, batch);
        sql.update("UPDATE " + ind("fnb_table_occupancy") + " SET started_at=? WHERE table_no=?",
                past.minusMinutes(5), tableNo);
        maintenance.run(FoodMaintenanceService.Task.TABLE_RECOVERY, 100);
        assertThat(turnover(tableNo)).isEqualTo("TO_CLEAN");
        assertThat(clean(tableNo)).isEqualTo("IDLE");
        var history = host.post("/biz/x/food/table/occupancy/list", Map.of("tableNo", tableNo,
                "from", Instant.now().minus(1, ChronoUnit.DAYS).toString(), "page", 1, "size", 20), staff, host.key())
                .path("records");
        assertThat(history).hasSize(1);
        assertThat(history.get(0).path("sourceKind").asString()).isEqualTo("PREPAY");
        assertThat(history.get(0).path("sourceNo").asString()).isEqualTo(batch);
        assertThat(history.get(0).path("endReason").asString()).isEqualTo("EXPIRED");
    }

    /** 客人提早离开：店员清台后桌一直空闲，后台扫描、旧单补付都不再占上；新客人能入桌，看不到上一桌的车和单 */
    @Test
    void tableCleanedEarlyStaysFreeForTheNextGuest() throws Exception {
        var table = host.table(staff);
        String tableNo = table.path("tableNo").asString();
        var leaver = buyer();
        var old = scan(table, leaver);
        var paid = customerPlace(old, leaver).placed();
        collect(paid.path("subOrderNo").asString(), paid.path("amountMinor").asLong());
        acceptPaid(paid.path("batchNo").asString(), paid.path("subOrderNo").asString());
        var unpaid = customerPlace(old, leaver).placed();
        var oldCart = tableCart(old, leaver);

        var before = work(paid, unpaid);
        assertThat(clean(tableNo)).isEqualTo("IDLE");
        assertThat(work(paid, unpaid)).as("没上的菜照做，没付的单照样等付款").isEqualTo(before);
        maintenance.run(FoodMaintenanceService.Task.TABLE_RECOVERY, 100);
        assertThat(turnover(tableNo)).isEqualTo("IDLE");
        collect(unpaid.path("subOrderNo").asString(), unpaid.path("amountMinor").asLong());
        acceptPaid(unpaid.path("batchNo").asString(), unpaid.path("subOrderNo").asString());
        assertThat(dishesInKitchen(unpaid.path("batchNo").asString())).as("清台后才付清，菜照做").isEqualTo(2);
        maintenance.run(FoodMaintenanceService.Task.TABLE_RECOVERY, 100);
        assertThat(turnover(tableNo)).isEqualTo("IDLE");
        assertThatThrownBy(() -> tableCart(old, leaver)).as("上一桌的会话已撤").isInstanceOf(AssertionError.class);

        var next = buyer();
        var session = scan(table, next);
        var cart = tableCart(session, next);
        assertThat(cart.path("cartNo").asString()).isNotEqualTo(oldCart.path("cartNo").asString());
        assertThat(cart.path("lines")).isEmpty();
        for (var gone : List.of(paid, unpaid))
            assertThatThrownBy(() -> mp("/mp/x/food/batch/get", Map.of("batchNo", gone.path("batchNo").asString(),
                    "sessionNo", session.path("sessionNo").asString()), next, session.path("accessToken").asString()))
                    .isInstanceOf(AssertionError.class);
        customerPlace(session, next);
        assertThat(turnover(tableNo)).isEqualTo("IN_USE");
    }

    /** 两张单和它们的出品任务现在的样子 */
    private List<List<Map<String, Object>>> work(JsonNode paid, JsonNode unpaid) {
        String batches = " IN ('" + paid.path("batchNo").asString() + "','" + unpaid.path("batchNo").asString() + "')";
        String orders = " IN ('" + paid.path("subOrderNo").asString() + "','"
                + unpaid.path("subOrderNo").asString() + "')";
        var tasks = sql.queryForList("SELECT t.task_no,t.status,t.qty,t.void_qty,k.status ticket FROM "
                + ind("fnb_kitchen_task") + " t JOIN " + ind("fnb_kitchen_ticket")
                + " k ON k.ticket_no=t.ticket_no WHERE k.batch_no" + batches + " ORDER BY t.task_no");
        assertThat(tasks).isNotEmpty();
        return List.of(tasks,
                sql.queryForList("SELECT batch_no,status,frozen_request FROM " + ind("fnb_order_batch") + " WHERE batch_no" + batches
                        + " ORDER BY batch_no"),
                sql.queryForList("SELECT o.store_order_no,o.status,g.status pay,g.pay_deadline_at FROM ord_store_order o"
                        + " JOIN ord_pay_group g ON g.pay_group_no=o.pay_group_no WHERE o.store_order_no" + orders
                        + " ORDER BY o.store_order_no"));
    }

    private JsonNode tableCart(JsonNode session, Buyer buyer) throws Exception {
        return mp("/mp/x/food/cart/create", Map.of("storeNo", STORE, "sessionNo", session.path("sessionNo").asString(),
                "fulfillment", "DINE_IN"), buyer, session.path("accessToken").asString()).path("cart");
    }

    private String clean(String tableNo) throws Exception {
        return host.post("/biz/x/food/table/clean", Map.of("tableNo", tableNo, "version",
                sql.queryForObject("SELECT version FROM " + ind("fnb_table") + " WHERE table_no=?", Long.class,
                        tableNo)), staff, host.key()).path("table").path("turnoverState").asString();
    }

    /** 顾客呼叫服务员：受理一次、合并重复，通知播给点单屏 */
    @Test
    void customerCallsTheWaiterAndTheStoreIsNotified() throws Exception {
        var table = host.table(staff);
        var buyer = buyer();
        var session = scan(table, buyer);
        String access = session.path("accessToken").asString();
        var body = Map.of("sessionNo", session.path("sessionNo").asString(), "kind", "SERVICE", "note", "加水");
        var call = mp("/mp/x/food/service-call/create", body, buyer, access);
        assertThat(mp("/mp/x/food/service-call/create", body, buyer, access)).isEqualTo(call);
        String event = event(call.path("callNo").asString(), "CUSTOMER_CALL");
        host.deliver(event, "food-notice-v1");
        assertThat(notice("CUSTOMER_CALL:" + event).text()).endsWith("桌呼叫服務員");
    }

    /** 自己退菜的退款不算异常；在订单中心直接退的记异常、提醒店员，结束后提醒撤下 */
    @Test
    void refundMadeInTheOrderCenterIsShownToTheStaff() throws Exception {
        var table = host.table(staff);
        var placed = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", table.path("tableNo").asString()));
        String batch = placed.path("batchNo").asString();
        String storeOrder = placed.path("subOrderNo").asString();
        long amount = placed.path("amountMinor").asLong();
        collect(storeOrder, amount);
        acceptPaid(batch, storeOrder);
        cookFirstLine(batch);
        refundOneDish(batch, storeOrder, amount);
        host.deliver(event(storeOrder, "STORE_ORDER_REFUNDED"), "food-direct-refund");
        assertThat(exceptions(batch, "OPEN")).as("退菜发起的退款不记").isEmpty();

        host.post("/biz/store-orders/refunds", Map.of("storeOrderNo", storeOrder, "amountMinor", 100,
                "reason", "native direct", "requestKey", host.key()), staff, host.key());
        host.deliver(sql.queryForObject("SELECT event_no FROM sys_outbox WHERE aggregate_id=? AND"
                + " event_type='STORE_ORDER_REFUNDED' ORDER BY id DESC LIMIT 1", String.class, storeOrder),
                "food-direct-refund");
        var open = exceptions(batch, "OPEN");
        assertThat(open).hasSize(1);
        var row = open.getFirst();
        assertThat(row.path("kind").asString()).isEqualTo("REFUNDED_ELSEWHERE");
        assertThat(row.path("refundNo").asString()).as("渠道退款单号").isNotBlank();
        assertThat(row.path("refundMinor").asLong()).isEqualTo(100);
        String number = row.path("exceptionNo").asString();
        host.deliver(event(number, "FOOD_ORDER_EXCEPTION"), "food-notice-v1");
        String source = "FOOD_ORDER_EXCEPTION:" + number;
        assertThat(notice(source).text()).contains("已在訂單中心退款");

        host.post("/biz/x/food/order-exception/resolve", Map.of("exceptionNo", number, "version",
                row.path("version").asLong(), "action", "CLOSE", "reason", "native close"), staff, host.key());
        host.deliver(sql.queryForObject("SELECT event_no FROM sys_outbox WHERE aggregate_id=? AND"
                + " event_type='FOOD_ORDER_EXCEPTION' ORDER BY id DESC LIMIT 1", String.class, number), "food-notice-v1");
        assertThat(notice(source).status()).isEqualTo("EXPIRED");
        assertThat(exceptions(batch, "HANDLED")).hasSize(1);
    }

    /** 订单中心把整单退完：没做的停掉、原料放回；做好的那道留给店员定，报损之后异常自己了结 */
    @Test
    void wholeOrderRefundedInTheOrderCenterStopsTheKitchen() throws Exception {
        var placed = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
        refundedWhileCooking(placed, this::disposeOf);
        assertThat(FoodInventoryService.get().sql().queryForList("SELECT l.issued_qty+l.released_qty"
                + " FROM inv_demand_leaf l JOIN inv_demand_plan p ON p.owner_id=l.owner_id AND p.plan_no=l.plan_no"
                + " WHERE p.external_ref=?", BigDecimal.class, placed.path("orderNo").asString()))
                .as("做了的扣掉，没做的放回").hasSize(2).allSatisfy(done -> assertThat(done).isEqualByComparingTo("1"));
    }

    /** 同上，堂食照样上给客人 */
    @Test
    void wholeOrderRefundedInTheOrderCenterEndsOnceTheDishIsServed() throws Exception {
        var placed = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
        refundedWhileCooking(placed, cooking -> act(cooking.path("taskNo").asString(), "serve"));
    }

    /** 先付外带也一样 */
    @Test
    void wholeTakeawayRefundedInTheOrderCenterEndsOnceTheDishIsDisposedOf() throws Exception {
        dropLegacyPartyChecks();
        allowWalkInOrders();
        refundedWhileCooking(staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "王小姐")),
                this::disposeOf);
    }

    private interface Ending { void of(JsonNode cooking) throws Exception; }

    private void refundedWhileCooking(JsonNode placed, Ending ending) throws Exception {
        String batch = placed.path("batchNo").asString(), storeOrder = placed.path("subOrderNo").asString();
        long amount = placed.path("amountMinor").asLong();
        collect(storeOrder, amount);
        acceptPaid(batch, storeOrder);
        cookFirstLine(batch);
        ending.of(refundWholeWhileOneDishIsCooking(batch, storeOrder, amount));
        refundedOrderEndsByItself(storeOrder);
    }

    private List<JsonNode> exceptions(String batch, String status) throws Exception {
        return host.post("/biz/x/food/order-exception/list", Map.of("batchNo", batch, "status", status), staff,
                host.key()).path("records").valueStream().toList();
    }

    private String turnover(String tableNo) {
        return sql.queryForObject("SELECT turnover_state FROM " + ind("fnb_table") + " WHERE table_no=?",
                String.class, tableNo);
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
                    .hasMessageContaining("80130");
        } finally {
            before.forEach(row -> stock.update("UPDATE inv_stock_balance SET on_hand=? WHERE id=?",
                    row.get("on_hand"), row.get("id")));
        }
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_pay_group", Long.class))
                .as("原料不够，不产生待付款的单").isEqualTo(orders);
    }

    /** 换一台手机：没有桌码会话、没有本机记录，只凭登录找回单子，付款再申请退菜；原来那台续期会话接着用 */
    @Test
    void customerContinuesOnAnotherPhoneWithOnlyTheLogin() throws Exception {
        var table = host.table(staff);
        var buyer = buyer();
        var session = scan(table, buyer);
        var order = customerPlace(session, buyer);
        String batch = order.placed().path("batchNo").asString();

        var mine = mp("/mp/x/food/batch/mine/list", Map.of(), buyer, null).path("records");
        assertThat(mine.valueStream().map(row -> row.path("batchNo").asString()).toList()).containsExactly(batch);
        assertThat(mine.path(0).path("tableNo").asString()).isEqualTo(table.path("tableNo").asString());
        assertThat(mp("/mp/x/food/batch/mine/list", Map.of(), buyer(), null).path("records")).isEmpty();

        var seen = ownBatch(batch, buyer);
        assertThat(seen.path("confirmationDigest").asString()).isEqualTo(order.digest());
        assertThat(Instant.parse(seen.path("payExpiresAt").asString())).as("就是零售订单的截止时刻")
                .isAfter(Instant.now())
                .isEqualTo(Instant.ofEpochMilli(sql.queryForObject(
                        "SELECT pay_deadline_at FROM ord_pay_group WHERE pay_group_no=?", Long.class,
                        order.placed().path("orderNo").asString())));
        assertThat(seen.has("settlementNo")).isFalse();
        assertThat(seen.has("returnNos")).isFalse();

        var settlement = mp("/mp/x/food/batches/" + batch + "/settlements",
                Map.of("confirmationDigest", seen.path("confirmationDigest").asString()), buyer, null);
        assertThat(ownBatch(batch, buyer).path("settlementNo").asString())
                .isEqualTo(settlement.path("settlementNo").asString());
        pay(settlement, buyer);
        assertThat(nearPay.markPaid(order.placed().path("orderNo").asString())).as("渠道收到钱").isNotNull();
        host.ok("GET", "/mp/order/" + order.placed().path("orderNo").asString() + "/pay-result", null, buyer.token());
        acceptPaid(batch, order.placed().path("subOrderNo").asString());

        var paid = ownBatch(batch, buyer);
        assertThat(paid.has("payExpiresAt")).as("付清了就没有截止时间").isFalse();
        var applied = mp("/mp/x/food/return/apply", Map.of("batchNo", batch, "lines", List.of(Map.of(
                "sourceLineRef", paid.path("items").path(1).path("sourceLineRef").asString(), "quantity", 1)),
                "reason", "native return"), buyer, null);
        String returnNo = applied.path("returnNo").asString();
        assertThat(ownBatch(batch, buyer).path("returnNos").valueStream().map(no -> no.asString()).toList())
                .containsExactly(returnNo);
        assertThat(mp("/mp/x/food/return/get", Map.of("returnNo", returnNo), buyer, null).path("status").asString())
                .isEqualTo("BUSINESS_REQUESTED");

        String sessionNo = session.path("sessionNo").asString();
        sql.update("UPDATE " + ind("fnb_guest_session")
                + " SET expires_at=DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 5 MINUTE) WHERE session_no=?", sessionNo);
        mp("/mp/x/food/batch/get", Map.of("batchNo", batch, "sessionNo", sessionNo), buyer,
                session.path("accessToken").asString());
        assertThat(sql.queryForObject("SELECT TIMESTAMPDIFF(MINUTE,UTC_TIMESTAMP(3),expires_at)"
                + " FROM " + ind("fnb_guest_session") + " WHERE session_no=?", Long.class, sessionNo))
                .as("快到期的会话用着就续").isGreaterThan(20);
    }

    private JsonNode ownBatch(String batch, Buyer buyer) throws Exception {
        return mp("/mp/x/food/batch/get", Map.of("batchNo", batch), buyer, null);
    }

    /** 顾客自己下的外带（配方菜，按需求计划占料）到店当面付：收清后受理进厨房、开工扣原料，他没付的结帐单取消 */
    @Test
    void customerPickupPaidAtTheCounterIsAcceptedAndCooked() throws Exception {
        var order = customerPickup();
        String batch = order.placed().path("batchNo").asString();
        String storeOrder = order.placed().path("subOrderNo").asString();
        assertThat(sql.queryForObject("SELECT order_channel FROM ord_store_order WHERE store_order_no=?", String.class,
                storeOrder)).as("顾客自己下的自取是线上订单").isEqualTo("ONLINE");
        var settlement = settle(order);
        assertThat(settlement.path("payMethods").valueStream().map(m -> m.path("payChannel").asString()).toList())
                .containsExactly("LINEPAY");
        assertThat(dishesInKitchen(batch)).as("没付款不进厨房").isZero();

        collect(storeOrder, order.placed().path("amountMinor").asLong());

        acceptPaid(batch, storeOrder);
        assertThat(newOrderNotices(storeOrder)).containsExactly("有新的自取單，請準備好等顧客來取");
        assertThat(FoodInventoryService.get().sql().queryForObject("SELECT COUNT(*) FROM inv_demand_plan"
                + " WHERE external_ref=?", Long.class, order.placed().path("orderNo").asString()))
                .as("占的是配方原料，不是成品件数").isOne();
        assertThat(sql.queryForObject("SELECT status FROM fnb_settlement WHERE settlement_no=?", String.class,
                settlement.path("settlementNo").asString())).isEqualTo("CANCELLED");
        packAndHandOver(batch);

        var refund = stopAndReturn(batch, foodLines(batch).getFirst()).path("refund");
        assertThat(refund.path("status").asString()).as("整单取走之后还能退" + refund).isEqualTo("SUCCEEDED");
    }

    @Test
    void staffCancelsAnUnpaidPrepayOrderAndTheRetailOrderCloses() throws Exception {
        var placed = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
        String batch = placed.path("batchNo").asString();
        // 下单的是店主，撤单的是另一位店员
        var other = colleague(role("biz:order:view", "biz:verify", "biz:aftersale"), STORE);
        var cancelled = host.post("/biz/x/food/batch/cancel", Map.of("batchNo", batch,
                "version", batchVersion(batch), "reason", "native cancel"), other.token(), host.key());
        assertThat(cancelled.path("status").asString()).isEqualTo("CANCELLED");
        assertThat(sql.queryForMap("SELECT operator_type,operator_no,label FROM ord_status_log"
                + " WHERE sub_order_no=? AND event='CANCEL'", placed.path("subOrderNo").asString()))
                .containsEntry("operator_type", "MERCHANT").containsEntry("operator_no", other.no())
                .containsEntry("label", "native cancel");
        assertThat(sql.queryForObject("SELECT updated_by FROM " + ind("fnb_order_batch") + " WHERE batch_no=?",
                String.class, batch)).as("餐饮这边记的人").isEqualTo(other.no());
        var record = host.post("/biz/x/food/table/record/list", Map.of("batchNo", batch, "size", 100), staff, host.key())
                .path("records").valueStream().filter(r -> "CANCEL_PLACEMENT".equals(r.path("action").asString()))
                .findFirst().orElseThrow();
        assertThat(record.path("actorNo").asString()).as("操作记录写得出谁撤的").isEqualTo(other.no());
        assertThat(record.path("reason").asString()).isEqualTo("native cancel");
        assertThat(turnover(placed.path("tableNo").asString())).as("没付就撤，桌直接空闲").isEqualTo("IDLE");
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

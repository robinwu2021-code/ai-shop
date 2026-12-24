package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.food.mapper.FoodMappers;
import ai.neargo.shop.food.port.DiningReportFactsPortAdapter;
import ai.neargo.shop.food.service.FoodMaintenanceService;
import ai.neargo.shop.food.service.OrderExceptionService;
import ai.neargo.shop.spi.food.FoodOutboxRouting;
import ai.neargo.shop.spi.report.ReportAffectedDaysPort;
import ai.neargo.shop.spi.report.ReportContracts.DayEvidence;
import ai.neargo.shop.spi.report.ReportContracts.Partition;
import ai.neargo.shop.spi.report.ReportContracts.Scope;
import ai.neargo.shop.spi.report.ReportContracts.SourceQuery;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import ai.neargo.shop.trade.port.IndustryReportFactsPortAdapter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 先吃后付整条链：开台 → 顾客入桌 → 下单进厨房 → 开工扣料 → 退一道菜 → 结帐 → 收款 → 关单 → 收回顾客会话。 */
class FoodPostpayFlowNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "POSTPAY"; }

    @Autowired FoodMaintenanceService maintenance;

    @BeforeEach
    void matchTheRealTradeSchema() { dropLegacyPartyChecks(); }

    /** 十几条用例共用一份备料，每条先补一些 */
    @BeforeEach
    void moreMaterial() {
        var stock = FoodInventoryService.get();
        for (String item : stock.sql().queryForList("SELECT DISTINCT item_id FROM inv_stock_balance", String.class))
            stock.receive("M0001", STORE, item, 100);
    }

    @Test
    void memberTableEatsFirstThenPaysAndTheGuestSessionEnds() throws Exception {
        var buyer = buyer();
        eatThenPay(buyer, Map.of("buyerNo", buyer.userNo()));
    }

    /** 没有会员号的桌：交易库的约束要先放行，用的就是上线要执行的那份脚本 */
    @Test
    void walkInTableEatsFirstThenPaysOnceTheTradeConstraintAllowsIt() throws Exception {
        allowWalkInOrders();
        eatThenPay(buyer(), Map.of());
    }

    /** 报价过期被拒：说清是过期，菜还在车里，重新报价就能送成 */
    @Test
    void expiredQuoteIsNamedAndTheSameCartIsSentWithANewQuote() throws Exception {
        var table = seat();
        var place = Map.<String, Object>of("buyerNo", table.buyer().userNo());
        String cart = staffCart(Map.of("checkNo", table.check()));
        var late = quoted(cart, place);
        assertThat(tradeSql().update("UPDATE ord_price_quote SET expires_at=created_at WHERE quote_no=?",
                late.get("quoteNo"))).isOne();
        assertThatThrownBy(() -> host.post("/biz/x/food/batch/place", late, staff, host.key()))
                .isInstanceOf(AssertionError.class).hasMessageContaining("80135");
        assertThat(submit(cart, place).path("status").asString()).isEqualTo("ACCEPTED");
    }

    /** 菜全赠送：不欠钱，但厨房还没做完的不能取消开台；上完、退完才能 */
    @Test
    void aTableOfGiftsIsClearedOnlyAfterTheKitchenIsDone() throws Exception {
        var seated = seat();
        String batch = staffPlace(Map.of("checkNo", seated.check()), Map.of("buyerNo", seated.buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        host.post("/biz/x/food/check/gift/create", Map.of("checkNo", seated.check(), "version",
                checkVersion(seated.check()), "items", foodLines(batch).stream()
                        .map(dish -> Map.of("foodLineNo", dish)).toList(), "reason", "熟客"), staff, host.key());
        unfinished(seated.check());
        cook(foodLines(batch).getFirst(), batch);
        serve(batch, foodLines(batch).getFirst());
        unfinished(seated.check());
        returnLine(batch, foodLines(batch).getLast(), "CANCEL");
        host.post("/biz/x/food/check/clear", clearBody(seated.check()), staff, host.key());
        assertThat(checkStatus(seated.check())).isEqualTo("VOIDED");
        assertThat(turnover(seated.check())).isEqualTo("TO_CLEAN");
    }

    private void unfinished(String check) throws Exception {
        var result = host.request("POST", "/biz/x/food/check/clear", clearBody(check), staff, host.key());
        assertThat(result.path("code").asInt()).as(result.toString())
                .isEqualTo(ErrorCode.FOOD_DISHES_UNFINISHED.code());
        assertThat(result.path("msg").asString()).contains("没上完或没退完");
        assertThat(checkStatus(check)).isEqualTo("OPEN");
    }

    /** 菜全退光：没有欠款，取消开台收掉这桌，桌台待清 */
    @Test
    void tableWithEveryDishReturnedCanBeCleared() throws Exception {
        var seated = seat();
        String batch = staffPlace(Map.of("checkNo", seated.check()), Map.of("buyerNo", seated.buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        cookFirstLine(batch);
        returnLine(batch, foodLines(batch).getLast(), "CANCEL");
        refused("/biz/x/food/check/clear", clearBody(seated.check()));
        assertThat(checkStatus(seated.check())).as("还有一道没退").isEqualTo("OPEN");

        // 店员端的做法：没做的停做，做过的报损
        String cooked = foodLines(batch).getFirst();
        for (String packing : sql.queryForList("SELECT task_no FROM " + ind("fnb_kitchen_task")
                + " WHERE food_line_no=? AND task_role='PACK'", String.class, cooked)) act(packing, "start");
        returnLine(batch, cooked, "LOSS");
        assertThat(bill(seated).path("payableMinor").asLong()).isZero();
        host.post("/biz/x/food/check/clear", clearBody(seated.check()), staff, host.key());
        assertThat(checkStatus(seated.check())).isEqualTo("VOIDED");
        assertThat(endReason(seated.check())).isEqualTo("CLEARED");
        assertThat(turnover(seated.check())).isEqualTo("TO_CLEAN");
        assertThat(settlements(seated.check())).isZero();
        assertThat(collected(batch).shares()).extracting(IndustryBatchCollectionPort.Share::status)
                .containsExactly(IndustryBatchCollectionPort.Status.NOTHING_DUE);
    }

    /** 人数开台后、下单后都能改，帐单不变；超过桌台容量、正在收款时不能改，付清后照常关单 */
    @Test
    void partySizeChangesBeforeAndAfterOrderingWithoutTouchingTheBill() throws Exception {
        var seated = seat();
        assertThat(party(seated.check(), 3).path("code").asInt()).as("开台后").isZero();
        assertThat(partySize(seated.check())).isEqualTo(3);

        String batch = staffPlace(Map.of("checkNo", seated.check()), Map.of("buyerNo", seated.buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        long due = bill(seated).path("payableMinor").asLong();
        assertThat(party(seated.check(), 4).path("code").asInt()).as("下单后加人").isZero();
        assertThat(party(seated.check(), 1).path("code").asInt()).as("下单后减人").isZero();
        assertThat(partySize(seated.check())).isEqualTo(1);
        assertThat(party(seated.check(), 5).path("code").asInt()).as("这桌只坐四位").isNotZero();
        assertThat(partySize(seated.check())).isEqualTo(1);
        assertThat(bill(seated).path("payableMinor").asLong()).isEqualTo(due).isEqualTo(2 * dishPrice());

        var settlement = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", seated.check()), staff, host.key());
        assertThat(party(seated.check(), 2).path("code").asInt()).as("正在收款").isNotZero();
        collect(settlement.path("storeOrderNo").asString(), due);
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", seated.check()))
                .isEqualTo("CLOSED");
        maintenance.run(FoodMaintenanceService.Task.TABLE_RECOVERY, 100);
        assertThat(turnover(seated.check())).as("菜还没上").isEqualTo("IN_USE");
        finishKitchen(batch);
        assertThat(turnover(seated.check())).isEqualTo("TO_CLEAN");
    }

    private JsonNode party(String check, int people) throws Exception {
        return host.request("POST", "/biz/x/food/check/seat/update", Map.of("checkNo", check, "version",
                checkVersion(check), "partySize", people, "seats", List.of(), "reason", "native party"), staff,
                host.key());
    }

    private int partySize(String check) throws Exception {
        return host.post("/biz/x/food/check/get", Map.of("checkNo", check), staff, host.key()).path("check")
                .path("partySize").asInt();
    }

    private String turnover(String check) {
        return sql.queryForObject("SELECT turnover_state FROM " + ind("fnb_table") + " WHERE table_no=(SELECT table_no"
                + " FROM " + ind("fnb_table_occupancy") + " WHERE check_no=?)", String.class, check);
    }

    /** 还没进厨房就退掉的菜，店员看到的是已退，不是待制作 */
    @Test
    void dishReturnedBeforeTheKitchenIsShownAsVoided() throws Exception {
        var seated = seat();
        String batch = staffPlace(Map.of("checkNo", seated.check()), Map.of("buyerNo", seated.buyer().userNo()))
                .path("batchNo").asString();
        assertThat(kitchenStatuses(seated.check())).containsOnly("NOT_SENT").hasSize(2);
        returnLine(batch, foodLines(batch).getFirst(), "CANCEL");
        assertThat(kitchenStatuses(seated.check())).containsExactlyInAnyOrder("VOIDED", "NOT_SENT");
        returnLine(batch, foodLines(batch).getLast(), "CANCEL");
        assertThat(kitchenStatuses(seated.check())).containsOnly("VOIDED");
        assertThat(bill(seated).path("payableMinor").asLong()).isZero();
    }

    private List<String> kitchenStatuses(String check) throws Exception {
        return host.post("/biz/x/food/check/line/list", Map.of("checkNo", check), staff, host.key()).path("lines").valueStream()
                .map(line -> line.path("kitchenStatus").asString()).toList();
    }

    /** 整批都上完、付清之后还能退：钱从结帐单退，后厨记报损；上一次菜操作记录里只有一笔 */
    @Test
    void aDishCanBeReturnedAfterEverythingWasServedAndPaid() throws Exception {
        var seated = seat();
        String batch = staffPlace(Map.of("checkNo", seated.check()), Map.of("buyerNo", seated.buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        var dishes = foodLines(batch);
        for (String dish : dishes) cook(dish, batch);
        serve(batch, dishes.toArray(String[]::new));
        String order = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", seated.check()), staff, host.key())
                .path("storeOrderNo").asString();
        collect(order, 2 * dishPrice());
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", seated.check()))
                .isEqualTo("CLOSED");

        for (String dish : dishes) {
            var refund = stopAndReturn(batch, dish).path("refund");
            assertThat(refund.path("status").asString()).as(refund.toString()).isEqualTo("SUCCEEDED");
            assertThat(refund.path("storeOrderNo").asString()).isEqualTo(order);
            assertThat(refund.path("amountMinor").asLong()).isEqualTo(dishPrice() / 100 * 100);
        }
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_kitchen_event") + " e JOIN "
                + ind("fnb_kitchen_task") + " t ON t.task_no=e.task_no JOIN " + ind("fnb_order_line")
                + " l ON l.food_line_no=t.food_line_no WHERE l.batch_no=? AND e.event_type='RETURN_LOSS'", Long.class,
                batch)).as("上过的菜记报损").isPositive();
        assertThat(host.post("/biz/x/food/table/record/list", Map.of("checkNo", seated.check(), "size", 100), staff,
                host.key()).path("records").valueStream().map(row -> row.path("action").asString()).toList())
                .contains("SERVE").doesNotContain("CUSTODY_HANDOVER", "HANDOVER");
    }

    /** 已付清的桌在订单页整单退款：结账单收的菜，没做的停掉，做好没上的那道等店员定 */
    @Test
    void paidTableRefundedInTheOrderCenterWaitsForTheDishStillCooking() throws Exception {
        var seated = seat();
        String batch = staffPlace(Map.of("checkNo", seated.check()), Map.of("buyerNo", seated.buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        cookFirstLine(batch);
        String order = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", seated.check()), staff, host.key())
                .path("storeOrderNo").asString();
        collect(order, 2 * dishPrice());
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", seated.check()))
                .isEqualTo("CLOSED");
        disposeOf(refundWholeWhileOneDishIsCooking(batch, order, 2 * dishPrice()));
        refundedOrderEndsByItself(order);
    }

    /** 客人走了没付：放台后要写明按坏帐作废，欠款留在操作记录里 */
    @Test
    void releasedTableWithMoneyOwedIsWrittenOffWithTheAmount() throws Exception {
        var seated = seat();
        String batch = staffPlace(Map.of("checkNo", seated.check()), Map.of("buyerNo", seated.buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        cookFirstLine(batch);
        returnOneDish(batch);
        finishKitchen(batch);
        host.post("/biz/x/food/business-operations/checkCollaboration/releaseService", Map.of("check", seated.check(),
                "version", checkVersion(seated.check()), "reason", "native left"), staff, host.key());
        assertThat(endReason(seated.check())).isEqualTo("RELEASED");
        var left = host.post("/biz/x/food/check/get", Map.of("checkNo", seated.check()), staff, host.key()).path("check");
        assertThat(left.path("releasedTableNos").size()).isEqualTo(1);
        assertThat(left.path("releasedAt").isMissingNode()).isFalse();
        assertThat(left.path("releaseReason").asString()).isEqualTo("native left");
        assertThat(left.path("owedMinor").asLong()).isEqualTo(dishPrice());

        refused("/biz/x/food/check/cancel", cancelBody(seated.check(), false));
        assertThat(checkStatus(seated.check())).as("没写明坏帐就不能作废").isEqualTo("OPEN");
        var cancelled = host.post("/biz/x/food/check/cancel", cancelBody(seated.check(), true), staff, host.key());
        assertThat(cancelled.path("unpaidMinor").asLong()).isEqualTo(dishPrice());
        assertThat(checkStatus(seated.check())).isEqualTo("VOIDED");
        assertThat(host.post("/biz/x/food/table/record/list", Map.of("checkNo", seated.check(), "size", 100), staff,
                host.key()).path("records").valueStream().map(row -> row.path("action").asString()).toList())
                .as("没付清放台只有一笔").containsOnlyOnce("CHECK_SERVICE_RELEASE", "CANCEL")
                .doesNotContain("CLEAR", "TABLE_RELEASED");
        var actions = host.post("/biz/x/food/check/action/list", Map.of("checkNo", seated.check()), staff, host.key());
        assertThat(actions.path("records").valueStream().map(row -> row.path("unpaidMinor").asLong()).toList())
                .as(actions.toString()).contains(dishPrice());
        assertThat(actions.path("records").valueStream().map(row -> Instant.parse(row.path("occurredAt").asString())))
                .as("放台与其他操作的时间都是刚才").allSatisfy(at -> assertThat(at)
                        .isBetween(Instant.now().minusSeconds(600), Instant.now().plusSeconds(60)));
        assertThat(collected(batch).shares()).extracting(IndustryBatchCollectionPort.Share::status)
                .containsExactly(IndustryBatchCollectionPort.Status.WRITTEN_OFF);
        assertThat(collected(batch).collectedMinor(order -> true)).as("坏帐不是成交").isZero();
    }

    /** 一批两道菜拆到两桌：每桌的顾客帐单与结帐相同，合计等于这批应收，两桌各自收清、关单 */
    @Test
    void splitTablesSeeAndPayExactlyTheirOwnDishes() throws Exception {
        var first = seat();
        var second = seat();
        String batch = staffPlace(Map.of("checkNo", first.check()), Map.of("buyerNo", first.buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        assertThat(bill(first).path("payableMinor").asLong()).isEqualTo(2 * dishPrice());

        // 先整批移过去再整批移回来，然后拆走一道
        move("moveBatches", first, second, Map.of("batchNos", List.of(batch)));
        assertThat(billed(first)).isEmpty();
        assertThat(billed(second)).isEqualTo(foodLines(batch));
        move("moveBatches", second, first, Map.of("batchNos", List.of(batch)));
        assertThat(billed(second)).isEmpty();

        String moved = foodLines(batch).getLast();
        move("moveLines", first, second, Map.of("foodLineNos", List.of(moved)));
        assertThat(billed(first)).containsExactly(foodLines(batch).getFirst());
        assertThat(billed(second)).containsExactly(moved);
        movedDishShowsWhereItCameFrom(first, second);

        long traded = 0;
        for (var table : List.of(first, second)) {
            long shown = bill(table).path("payableMinor").asLong();
            var settlement = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", table.check()), staff, host.key());
            assertThat(settlement.path("dueMinor").asLong()).isEqualTo(shown).isEqualTo(dishPrice());
            var collecting = bill(table);
            assertThat(collecting.path("status").asString()).isEqualTo("COLLECTING");
            assertThat(collecting.path("dueMinor").asLong()).isEqualTo(shown);
            // 第一桌付清不影响第二桌还欠的那份
            String bill = settlement.path("storeOrderNo").asString();
            collect(bill, shown);
            assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", table.check()))
                    .isEqualTo("CLOSED");
            traded += shown;
            assertThat(collected(batch).collectedMinor(order -> false)).as("只算已收清的那份").isEqualTo(traded);
            assertThat(collected(batch).concluded(order -> false)).isEqualTo(table == second);
            assertThat(recalculated(bill)).as("结帐单付清要重算这批原来的营业日").contains(sql.queryForObject(
                    "SELECT business_date FROM " + ind("fnb_order_batch") + " WHERE batch_no=?", LocalDate.class, batch));
        }
        assertThat(retailTraded(batch)).as("零售给报表的成交是两桌收的合计").isEqualTo(traded);
    }

    /** 一批拆到两桌、一桌付清一桌没付，各退一道：付清的退款，没付的只减应收，之后那桌没有欠款、可以关掉 */
    @Test
    void splitTablesReturnDishesEachTheirOwnWay() throws Exception {
        var paid = seat();
        var unpaid = seat();
        String batch = staffPlace(Map.of("checkNo", paid.check()), Map.of("buyerNo", paid.buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        cookFirstLine(batch);
        var dishes = foodLines(batch);
        move("moveLines", paid, unpaid, Map.of("foodLineNos", List.of(dishes.getLast())));
        var settlement = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", paid.check()), staff, host.key());
        String storeOrder = settlement.path("storeOrderNo").asString();
        collect(storeOrder, dishPrice());
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", paid.check()))
                .isEqualTo("CLOSED");

        var mixed = host.request("POST", "/biz/x/food/batches/" + batch + "/business-returns", Map.of("batchVersion",
                batchVersion(batch), "lines", dishes.stream().map(d -> Map.of("foodLineNo", d, "qty", 1)).toList(),
                "reason", "native mixed"), staff, host.key());
        assertThat(mixed.path("code").asInt()).as(mixed.toString())
                .isEqualTo(ErrorCode.FOOD_RETURN_DIFFERENT_BILLS.code());

        assertThat(returnLine(batch, dishes.getLast(), "CANCEL").path("refund").path("amountMinor").asLong()).isZero();
        assertThat(bill(unpaid).path("payableMinor").asLong()).isZero();
        host.post("/biz/x/food/check/clear", clearBody(unpaid.check()), staff, host.key());
        assertThat(checkStatus(unpaid.check())).isEqualTo("VOIDED");

        var refund = returnDish(batch, dishes.getFirst()).path("refund");
        assertThat(refund.path("status").asString()).as(refund.toString()).isEqualTo("SUCCEEDED");
        assertThat(refund.path("storeOrderNo").asString()).isEqualTo(storeOrder);
        assertThat(refund.path("amountMinor").asLong()).as("台币只退整元").isEqualTo(dishPrice() / 100 * 100);
    }

    /**
     * 从开台走到关帐：拆两桌各付各的、其中一桌付清后退一道、另一桌客人走了没付。没结的桌拦住；放台后列为未收；
     * 写明坏帐作废后能关。收、退与零售对得上，坏帐不算实收。
     */
    @Test
    void postpaidDayClosesAndAgreesWithRetail() throws Exception {
        var before = retailMoney();
        var first = seat();
        var second = seat();
        String batch = staffPlace(Map.of("checkNo", first.check()), Map.of("buyerNo", first.buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        cookFirstLine(batch);
        move("moveLines", first, second, Map.of("foodLineNos", List.of(foodLines(batch).getLast())));
        for (var table : List.of(first, second)) {
            collect(host.post("/biz/x/food/checks/checkout", Map.of("checkNo", table.check()), staff, host.key())
                    .path("storeOrderNo").asString(), dishPrice());
            assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", table.check()))
                    .isEqualTo("CLOSED");
        }
        long refunded = returnDish(batch, foodLines(batch).getFirst()).path("refund").path("amountMinor").asLong();
        assertThat(refunded).isEqualTo(dishPrice() / 100 * 100);

        var walkout = seat();
        String unpaid = staffPlace(Map.of("checkNo", walkout.check()), Map.of("buyerNo", walkout.buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(unpaid);
        cookFirstLine(unpaid);
        returnOneDish(unpaid);
        finishKitchen(unpaid);
        var day = LocalDate.now(java.time.ZoneOffset.UTC).minusDays(6);
        moveToEndedDay(day, List.of(batch, unpaid), List.of(first.check(), second.check(), walkout.check()));
        assertThat(unresolved(previewDay(day), "issues")).containsExactly(Map.entry(walkout.check(), "TABLE_OPEN"));

        host.post("/biz/x/food/business-operations/checkCollaboration/releaseService", Map.of("check", walkout.check(),
                "version", checkVersion(walkout.check()), "reason", "native left"), staff, host.key());
        var released = previewDay(day);
        assertThat(unresolved(released, "issues")).isEmpty();
        assertThat(unresolved(released, "uncollected")).containsExactly(Map.entry(walkout.check(), "RELEASED_UNPAID"));
        assertThat(released.path("report").path("money").path("uncollectedMinor").asLong()).isEqualTo(dishPrice());
        host.post("/biz/x/food/check/cancel", cancelBody(walkout.check(), true), staff, host.key());

        var money = closeDay(day).path("money");
        assertThat(money.path("collectedMinor").asLong()).isEqualTo(2 * dishPrice());
        assertThat(money.path("refundedMinor").asLong()).isEqualTo(refunded);
        assertThat(money.path("uncollectedMinor").asLong()).isZero();
        assertThat(money.path("writtenOffMinor").asLong()).as("坏帐另列，不算实收").isEqualTo(dishPrice());
        assertThat(retailMoney().since(before)).isEqualTo(new Retail(2 * dishPrice(), refunded));
        assertThat(retailTraded(batch)).as("零售给报表的成交等于实收，退款另记").isEqualTo(2 * dishPrice());
    }

    /** 走了没收钱的桌：确认了才能关；隔天收到，那天的不变，隔天单独列补收，与零售当天收的相等 */
    @Test
    void unpaidTableIsConfirmedAtCloseAndCollectedOnALaterDay() throws Exception {
        var left = seat();
        String batch = staffPlace(Map.of("checkNo", left.check()), Map.of("buyerNo", left.buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        cookFirstLine(batch);
        finishKitchen(batch);
        host.post("/biz/x/food/business-operations/checkCollaboration/releaseService", Map.of("check", left.check(),
                "version", checkVersion(left.check()), "reason", "native left"), staff, host.key());
        var day = LocalDate.now(java.time.ZoneOffset.UTC).minusDays(9);
        moveToEndedDay(day, List.of(batch), List.of(left.check()));
        var preview = previewDay(day);
        assertThat(unresolved(preview, "issues")).isEmpty();
        var refused = signDay(preview, false);
        assertThat(refused.path("code").asInt()).as(refused.toString()).isEqualTo(80122);
        assertThat(refused.path("data").path("uncollected").get(0).path("checkNo").asString()).isEqualTo(left.check());
        var signed = signDay(preview, true).path("data").path("report");
        long owed = signed.path("money").path("uncollectedMinor").asLong();
        assertThat(owed).isEqualTo(2 * dishPrice());

        var before = retailMoney();
        collect(host.post("/biz/x/food/checks/checkout", Map.of("checkNo", left.check()), staff, host.key())
                .path("storeOrderNo").asString(), owed);
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", left.check()))
                .isEqualTo("CLOSED");
        assertThat(previewDay(day).path("report")).isEqualTo(signed);
        var early = previewDay(day.plusDays(1));
        assertThat(unresolved(early, "lateCollected")).as("钱是今天收的，不算在隔天").isEmpty();
        assertThat(unresolved(early, "uncollected")).containsEntry(left.check(), "RELEASED_UNPAID");
        paidOn(day.plusDays(1), left.check());
        var later = previewDay(day.plusDays(1));
        var next = later.path("report");
        assertThat(unresolved(later, "lateCollected")).as(next.toString()).containsExactly(Map.entry(left.check(), "LATE_COLLECTED"));
        assertThat(next.path("money").path("lateCollectedMinor").asLong()).isEqualTo(owed);
        assertThat(next.path("money").path("collectedMinor").asLong()).isZero();
        assertThat(retailMoney().since(before)).isEqualTo(new Retail(owed, 0));
    }

    /** 赠菜纪录带桌和姓名；一道菜分到两桌后，退菜要说从哪桌发起，不说就拒绝，不会退到别桌 */
    @Test
    void giftsAreNamedAndASharedDishIsReturnedFromItsOwnTable() throws Exception {
        var from = seat();
        var to = seat();
        String cart = staffCart(Map.of("checkNo", from.check()));
        var twice = line("A");
        twice.put("qty", 2);
        host.post("/biz/x/food/cart/replace-line", Map.of("cartNo", cart, "sourceLineRef", "A", "version",
                sql.queryForObject("SELECT version FROM " + ind("fnb_check_cart") + " WHERE cart_no=?", Long.class,
                        cart), "line", twice), staff, host.key());
        String batch = submit(cart, Map.of("buyerNo", from.buyer().userNo())).path("batchNo").asString();
        toKitchen(batch);
        String shared = foodLines(batch).getFirst(), given = foodLines(batch).getLast();

        host.post("/biz/x/food/check/gift/create", Map.of("checkNo", from.check(), "version",
                checkVersion(from.check()), "items", List.of(Map.of("foodLineNo", given)), "reason", "熟客"),
                staff, host.key());
        var gifts = host.post("/biz/x/food/gift/list", Map.of("checkNo", from.check()), staff, host.key())
                .path("records");
        assertThat(gifts.size()).isEqualTo(1);
        var gift = gifts.get(0);
        assertThat(gift.path("operatorName").asString()).as(gift.toString()).isNotBlank()
                .isNotEqualTo(gift.path("operatorNo").asString());
        assertThat(gift.path("tableNos").valueStream().map(JsonNode::asString).toList()).containsExactly(
                sql.queryForObject("SELECT table_no FROM " + ind("fnb_table_occupancy") + " WHERE check_no=?",
                        String.class, from.check()));

        host.post("/biz/x/food/check/line/split", Map.of(
                "source", Map.of("checkNo", from.check(), "version", checkVersion(from.check())),
                "target", Map.of("checkNo", to.check(), "version", checkVersion(to.check())),
                "items", List.of(Map.of("foodLineNo", shared, "qty", 1)), "reason", "分着吃"), staff, host.key());
        var body = new HashMap<String, Object>(Map.of("batchNo", batch, "batchVersion", batchVersion(batch),
                "lines", List.of(Map.of("foodLineNo", shared, "qty", 1)), "reason", "太咸"));
        assertThat(host.request("POST", "/biz/x/food/return/create", body, staff, host.key()).path("code").asInt())
                .isEqualTo(ErrorCode.FOOD_LINE_SPLIT.code());
        body.put("checkNo", to.check());
        String returnNo = host.post("/biz/x/food/return/create", body, staff, host.key()).path("returnNo").asString();
        String portion = sql.queryForObject("SELECT portion_no FROM " + ind("fnb_order_line_portion")
                + " WHERE food_line_no=? AND check_no=? AND status='ACTIVE'", String.class, shared, to.check());
        assertThat(sql.queryForObject("SELECT request_snapshot FROM fnb_return WHERE return_no=?",
                String.class, returnNo)).contains(portion);
    }

    /** 整批移到另一桌：只在目标桌结帐，原桌没有欠款、可以关掉 */
    @Test
    void movedBatchIsPaidOnlyAtItsNewTable() throws Exception {
        var from = seat();
        var to = seat();
        String batch = staffPlace(Map.of("checkNo", from.check()), Map.of("buyerNo", from.buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        cookFirstLine(batch);
        move("moveBatches", from, to, Map.of("batchNos", List.of(batch)));
        assertThat(bill(from).path("payableMinor").asLong()).isZero();

        var settlement = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", to.check()), staff, host.key());
        assertThat(settlement.path("dueMinor").asLong()).isEqualTo(2 * dishPrice());
        collect(settlement.path("storeOrderNo").asString(), 2 * dishPrice());
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", to.check()))
                .isEqualTo("CLOSED");
        host.post("/biz/x/food/check/clear", clearBody(from.check()), staff, host.key());
        assertThat(checkStatus(from.check())).isEqualTo("VOIDED");

        // 退菜单记的是原桌，钱退在目标桌的结帐单上：不能被当成「在订单中心直接退的款」
        String storeOrder = settlement.path("storeOrderNo").asString();
        var refund = returnDish(batch, foodLines(batch).getLast()).path("refund");
        assertThat(refund.path("storeOrderNo").asString()).as(refund.toString()).isEqualTo(storeOrder);
        long returned = refund.path("amountMinor").asLong();
        assertThat(returned).isPositive();
        var exceptions = context.getBean(OrderExceptionService.class);
        exceptions.recordRefund("M0001", STORE, storeOrder, "PR-OURS", returned, returned, "TWD", null);
        assertThat(refundExceptions(to.check())).isZero();
        exceptions.recordRefund("M0001", STORE, storeOrder, "PR-DIRECT", 100, returned + 100, "TWD", null);
        assertThat(refundExceptions(to.check())).as("多退的那笔才要人核对").isEqualTo(1);
        assertThat(sql.queryForObject("SELECT table_no FROM " + ind("fnb_order_exception") + " WHERE check_no=?",
                String.class, to.check())).as("后付的异常也带桌号").isEqualTo(sql.queryForObject("SELECT table_no FROM "
                        + ind("fnb_table_occupancy") + " WHERE check_no=?", String.class, to.check()));
    }

    private long refundExceptions(String checkNo) {
        return sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_order_exception") + " WHERE check_no=?",
                Long.class, checkNo);
    }

    private IndustryBatchCollectionPort.Batch collected(String batch) {
        return context.getBean(IndustryBatchCollectionPort.class).collections("M0001", STORE, List.of(batch)).getFirst();
    }

    /**
     * 结帐单付清要重算哪几天：参数照 {@code SUB_ORDER_PAID} 的载荷（柜台单的 orderNo 就是门店订单号）。
     * 这套环境没开报表，那条事件没有必达消费者就不落库，所以直接问重算那一步。
     */
    private List<LocalDate> recalculated(String bill) {
        var days = new DiningReportFactsPortAdapter(context.getBean(FoodMappers.BusinessDayMapper.class),
                context.getBean(FoodMappers.StorePolicyMapper.class), context.getBean(FoodMappers.OrderBatchMapper.class),
                context.getBean(FoodMappers.CoreOrderBindingMapper.class), context.getBean(FoodMappers.OrderLineMapper.class),
                context.getBean(FoodMappers.SettlementItemMapper.class), context.getBean(StoreCardQueryPort.class),
                context.getBean(ModuleDataSources.INDUSTRY_TX_MANAGER, PlatformTransactionManager.class));
        return days.affectedDays(new ReportAffectedDaysPort.Change("MAIN", bill, bill, Instant.now())).stream()
                .map(ReportAffectedDaysPort.AffectedDay::businessDate).toList();
    }

    /** 零售给经营报表的成交额；报表没开时这个来源没有装配，这里单独建一个 */
    private long retailTraded(String batch) {
        String root = sql.queryForObject("SELECT payment_root_no FROM " + ind("fnb_core_order_binding")
                + " WHERE batch_no=?", String.class, batch);
        var start = Instant.parse("2026-01-01T00:00:00Z");
        var facts = context.getAutowireCapableBeanFactory().createBean(IndustryReportFactsPortAdapter.class)
                .readSnapshot(new SourceQuery(new Partition(new Scope("MAIN", "M0001", STORE),
                        LocalDate.of(2026, 1, 1), 1), new DayEvidence("D1", "P1", 0, "UTC", 0, start,
                        start.plusSeconds(86400)), "ACTOR", List.of(root), 100)).facts();
        return facts.stream().filter(f -> "ORDER_TRANSACTED_AMOUNT".equals(f.metricCode()))
                .mapToLong(f -> f.value().amountMinor()).sum();
    }

    /** 操作记录跟着菜走：在第二桌看得到它在第一桌下的单、移来的那一次，时间都落在刚才（两种时区口径都换对了） */
    private void movedDishShowsWhereItCameFrom(Seated first, Seated second) throws Exception {
        sql.update("UPDATE mch_account SET display_name='小王' WHERE mch_account_no='SF-M0001'");
        var page = host.post("/biz/x/food/table/record/list", Map.of("checkNo", second.check(), "size", 100), staff,
                host.key());
        var records = page.path("records").valueStream().toList();
        var latest = records.getFirst();
        assertThat(latest.path("action").asString()).as(page.toString()).isEqualTo("CHECK_LINE_MOVE");
        assertThat(latest.path("fromCheckNo").asString()).isEqualTo(first.check());
        assertThat(latest.path("reason").asString()).isEqualTo("native moveLines");
        assertThat(latest.path("items")).hasSize(1);
        assertThat(latest.path("actorName").asString()).as(latest.toString()).isEqualTo("小王");
        assertThat(latest.path("fromTable").asString()).isNotEqualTo(latest.path("toTable").asString());
        assertThat(records).anySatisfy(row -> {
            assertThat(row.path("action").asString()).isEqualTo("PLACE_ORDER");
            assertThat(row.path("fromCheckNo").asString()).isEqualTo(first.check());
        });
        assertThat(records).extracting(row -> row.path("action").asString()).contains("OPEN_CHECK", "CHECK_BATCH_MOVE");
        assertThat(records).allSatisfy(row -> assertThat(Instant.parse(row.path("occurredAt").asString()))
                .as(row.toString()).isBetween(Instant.now().minusSeconds(1800), Instant.now().plusSeconds(60)));
        assertThat(records).extracting(row -> row.path("recordNo").asString()).doesNotHaveDuplicates();
    }

    private void move(String action, Seated from, Seated to, Map<String, Object> what) throws Exception {
        var request = new HashMap<String, Object>(what);
        request.put("source", Map.of("checkNo", from.check(), "version", checkVersion(from.check())));
        request.put("target", Map.of("checkNo", to.check(), "version", checkVersion(to.check())));
        request.put("reason", "native " + action);
        host.post("/biz/x/food/business-operations/checkCollaboration/" + action, Map.of("request", request), staff,
                host.key());
    }

    private List<String> billed(Seated table) throws Exception {
        return bill(table).path("batches").valueStream().flatMap(b -> b.path("lines").valueStream())
                .map(l -> l.path("lineNo").asString()).toList();
    }

    private void refused(String path, Object body) throws Exception {
        var result = host.request("POST", path, body, staff, host.key());
        assertThat(result.path("code").asInt()).as(result.toString()).isEqualTo(ErrorCode.CONFLICT.code());
    }

    private Map<String, Object> clearBody(String check) {
        return Map.of("checkNo", check, "version", checkVersion(check), "reason", "native clear",
                "occupancyNos", sql.queryForList("SELECT occupancy_no FROM " + ind("fnb_table_occupancy")
                        + " WHERE check_no=? AND ended_at IS NULL", String.class, check));
    }

    private Map<String, Object> cancelBody(String check, boolean writeOff) {
        return Map.of("checkNo", check, "version", checkVersion(check), "reason", "native walkout",
                "writeOff", writeOff);
    }

    private long checkVersion(String check) {
        return sql.queryForObject("SELECT version FROM " + ind("fnb_check") + " WHERE check_no=?", Long.class, check);
    }

    private String endReason(String check) {
        return sql.queryForObject("SELECT end_reason FROM " + ind("fnb_table_occupancy")
                + " WHERE check_no=? AND ended_at IS NOT NULL", String.class, check);
    }

    private long settlements(String check) {
        return sql.queryForObject("SELECT COUNT(*) FROM fnb_settlement WHERE quote_ref=?", Long.class, "CHECK:" + check);
    }

    private void eatThenPay(Buyer buyer, Map<String, Object> place) throws Exception {
        var table = host.table(staff);
        String check = host.post("/biz/x/food/stores/" + STORE + "/checks", host.openBody(table), staff, host.key())
                .path("check").path("checkNo").asString();
        var session = scan(table, buyer);
        String sessionNo = session.path("sessionNo").asString();
        String access = session.path("accessToken").asString();
        host.post("/biz/x/food/session/authorize", Map.of("checkNo", check, "sessionNo", sessionNo,
                "version", sql.queryForObject("SELECT version FROM " + ind("fnb_guest_session") + " WHERE session_no=?", Long.class,
                        sessionNo)), staff, host.key());
        assertThat(guestMenus(sessionNo, access, buyer)).containsExactly(menu.number());

        String batch = staffPlace(Map.of("checkNo", check), place).path("batchNo").asString();
        toKitchen(batch);
        cookFirstLine(batch);
        assertThat(returnOneDish(batch).path("pending").asBoolean()).isFalse();

        var settlement = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", check), staff, host.key());
        String settlementNo = settlement.path("settlementNo").asString();
        long due = settlement.path("dueMinor").asLong();
        assertThat(due).as("只收没退的那一道").isEqualTo(sql.queryForObject(
                "SELECT price FROM prd_sku WHERE sku_no=? AND market='TW'", Long.class, menu.skuNo()));
        assertThat(checkStatus(check)).isEqualTo("SETTLING");

        collect(settlement.path("storeOrderNo").asString(), due);

        assertThat(await("SETTLED", "SELECT status FROM fnb_settlement WHERE settlement_no=?", settlementNo))
                .isEqualTo("SETTLED");
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", check)).isEqualTo("CLOSED");
        assertThat(newOrderNotices(settlement.path("storeOrderNo").asString())).as("菜早就做过，付清不算新单").isEmpty();
        // 同一张桌单的事件按发生顺序投：开台、结帐中都不动会话，关单才收回
        var events = sql.queryForList("SELECT event_no FROM sys_outbox WHERE aggregate_id=?"
                + " AND event_type='FOOD_CHECK_CHANGED' ORDER BY id", String.class, check);
        for (String event : events) {
            assertThat(revoked(sessionNo)).isFalse();
            host.deliver(event, FoodOutboxRouting.CHECK_SESSIONS_HANDLER);
        }
        // 结完帐还能退做好的那道，钱从结帐的门店订单退
        var refund = returnDish(batch, foodLines(batch).getFirst()).path("refund");
        assertThat(refund.path("status").asString()).as(refund.toString()).isEqualTo("SUCCEEDED");
        assertThat(refund.path("amountMinor").asLong()).isEqualTo(due / 100 * 100);
        assertThat(revoked(sessionNo)).as("关单后顾客手上的桌码会话收回").isTrue();
    }

    /** 后付店的店员外带先付：散客留称呼，付清才进厨房，做好打包、凭取餐码取走 */
    @Test
    void walkInTakeawayIsPrepaidInAPostpayStoreAndPickedUpWithItsCode() throws Exception {
        allowWalkInOrders();
        var placed = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("payMode", "PREPAY", "partyName", "王小姐"));
        String batch = placed.path("batchNo").asString();
        String storeOrder = placed.path("subOrderNo").asString();
        assertThat(placed.path("partyName").asString()).isEqualTo("王小姐");
        assertThat(dishesInKitchen(batch)).as("没付款不进厨房").isZero();
        collect(storeOrder, placed.path("amountMinor").asLong());
        acceptPaid(batch, storeOrder);

        packAndHandOver(batch);

        // 散客没有会员端可看，取餐码由店员从订单详情告诉他
        String code = host.ok("GET", "/biz/order/" + storeOrder, null, staff).path("verifyCode").asString();
        assertThat(code).matches("[0-9]{6}");
        var picked = host.post("/biz/x/food/batch/verify-pickup", Map.of("batchNo", batch, "expectedVersion",
                sql.queryForObject("SELECT version FROM ord_store_order WHERE store_order_no=?", Long.class, storeOrder),
                "verifyCode", code), staff, host.key());
        assertThat(picked.path("batchNo").asString()).isEqualTo(batch);
        assertThat(storeOrderStatus(storeOrder)).isEqualTo("COMPLETED");
        takenOnlyOnce(batch, storeOrder, code);
        collectedOnce(storeOrder, placed.path("amountMinor").asLong());
    }

    /** 后付外带的开关默认关：没有零售能收的款之前，店员下不了这种单 */
    @Test
    void postpayTakeawayStaysClosedByDefault() throws Exception {
        allowWalkInOrders();
        String cart = staffCart(Map.of("fulfillment", "PICKUP"));
        var refused = host.request("POST", "/biz/x/food/batch/place",
                quoted(cart, Map.of("partyName", "王小姐")), staff, host.key());
        assertThat(refused.path("code").asInt()).isNotZero();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_order_batch") + " WHERE cart_no=?", Long.class,
                cart)).isZero();
    }

    /** 分道上菜：排了道次的菜下单后等叫，叫起才能做；没排的照常做 */
    @Test
    void aDishInALaterCourseWaitsUntilItIsFired() throws Exception {
        var table = host.table(staff);
        String check = host.post("/biz/x/food/stores/" + STORE + "/checks", host.openBody(table), staff, host.key())
                .path("check").path("checkNo").asString();
        var course = host.post("/biz/x/food/course/create", Map.of("checkNo", check, "name", "主菜", "sequenceNo", 2),
                staff, host.key());
        String courseNo = course.path("courseNo").asString();
        courses.put("B", courseNo);
        String batch = staffPlace(Map.of("checkNo", check), Map.of("buyerNo", buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        assertThat(taskStatus(batch, "A")).containsOnly("QUEUED");
        assertThat(taskStatus(batch, "B")).containsOnly("HELD");

        host.post("/biz/x/food/course/status/update", Map.of("courseNo", courseNo, "version",
                course.path("version").asLong(), "action", "FIRE"), staff, host.key());
        assertThat(taskStatus(batch, "B")).containsOnly("QUEUED");
        assertThat(host.post("/biz/x/food/course/list", Map.of("checkNo", check), staff, host.key())
                .path(0).path("status").asString()).isEqualTo("FIRED");
        // 叫起之后才加的同道菜直接做，不再等
        String later = staffPlace(Map.of("checkNo", check), Map.of("buyerNo", buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(later);
        assertThat(taskStatus(later, "B")).containsOnly("QUEUED");
    }

    private List<String> taskStatus(String batch, String ref) {
        return sql.queryForList("SELECT t.status FROM " + ind("fnb_kitchen_task") + " t JOIN " + ind("fnb_order_line")
                + " l ON l.food_line_no=t.food_line_no WHERE l.batch_no=? AND l.source_line_ref=?", String.class,
                batch, ref);
    }

    private boolean revoked(String sessionNo) {
        return sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_guest_session") + " WHERE session_no=? AND revoked_at IS NOT NULL",
                Long.class, sessionNo) == 1;
    }

    private String checkStatus(String check) {
        return sql.queryForObject("SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", String.class, check);
    }
}

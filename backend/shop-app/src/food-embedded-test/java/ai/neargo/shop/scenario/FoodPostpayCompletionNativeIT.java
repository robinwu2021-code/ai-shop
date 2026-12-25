package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import ai.neargo.shop.food.service.DiningTransactionRecoveryService;
import ai.neargo.shop.food.service.FoodMaintenanceService;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** 先吃后付：每批的点菜单随上菜完成，结帐单付清即完成（TDD-餐饮先付换桌与完成 §1） */
class FoodPostpayCompletionNativeIT extends FoodPayFlowNativeSupport {
    @Autowired FoodMaintenanceService maintenance;

    @MockitoSpyBean IndustryFulfillmentPort fulfillment;
    @Autowired DiningTransactionRecoveryService recovery;

    @Override String payPolicy() { return "POSTPAY"; }

    @BeforeEach
    void matchTheRealTradeSchema() { dropLegacyPartyChecks(); }

    @Test
    void servedBatchCompletesAndTheBillCompletesWhenPaid() throws Exception {
        var seated = seat();
        String batch = place(seated);
        for (String dish : foodLines(batch)) cook(dish, batch);
        serve(batch, foodLines(batch).toArray(String[]::new));
        assertThat(retailOrder(batch)).isEqualTo("COMPLETED");

        assertThat(payBill(seated)).isEqualTo("COMPLETED");

        // 付清后桌子由补做扫描转待清：操作记录看得出是系统放台，不是店员清台
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", seated.check()))
                .isEqualTo("CLOSED");
        maintenance.run(FoodMaintenanceService.Task.TABLE_RECOVERY, 100);
        var records = host.post("/biz/x/food/table/record/list", Map.of("checkNo", seated.check(), "size", 100), staff,
                host.key()).path("records").valueStream().toList();
        assertThat(records).extracting(row -> row.path("action").asString())
                .containsOnlyOnce("TABLE_RELEASED", "PAID").doesNotContain("CLEAR", "CHECK_SERVICE_RELEASE");
        assertThat(records.getFirst().path("actorKind").asString()).as(records.toString()).isEqualTo("SYSTEM");
    }

    /** 最后一次「已上」时零售不通：恢复后一轮内完成，物料不多出 */
    @Test
    void aReportRetailMissedIsSentByTheNextRecoveryRound() throws Exception {
        var seated = seat();
        String batch = place(seated);
        for (String dish : foodLines(batch)) cook(dish, batch);
        var stock = ledgerOnHand();
        doThrow(new IllegalStateException("retail down")).when(fulfillment).fulfill(any(), any());
        assertThat(handover(batch, foodLines(batch).toArray(String[]::new)).path("code").asInt()).isNotZero();
        ageHandovers(batch);
        recovery.recoverDue(100);
        assertThat(retailOrder(batch)).as("零售还不通").isNotEqualTo("COMPLETED");
        assertThat(reportedHandovers(batch)).isZero();

        doCallRealMethod().when(fulfillment).fulfill(any(), any());
        recovery.recoverDue(100);
        assertThat(retailOrder(batch)).isEqualTo("COMPLETED");
        assertThat(reportedHandovers(batch)).isEqualTo(1);
        recovery.recoverDue(100);
        assertThat(ledgerOnHand()).isEqualByComparingTo(stock);
        verify(fulfillment, times(3)).fulfill(argThat(c -> c != null && c.reference().subOrderNo()
                .equals(storeOrder(batch))), any());
    }

    /** 上过的一道没报成就退掉了，再上另一道：退掉的不报，剩下的上完照样完成 */
    @Test
    void aDishReturnedAfterItsMissedReportIsLeftOut() throws Exception {
        var seated = seat();
        String batch = place(seated);
        String first = foodLines(batch).getFirst(), last = foodLines(batch).getLast();
        for (String dish : foodLines(batch)) cook(dish, batch);
        doThrow(new IllegalStateException("retail down")).when(fulfillment).fulfill(any(), any());
        handover(batch, first);
        doCallRealMethod().when(fulfillment).fulfill(any(), any());
        returnLine(batch, first, "LOSS");
        serve(batch, last);
        assertThat(retailOrder(batch)).isEqualTo("COMPLETED");
        assertThat(reportedHandovers(batch)).isEqualTo(2);
    }

    /** 没付款前退一道：应收减掉，剩下的上完点菜单照样完成 */
    @Test
    void returnedBeforePayingThenTheRestServed() throws Exception {
        var seated = seat();
        String batch = place(seated);
        cookFirstLine(batch);
        stopAndReturn(batch, foodLines(batch).getLast());
        serve(batch, foodLines(batch).getFirst());
        assertThat(retailOrder(batch)).isEqualTo("COMPLETED");
        assertThat(payBill(seated)).isEqualTo("COMPLETED");
    }

    /** 付清时一道没上、一道没叫起：桌子照样用餐中，付清后还能叫起、做、上；最后一道上完当场转待清 */
    @Test
    void aPaidTableStaysInUseUntilItsLastDishIsServed() throws Exception {
        var seated = seat();
        var course = host.post("/biz/x/food/course/create", Map.of("checkNo", seated.check(), "name", "主菜",
                "sequenceNo", 2), staff, host.key());
        courses.put("B", course.path("courseNo").asString());
        String batch = place(seated);
        payBill(seated);
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", seated.check()))
                .isEqualTo("CLOSED");
        maintenance.run(FoodMaintenanceService.Task.TABLE_RECOVERY, 100);
        assertThat(turnover(seated)).isEqualTo("IN_USE");

        host.post("/biz/x/food/course/status/update", Map.of("courseNo", course.path("courseNo").asString(), "version",
                course.path("version").asLong(), "action", "FIRE"), staff, host.key());
        String first = foodLines(batch).getFirst(), last = foodLines(batch).getLast();
        cook(first, batch);
        serve(batch, first);
        assertThat(turnover(seated)).isEqualTo("IN_USE");
        cook(last, batch);
        serve(batch, last);
        assertThat(turnover(seated)).isEqualTo("TO_CLEAN");
        assertThat(sql.queryForObject("SELECT o.ended_at>c.closed_at FROM " + ind("fnb_table_occupancy") + " o JOIN "
                + ind("fnb_check") + " c ON c.check_no=o.check_no WHERE o.check_no=?", Boolean.class, seated.check()))
                .as("离开的时间在付清之后").isTrue();
    }

    /** 付清后最后一道打翻，报损并重做：桌子还在用餐中，重做单看得到；开始做再扣一次料，上完才转待清 */
    @Test
    void theLastDishOfAPaidTableIsLostAndRemade() throws Exception {
        var seated = seat();
        String batch = place(seated);
        payBill(seated);
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", seated.check()))
                .isEqualTo("CLOSED");
        String first = foodLines(batch).getFirst(), last = foodLines(batch).getLast();
        cook(first, batch);
        serve(batch, first);
        cook(last, batch);
        var stock = ledgerOnHand();
        String task = sql.queryForObject("SELECT task_no FROM " + ind("fnb_kitchen_task") + " WHERE food_line_no=?"
                + " AND task_role='MAKE'", String.class, last);
        var body = Map.of("taskNo", task, "version", host.taskVersion(task), "qty", 1, "reason", "打翻了");
        String key = host.key();
        var ticket = host.post("/biz/x/food/task/loss-remake/create", body, staff, key);
        assertThat(host.post("/biz/x/food/task/loss-remake/create", body, staff, key).path("ticketNo"))
                .isEqualTo(ticket.path("ticketNo"));
        maintenance.run(FoodMaintenanceService.Task.TABLE_RECOVERY, 100);
        assertThat(turnover(seated)).isEqualTo("IN_USE");
        assertThat(ledgerOnHand()).as("报损不退也不再扣").isEqualByComparingTo(stock);

        String remade = ticket.path("tasks").get(0).path("taskNo").asString();
        for (String step : List.of("start", "ready"))
            host.post("/biz/x/food/tasks/" + remade + ":" + step, Map.of("version", host.taskVersion(remade), "qty", 1,
                    "reason", "native " + step), staff, host.key());
        assertThat(ledgerOnHand()).isEqualByComparingTo(stock.subtract(BigDecimal.ONE));
        serve(batch, last);
        assertThat(turnover(seated)).isEqualTo("TO_CLEAN");
        assertThat(retailOrder(batch)).isEqualTo("COMPLETED");
    }

    /** 付清后菜没上完，店员照样能清台：桌子空闲，记录里是店员清的；厨房的任务原样留着 */
    @Test
    void staffCleanAPaidTableBeforeItsDishesAreServed() throws Exception {
        var seated = seat();
        String batch = place(seated);
        payBill(seated);
        assertThat(await("CLOSED", "SELECT status FROM " + ind("fnb_check") + " WHERE check_no=?", seated.check()))
                .isEqualTo("CLOSED");
        String table = sql.queryForObject("SELECT table_no FROM " + ind("fnb_table_occupancy") + " WHERE check_no=?",
                String.class, seated.check());
        host.post("/biz/x/food/table/clean", Map.of("tableNo", table, "version", sql.queryForObject("SELECT version FROM "
                + ind("fnb_table") + " WHERE table_no=?", Long.class, table)), staff, host.key());
        maintenance.run(FoodMaintenanceService.Task.TABLE_RECOVERY, 100);
        assertThat(turnover(seated)).isEqualTo("IDLE");
        assertThat(host.post("/biz/x/food/table/record/list", Map.of("checkNo", seated.check(), "size", 100), staff,
                host.key()).path("records").valueStream().map(row -> row.path("action").asString()).toList())
                .containsOnlyOnce("CLEAN_TABLE").doesNotContain("TABLE_RELEASED");
        assertThat(sql.queryForList("SELECT DISTINCT t.status FROM " + ind("fnb_kitchen_task") + " t JOIN "
                + ind("fnb_order_line") + " l ON l.food_line_no=t.food_line_no WHERE l.batch_no=?", String.class, batch))
                .containsExactly("QUEUED");
    }

    private String turnover(Seated seated) {
        return sql.queryForObject("SELECT turnover_state FROM " + ind("fnb_table") + " WHERE table_no=(SELECT table_no FROM "
                + ind("fnb_table_occupancy") + " WHERE check_no=?)", String.class, seated.check());
    }

    private String place(Seated seated) throws Exception {
        String batch = staffPlace(Map.of("checkNo", seated.check()), Map.of("buyerNo", seated.buyer().userNo()))
                .path("batchNo").asString();
        toKitchen(batch);
        return batch;
    }

    private String payBill(Seated seated) throws Exception {
        var settlement = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", seated.check()), staff,
                host.key());
        String bill = settlement.path("storeOrderNo").asString();
        collect(bill, settlement.path("dueMinor").asLong());
        return storeOrderStatus(bill);
    }

    private String retailOrder(String batch) {
        return storeOrderStatus(storeOrder(batch));
    }

    private String storeOrder(String batch) {
        return sql.queryForObject("SELECT store_order_no FROM " + ind("fnb_core_order_binding") + " WHERE batch_no=?",
                String.class, batch);
    }
}

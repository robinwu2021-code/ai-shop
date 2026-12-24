package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.food.service.FoodMaintenanceService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;

/** 先吃后付：每批的点菜单随上菜完成，结帐单付清即完成（TDD-餐饮先付换桌与完成 §1） */
class FoodPostpayCompletionNativeIT extends FoodPayFlowNativeSupport {
    @Autowired FoodMaintenanceService maintenance;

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
        return storeOrderStatus(sql.queryForObject("SELECT store_order_no FROM " + ind("fnb_core_order_binding")
                + " WHERE batch_no=?", String.class, batch));
    }
}

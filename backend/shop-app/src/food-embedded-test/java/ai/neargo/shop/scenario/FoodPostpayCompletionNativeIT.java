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

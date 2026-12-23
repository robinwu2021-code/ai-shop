package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

/** 先吃后付：每批的点菜单随上菜完成，结帐单付清即完成（TDD-餐饮先付换桌与完成 §1） */
class FoodPostpayCompletionNativeIT extends FoodPayFlowNativeSupport {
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

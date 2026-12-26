package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.trade.service.OrderService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Map;

/** PF-05：先付单一直没付，到期自动关单；批次作废、购物车与桌子放回，同一张桌能再下单。 */
class FoodPrepayTimeoutNativeIT extends FoodPayFlowNativeSupport {
    @Autowired OrderService orders;

    @Override String payPolicy() { return "PREPAY"; }

    @Test
    void unpaidOrderIsClosedOnTimeAndTheTableOrdersAgain() throws Exception {
        String table = host.table(staff).path("tableNo").asString();
        var place = Map.<String, Object>of("buyerNo", buyer().userNo(), "tableNo", table);
        var placed = staffPlace(Map.of(), place);
        String batch = placed.path("batchNo").asString();
        String order = placed.path("subOrderNo").asString();
        tradeSql().update("UPDATE ord_pay_group SET pay_deadline_at=1 WHERE pay_group_no="
                + "(SELECT pay_group_no FROM ord_store_order WHERE store_order_no=?)", order);
        assertThat(orders.closeExpiredOrders(System.currentTimeMillis()).done()).as("自动关单任务做的就是这一步").isPositive();
        assertThat(await("CANCELLED", "SELECT status FROM " + ind("fnb_order_batch") + " WHERE batch_no=?", batch))
                .isEqualTo("CANCELLED");
        // 放桌在批次作废之后另做一步，要等
        assertThat(await("0", "SELECT COUNT(*) FROM " + ind("fnb_table_occupancy")
                + " WHERE table_no=? AND ended_at IS NULL", table)).as("桌子放回").isEqualTo("0");

        var again = staffPlace(Map.of(), place);
        collect(again.path("subOrderNo").asString(), again.path("amountMinor").asLong());
        acceptPaid(again.path("batchNo").asString(), again.path("subOrderNo").asString());
    }
}

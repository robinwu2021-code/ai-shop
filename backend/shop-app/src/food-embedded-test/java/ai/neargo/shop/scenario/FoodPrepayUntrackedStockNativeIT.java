package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 先付堂食：新菜设成不记库存、一件库存都没有，下单、付清、上菜、退菜走得完。菜单整类只发布一次，单独起一套环境 */
@TestPropertySource(properties = "food.native.menu=prepay-untracked")
class FoodPrepayUntrackedStockNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }
    @Override String stockKind() { return "FINISHED_SKU"; }

    @Test
    void newDishWithNoStockIsPaidServedAndReturned() throws Exception {
        withUntrackedDishAndNoStock(() -> {
            var placed = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(), "tableNo",
                    host.table(staff).path("tableNo").asString()));
            String batch = placed.path("batchNo").asString();
            String order = placed.path("subOrderNo").asString();
            collect(order, placed.path("amountMinor").asLong());
            assertThat(await("ACCEPTED", "SELECT status FROM " + ind("fnb_order_batch") + " WHERE batch_no=?", batch))
                    .isEqualTo("ACCEPTED");
            toKitchen(batch);
            cookAndServeUntracked(batch);
            assertThat(storeOrderStatus(order)).as("上完就完成，不停在待履约").isEqualTo("COMPLETED");
            var refund = stopAndReturn(batch, foodLines(batch).getLast()).path("refund");
            assertThat(refund.path("status").asString()).as(refund.toString()).isEqualTo("SUCCEEDED");
        });
    }
}

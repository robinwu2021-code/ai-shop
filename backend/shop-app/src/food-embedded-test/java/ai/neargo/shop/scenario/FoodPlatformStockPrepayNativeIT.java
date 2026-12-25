package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** 先付（首店-库存归谁管 §4 第 2、3 条） */
class FoodPlatformStockPrepayNativeIT extends FoodPlatformStockNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }

    private Map<String, Object> table() throws Exception {
        return Map.of("buyerNo", buyer().userNo(), "tableNo", host.table(staff).path("tableNo").asString());
    }

    @Test
    void staffCollectsServesAndReturnsOneDish() throws Exception {
        withUntrackedDishAndNoStock(() -> {
            var placed = staffPlace(Map.of(), table());
            String batch = placed.path("batchNo").asString(), order = placed.path("subOrderNo").asString();
            collect(order, placed.path("amountMinor").asLong());
            accepted(batch);
            cookAndServeUntracked(batch);
            assertThat(storeOrderStatus(order)).isEqualTo("COMPLETED");
            var refund = stopAndReturn(batch, foodLines(batch).getLast()).path("refund");
            assertThat(refund.path("status").asString()).as(refund.toString()).isEqualTo("SUCCEEDED");
        });
    }

    @Test
    void customerPaysOnlineThenTheWholeOrderIsRefunded() throws Exception {
        withUntrackedDishAndNoStock(() -> {
            var order = customerPlace();
            String root = order.placed().path("orderNo").asString();
            String batch = order.placed().path("batchNo").asString();
            String storeOrder = order.placed().path("subOrderNo").asString();
            pay(settle(order), order.buyer());
            assertThat(nearPay.markPaid(root)).as("渠道收到钱").isNotNull();
            assertThat(host.ok("GET", "/mp/order/" + root + "/pay-result", null, order.buyer().token())
                    .path("status").asString()).isEqualTo("PAID");
            accepted(batch);

            host.post("/biz/store-orders/refunds", Map.of("storeOrderNo", storeOrder, "amountMinor",
                    order.placed().path("amountMinor").asLong(), "reason", "native whole", "requestKey", host.key()),
                    staff, host.key());
            assertThat(storeOrderStatus(storeOrder)).isEqualTo("REFUNDED");
        });
    }

    @Test
    void unpaidOrdersAreCancelledByStaffAndByTheCustomer() throws Exception {
        withUntrackedDishAndNoStock(() -> {
            var placed = staffPlace(Map.of(), table());
            String batch = placed.path("batchNo").asString();
            assertThat(host.post("/biz/x/food/batch/cancel", Map.of("batchNo", batch, "version", batchVersion(batch),
                    "reason", "native cancel"), staff, host.key()).path("status").asString()).isEqualTo("CANCELLED");
            assertThat(storeOrderStatus(placed.path("subOrderNo").asString())).isEqualTo("CANCELLED");

            var own = customerPlace();
            pay(settle(own), own.buyer());
            assertThat(mp("/mp/x/food/batch/cancel", Map.of("batchNo", own.placed().path("batchNo").asString()),
                    own.buyer(), null).path("status").asString()).isEqualTo("CANCELLED");
            assertThat(storeOrderStatus(own.placed().path("subOrderNo").asString())).isEqualTo("CANCELLED");
        });
    }

    @Test
    void aCountedDishIsRefusedByNameAndTheSameCartGoesOnceItIsUncounted() throws Exception {
        stockedAtThePlatform(() -> {
            var place = table();
            String cart = refusedWithItsName(Map.of(), place);
            withUntrackedDishAndNoStock(() -> {
                assertThat(shownAsUnsellable("DINE_IN")).as("能卖的不标").isFalse();
                assertThat(submit(cart, place).path("status").asString()).isEqualTo("BOUND");
            });
        });
    }
}

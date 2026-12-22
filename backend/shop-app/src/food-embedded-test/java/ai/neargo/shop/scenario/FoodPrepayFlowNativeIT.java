package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/**
 * 先付后吃整条链：下单 → 收款 → 受理进厨房 → 开工 → 退一道菜 → 退款。
 * 两种收款各一条（店员当面收、顾客扫桌码自己付），外加没付就撤。
 */
class FoodPrepayFlowNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }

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
        cookFirstLine(batch, 0);
        refundOneDish(batch, storeOrder, amount);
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
        cookFirstLine(batch, 0);
        refundOneDish(batch, storeOrder, placed.path("amountMinor").asLong());
    }

    /** 顾客自己下的外带到店当面付：收清后同样受理进厨房，他没付的结帐单取消 */
    @Test
    void customerPickupPaidAtTheCounterIsAcceptedAndCooked() throws Exception {
        var order = customerPickup();
        String batch = order.placed().path("batchNo").asString();
        String storeOrder = order.placed().path("subOrderNo").asString();
        var settlement = settle(order);
        assertThat(settlement.path("payMethods").valueStream().map(m -> m.path("payChannel").asString()).toList())
                .containsExactly("LINEPAY");
        assertThat(dishesInKitchen(batch)).as("没付款不进厨房").isZero();

        collect(storeOrder, order.placed().path("amountMinor").asLong());

        acceptPaid(batch, storeOrder);
        assertThat(sql.queryForObject("SELECT status FROM fnb_settlement WHERE settlement_no=?", String.class,
                settlement.path("settlementNo").asString())).isEqualTo("CANCELLED");
        cookFirstLine(batch, 0);
    }

    @Test
    void staffCancelsAnUnpaidPrepayOrderAndTheRetailOrderCloses() throws Exception {
        var placed = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(),
                "tableNo", host.table(staff).path("tableNo").asString()));
        String batch = placed.path("batchNo").asString();
        var cancelled = host.post("/biz/x/food/batch/cancel", Map.of("batchNo", batch,
                "version", batchVersion(batch), "reason", "native cancel"), staff, host.key());
        assertThat(cancelled.path("status").asString()).isEqualTo("CANCELLED");
        assertThat(storeOrderStatus(placed.path("subOrderNo").asString())).isEqualTo("CANCELLED");
        assertThat(dishesInKitchen(batch)).isZero();
    }
}

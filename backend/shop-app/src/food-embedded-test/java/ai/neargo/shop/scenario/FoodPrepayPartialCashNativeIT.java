package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.Map;

/**
 * 店员先收部分现金、顾客又在线上付全额（零售-先收部分现金再线上付全额.md）：顾客扫码下先付单，店员与顾客都走真接口。
 * <b>记的是现状，不是想要的结果</b>：多收的钱留在单上，没标异常，也没人退。修好后要跟着改。
 */
@TestPropertySource(properties = "shop.order.online-pay.unified=true")
class FoodPrepayPartialCashNativeIT extends FoodPayFlowNativeSupport {
    private static final long CASH = 4000;

    @Autowired private OfflinePaymentMapper payments;

    @Override String payPolicy() { return "PREPAY"; }

    @Test
    @DisplayName("★★★ 现状：店员先收部分现金，顾客打开付款页仍要付全额；付完多收一份现金的钱，没有标异常")
    void cashFirstThenTheCustomerPaysInFull() throws Exception {
        var order = customerPlace();
        cash(order);
        var settlement = settle(order);
        pay(settlement, order.buyer());
        paidTwice(order);
    }

    @Test
    @DisplayName("★★★ 现状：顾客先打开付款页，店员仍收得进部分现金；顾客照全额付完，一样多收")
    void pageOpenThenCashThenTheCustomerPaysInFull() throws Exception {
        var order = customerPlace();
        pay(settle(order), order.buyer());
        cash(order);
        paidTwice(order);
    }

    private void cash(CustomerOrder order) throws Exception {
        host.post("/biz/payment/offline-records", Map.of("amountMinor", CASH, "currency", "TWD", "method", "CASH",
                "orderNo", storeOrder(order)), staff, host.key());
        assertThat(storeOrderStatus(storeOrder(order))).isEqualTo("WAIT_PAY");
    }

    private void paidTwice(CustomerOrder order) throws Exception {
        String root = order.placed().path("orderNo").asString();
        long due = order.placed().path("amountMinor").asLong();
        assertThat(due).isGreaterThan(CASH);
        nearPay.markPaid(root);
        assertThat(nearPay.paid(root).amountMinor()).as("线上收的是全额").isEqualTo(due);
        assertThat(host.ok("GET", "/mp/order/" + root + "/pay-result", null, order.buyer().token())
                .path("status").asString()).isEqualTo("PAID");

        acceptPaid(order.placed().path("batchNo").asString(), storeOrder(order));
        assertThat(received(order)).containsExactly(tuple("OFFLINE", CASH, null), tuple("ONLINE", due, null));
        assertThat(DataScopeContext.executeWithoutScope(() -> payments.lateOnlinePayments(1000)))
                .as("自动退款任务取数时挑不到它").noneMatch(row -> row.containsValue(storeOrder(order)));
        assertThat(host.ok("POST", "/biz/store-orders/refunds/preview", Map.of("storeOrderNo", storeOrder(order)),
                staff).path("refundableMinor").asLong()).as("店员能退的包含多收的").isEqualTo(due + CASH);
    }

    private List<Tuple> received(CustomerOrder order) {
        return sql.query("SELECT source, amount_minor, exception_reason FROM ord_payment WHERE store_order_no=?"
                + " AND deleted=0 ORDER BY id", (r, i) -> tuple(r.getString(1), r.getLong(2), r.getString(3)),
                storeOrder(order));
    }

    private static String storeOrder(CustomerOrder order) {
        return order.placed().path("subOrderNo").asString();
    }
}

package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.payclient.port.InMemoryAcquiring;
import ai.neargo.shop.spi.pay.PaymentPort;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

import java.util.Map;

/**
 * 先付整条链接收单 v2 的真端口（TDD-餐饮先付接收单v2）：假的只剩 near-pay 的接口本身，
 * 登记、发起、查单、关单都走 .81 用的那几个类。业务类型与 .81 一样打开统一口径。
 */
@TestPropertySource(properties = "shop.order.online-pay.unified=true")
class FoodPrepayAcquiringFlowNativeIT extends FoodPayFlowNativeSupport {
    private InMemoryAcquiring acquiring;

    @Override String payPolicy() { return "PREPAY"; }

    @BeforeEach
    void useAcquiringPorts() {
        acquiring = new InMemoryAcquiring(PaymentPort.PAY_GROUP, null);
        doAnswer(c -> acquiring.payments.open(c.getArgument(0))).when(nearPay).open(any());
        doAnswer(c -> acquiring.initiation.initiateIndustry(c.getArgument(0))).when(nearPay).initiateIndustry(any());
        doAnswer(c -> acquiring.initiation.replaySafe()).when(nearPay).replaySafe();
        doAnswer(c -> acquiring.payments.query(c.getArgument(0))).when(nearPay).query(any());
        doAnswer(c -> acquiring.payments.refresh(c.getArgument(0))).when(nearPay).refresh(any());
        doAnswer(c -> acquiring.payments.success(c.getArgument(0))).when(nearPay).success(any());
        doAnswer(c -> acquiring.payOrders.createPayment(c.getArgument(0))).when(nearPay).createPayment(any());
        doAnswer(c -> acquiring.payOrders.queryPayment(c.getArgument(0), c.getArgument(1), c.getArgument(2)))
                .when(nearPay).queryPayment(any(), any(), any());
        doAnswer(c -> acquiring.payOrders.closePayment(c.getArgument(0), c.getArgument(1), c.getArgument(2),
                c.getArgument(3))).when(nearPay).closePayment(any(), any(), any(), any());
        // 退款也认这里建的支付单：单号或业务类型不对就与 near-pay 一样回找不到
        doAnswer(c -> {
            PaymentPort.InternalRefundCmd refund = c.getArgument(0);
            if (acquiring.payOrders.queryPayment(refund.bizType(), refund.payOrderNo()) == null)
                throw BizException.of(ErrorCode.PAY_ORDER_NOT_FOUND);
            return new PaymentPort.RefundHandle("PR-" + refund.outRefundNo(), "SUCCEEDED", null);
        }).when(nearPay).requestRefund(any());
    }

    @Test
    void lostReplyThenRetryPaysOnceAndReachesTheKitchen() throws Exception {
        var order = customerPlace();
        String root = order.placed().path("orderNo").asString();
        String batch = order.placed().path("batchNo").asString();
        String storeOrder = order.placed().path("subOrderNo").asString();
        acquiring.loseStartReplies = 1;

        var settlement = settle(order);
        String key = host.key();
        pay(settlement, order.buyer(), key);
        assertThat(paymentState(root)).as("没等到应答，不当失败").isEqualTo("UNKNOWN");
        var retried = pay(settlement, order.buyer(), key);
        assertThat(paymentState(root)).isEqualTo("READY");
        assertThat(retried.path("payment").path("payParams").path("url").asString()).as("顾客拿到付款地址")
                .startsWith("https://pay.example/");
        pay(settlement, order.buyer(), key);

        assertThat(acquiring.orderCount()).as("一张支付单").isEqualTo(1);
        assertThat(acquiring.attemptCount(root)).as("一笔尝试").isEqualTo(1);
        assertThat(acquiring.bizType(root)).isEqualTo("PAY_GROUP");

        acquiring.pay(root, "LINE_PAY");
        assertThat(host.ok("GET", "/mp/order/" + root + "/pay-result", null, order.buyer().token())
                .path("status").asString()).isEqualTo("PAID");
        acceptPaid(batch, storeOrder);
        assertThat(sql.queryForObject("SELECT method FROM ord_payment WHERE store_order_no=? AND source='ONLINE'"
                + " AND purpose='PAY'", String.class, storeOrder)).as("顾客怎么付的记在收款流水上").isEqualTo("LINE_PAY");
        cookFirstLine(batch);
        refundOneDish(batch, storeOrder, order.placed().path("amountMinor").asLong());
    }

    @Test
    void cancellingClosesTheSamePayOrder() throws Exception {
        var order = customerPlace();
        String root = order.placed().path("orderNo").asString();
        String batch = order.placed().path("batchNo").asString();
        pay(settle(order), order.buyer());

        JsonNode cancelled = mp("/mp/x/food/batch/cancel", Map.of("batchNo", batch), order.buyer(), null);

        assertThat(cancelled.path("status").asString()).isEqualTo("CANCELLED");
        assertThat(acquiring.status(root)).isEqualTo("CLOSED");
        assertThat(acquiring.orderCount()).isEqualTo(1);
    }

    private String paymentState(String root) {
        return sql.queryForObject("SELECT payment_state FROM ord_industry_order_source WHERE order_no=?",
                String.class, root);
    }
}

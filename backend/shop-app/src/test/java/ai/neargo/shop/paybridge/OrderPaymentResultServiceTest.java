package ai.neargo.shop.paybridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.paybridge.impl.OrderPaymentResultServiceImpl;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.spi.trade.OrderRepairPort;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort.Outcome;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.mapper.TradeMappers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** TDD-订单支付改走near-pay收单v2 AC7：商城单支付成功推送。 */
class OrderPaymentResultServiceTest {

    private static final String RAW = """
            {"schemaVersion":1,"stateVersion":2,"eventId":"PAYMENT_SUCCEEDED|PO1|2","eventType":"PAYMENT_SUCCEEDED",\
            "payAppId":null,"sourceType":null,"sourceId":null,"payOrderNo":"PO1","outOrderNo":"O1","bizType":"MALL_ORDER",\
            "bizNo":"O1","storeId":null,"market":"TW","currency":"TWD","amountMinor":10000,"paidMinor":10000,\
            "paymentNo":"PAY1","outTradeNo":"RQ1","payChannel":"NEWEBPAY","channelTradeNo":"T1","succeededAt":1000,\
            "merchantNo":"PM1","storeNo":"ST1","platformProduct":"NEWEBPAY_CARD_ONETIME"}""";

    private final TradeMappers.OrderMapper orders = mock(TradeMappers.OrderMapper.class);
    private final SettlePort settle = mock(SettlePort.class);
    private final OrderRepairPort repair = mock(OrderRepairPort.class);
    private final OrderPaymentResultService service = new OrderPaymentResultServiceImpl(orders, settle, repair);

    private static OrdOrder order(String status) {
        var o = new OrdOrder();
        o.setPayGroupNo("O1");
        o.setUserNo("U1");
        o.setStatus(status);
        o.setPayAmount(10000L);
        o.setCurrency("TWD");
        return o;
    }

    private static SettlePort.PaymentReceipt receipt(String outTradeNo, long amount) {
        return new SettlePort.PaymentReceipt("PAY1", "O1", "U1", "NEWEBPAY_CARD_ONETIME", "RQ1", amount, "TWD",
                "SUCCESS", null, outTradeNo);
    }

    private static String sha(String raw) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void confirmsByQueryThenMarksPaidWithQueriedTradeNo() throws Exception {
        when(orders.selectOne(any())).thenReturn(order(OrdOrder.WAIT_PAY));
        when(settle.successPayment("O1")).thenReturn(receipt("PO1", 10000));

        var ack = service.receive(RAW);

        verify(repair).markPaid("O1", "NEWEBPAY_CARD_ONETIME", "RQ1");
        assertThat(ack.eventId()).isEqualTo("PAYMENT_SUCCEEDED|PO1|2");
        assertThat(ack.payloadSha256()).isEqualTo(sha(RAW));
        assertThat(ack.status()).isEqualTo("APPLIED");
    }

    @Test
    void terminalAttemptIsRoutedBeforeTheOrderLookup() {
        var terminal = mock(StoreTerminalPaymentResultPort.class);
        var routed = new OrderPaymentResultServiceImpl(orders, settle, repair,
                new StaticListableBeanFactory(Map.of("t", terminal)).getBeanProvider(StoreTerminalPaymentResultPort.class));
        String raw = RAW.replace("\"outOrderNo\":\"O1\"", "\"outOrderNo\":\"TPA2612100000000001\"");
        when(terminal.apply(eq("TPA2612100000000001"), eq("PAYMENT_SUCCEEDED|PO1|2"), any()))
                .thenReturn(Outcome.APPLIED, Outcome.DUPLICATE, Outcome.EXCEPTION, Outcome.PENDING)
                .thenThrow(new IllegalStateException("pay down"));

        assertThat(routed.receive(raw).status()).isEqualTo("APPLIED");
        assertThat(routed.receive(raw).status()).isEqualTo("DUPLICATE");
        assertThat(routed.receive(raw).status()).isEqualTo("IGNORED");
        assertThatThrownBy(() -> routed.receive(raw)).isInstanceOf(ResponseStatusException.class)
                .extracting(e -> ((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThatThrownBy(() -> routed.receive(raw)).isInstanceOf(ResponseStatusException.class)
                .extracting(e -> ((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        verify(orders, never()).selectOne(any());
        verify(repair, never()).markPaid(any(), any(), any());
    }

    /** 三端契约 §3.1：PAYMENT_SUCCEEDED 新增 terminalNo、authCode、card、channelTradeNo，原样交给交易域（以回查为准） */
    @Test
    void terminalCardFactsFromTheContractPayloadAreHandedOver() {
        var terminal = mock(StoreTerminalPaymentResultPort.class);
        var routed = new OrderPaymentResultServiceImpl(orders, settle, repair,
                new StaticListableBeanFactory(Map.of("t", terminal)).getBeanProvider(StoreTerminalPaymentResultPort.class));
        String raw = RAW.replace("\"outOrderNo\":\"O1\"", "\"outOrderNo\":\"TPA2612100000000001\"")
                .replace("\"platformProduct\"", "\"terminalNo\":\"P3-01\",\"authCode\":\"930412\","
                        + "\"card\":{\"brand\":\"VISA\",\"last4\":\"3294\",\"entryMode\":\"CONTACTLESS\"},"
                        + "\"paymentMethod\":\"CARD\",\"platformProduct\"");
        when(terminal.apply(any(), any(), any())).thenReturn(Outcome.APPLIED);

        assertThat(routed.receive(raw).status()).isEqualTo("APPLIED");

        verify(terminal).apply("TPA2612100000000001", "PAYMENT_SUCCEEDED|PO1|2",
                new StoreTerminalPaymentResultPort.PaidFacts("P3-01", "930412", "VISA", "3294", "CONTACTLESS", "T1", 1000L,
                        "CARD"));
        // 旧载荷（没有 P3 字段）也照收，字段为空
        routed.receive(RAW.replace("\"outOrderNo\":\"O1\"", "\"outOrderNo\":\"TPA2612100000000002\""));
        verify(terminal).apply("TPA2612100000000002", "PAYMENT_SUCCEEDED|PO1|2",
                new StoreTerminalPaymentResultPort.PaidFacts(null, null, null, null, null, "T1", 1000L));
    }

    /** 三端契约 §3.2 的关单事件载荷 */
    private static final String CLOSED = """
            {"schemaVersion":1,"eventId":"PAYMENT_CLOSED|PO1|1","eventType":"PAYMENT_CLOSED","bizType":"MALL_ORDER",\
            "bizNo":"SO1","outOrderNo":"TPA2612100000000001","payOrderNo":"PO1","amountMinor":10000,"currency":"TWD",\
            "closedAt":1765400000000,"reason":"CANCELLED"}""";
    /** 三端契约 §3.2 的退款事件载荷 */
    private static final String REFUND = """
            {"schemaVersion":1,"eventId":"REFUND_SUCCEEDED|RF1|1","eventType":"REFUND_SUCCEEDED","bizType":"MALL_ORDER",\
            "bizNo":"SO1","outOrderNo":"TPA2612100000000001","payOrderNo":"PO1","refundNo":"RF1","refundMinor":3000,\
            "refundedMinorTotal":3000,"currency":"TWD","kind":"VOID","refundedAt":1765400000000,"operator":"U9"}""";

    @Test
    void closedAndRefundEventsAreRoutedToTheTerminalAttemptWithoutTouchingOrders() {
        var terminal = mock(StoreTerminalPaymentResultPort.class);
        var routed = new OrderPaymentResultServiceImpl(orders, settle, repair,
                new StaticListableBeanFactory(Map.of("t", terminal)).getBeanProvider(StoreTerminalPaymentResultPort.class));
        when(terminal.closed(any(), any())).thenReturn(Outcome.APPLIED, Outcome.DUPLICATE, Outcome.PENDING);
        when(terminal.refunded(any(), any(), any())).thenReturn(Outcome.APPLIED, Outcome.EXCEPTION, Outcome.PENDING);

        assertThat(routed.receive(CLOSED).status()).isEqualTo("APPLIED");
        assertThat(routed.receive(CLOSED).status()).isEqualTo("DUPLICATE");
        assertThatThrownBy(() -> routed.receive(CLOSED)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");
        verify(terminal, times(3)).closed("TPA2612100000000001", "PAYMENT_CLOSED|PO1|1");

        assertThat(routed.receive(REFUND).status()).isEqualTo("APPLIED");
        assertThat(routed.receive(REFUND).status()).isEqualTo("IGNORED");
        assertThatThrownBy(() -> routed.receive(REFUND)).isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");
        verify(terminal, times(3)).refunded("TPA2612100000000001", "REFUND_SUCCEEDED|RF1|1",
                new StoreTerminalPaymentResultPort.RefundFacts("PO1", "RF1", 3000, 3000, "TWD", "VOID",
                        1765400000000L, "U9"));
        verifyNoInteractions(orders, settle, repair);
    }

    @Test
    void closedAndRefundEventsForMallOrdersAreDeliveredOnlyAndMalformedOnesRejected() {
        var terminal = mock(StoreTerminalPaymentResultPort.class);
        var routed = new OrderPaymentResultServiceImpl(orders, settle, repair,
                new StaticListableBeanFactory(Map.of("t", terminal)).getBeanProvider(StoreTerminalPaymentResultPort.class));
        // 商城单：送达即可
        assertThat(routed.receive(CLOSED.replace("TPA2612100000000001", "O1")).status()).isEqualTo("IGNORED");
        assertThat(routed.receive(REFUND.replace("TPA2612100000000001", "O1")).status()).isEqualTo("IGNORED");
        // eventId 与单号对不上、金额不对、累计小于本笔：400
        for (String bad : List.of(CLOSED.replace("PAYMENT_CLOSED|PO1|1", "PAYMENT_CLOSED|PO2|1"),
                REFUND.replace("REFUND_SUCCEEDED|RF1|1", "REFUND_SUCCEEDED|RF2|1"),
                REFUND.replace("\"refundMinor\":3000", "\"refundMinor\":0"),
                REFUND.replace("\"refundedMinorTotal\":3000", "\"refundedMinorTotal\":2000"),
                REFUND.replace("MALL_ORDER", "TOPUP"))) {
            assertThatThrownBy(() -> routed.receive(bad)).as(bad).isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("400");
        }
        verifyNoInteractions(terminal, orders, settle, repair);
    }

    @Test
    void alreadyPaidIsDuplicateWithoutSecondMark() {
        when(orders.selectOne(any())).thenReturn(order(OrdOrder.PAID));
        assertThat(service.receive(RAW).status()).isEqualTo("DUPLICATE");
        verify(repair, never()).markPaid(any(), any(), any());
    }

    @Test
    void missingOrClosedOrderIsIgnored() {
        when(orders.selectOne(any())).thenReturn(null);
        assertThat(service.receive(RAW).status()).isEqualTo("IGNORED");
        when(orders.selectOne(any())).thenReturn(order(OrdOrder.CLOSED));
        assertThat(service.receive(RAW).status()).isEqualTo("IGNORED");
        verify(repair, never()).markPaid(any(), any(), any());
    }

    @Test
    void mismatchedOrUnconfirmedQueryIsConflictAndNotMarked() {
        when(orders.selectOne(any())).thenReturn(order(OrdOrder.WAIT_PAY));
        when(settle.successPayment("O1")).thenReturn(null);
        assertThatThrownBy(() -> service.receive(RAW)).isInstanceOf(ResponseStatusException.class)
                .extracting(e -> ((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        when(settle.successPayment("O1")).thenReturn(receipt("PO-OTHER", 10000));
        assertThatThrownBy(() -> service.receive(RAW)).isInstanceOf(ResponseStatusException.class);
        when(settle.successPayment("O1")).thenReturn(receipt("PO1", 9900));
        assertThatThrownBy(() -> service.receive(RAW)).isInstanceOf(ResponseStatusException.class);
        verify(repair, never()).markPaid(any(), any(), any());
    }

    @Test
    void queryFailureAsksForRetry() {
        when(orders.selectOne(any())).thenReturn(order(OrdOrder.WAIT_PAY));
        when(settle.successPayment("O1")).thenThrow(new RuntimeException("pay down"));
        assertThatThrownBy(() -> service.receive(RAW)).isInstanceOf(ResponseStatusException.class)
                .extracting(e -> ((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void malformedOrForeignEventIsBadRequest() {
        assertThatThrownBy(() -> service.receive(RAW.replace("\"MALL_ORDER\"", "\"FOOD_CHECK\"")))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(e -> ((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThatThrownBy(() -> service.receive(RAW.replace("PAYMENT_SUCCEEDED|PO1|2", "PAYMENT_SUCCEEDED|PO9|2")))
                .isInstanceOf(ResponseStatusException.class);
    }
}

package ai.neargo.shop.paybridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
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
import ai.neargo.shop.trade.service.PaymentExceptionNotices;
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

    /** 订单改造 C7：线上单统一后的 PAY_GROUP 与商城单同一条路 */
    @Test
    void payGroupResultTakesTheMallPath() {
        when(orders.selectOne(any())).thenReturn(order(OrdOrder.WAIT_PAY));
        when(settle.successPayment("O1")).thenReturn(receipt("PO1", 10000));

        var ack = service.receive(RAW.replace("\"bizType\":\"MALL_ORDER\"", "\"bizType\":\"PAY_GROUP\""));

        verify(repair).markPaid("O1", "NEWEBPAY_CARD_ONETIME", "RQ1");
        assertThat(ack.status()).isEqualTo("APPLIED");
    }

    /** 订单改造 V3：餐饮先付（开关关着时的 FOOD_CHECK）同样回查后入帐，付清后核心发 StoreOrderPaid 给餐饮受理 */
    @Test
    void foodCheckResultTakesTheMallPath() {
        when(orders.selectOne(any())).thenReturn(order(OrdOrder.WAIT_PAY));
        when(settle.successPayment("O1")).thenReturn(receipt("PO1", 10000));

        var ack = service.receive(RAW.replace("\"bizType\":\"MALL_ORDER\"", "\"bizType\":\"FOOD_CHECK\""));

        verify(repair).markPaid("O1", "NEWEBPAY_CARD_ONETIME", "RQ1");
        assertThat(ack.status()).isEqualTo("APPLIED");
    }

    /** 餐饮点餐 M9 步骤 7c：店员已当面收齐（合并支付单带当面收款标记），随后到的线上付款记晚到、自动退；普通已付单照旧只回 DUPLICATE */
    @Test
    void onlinePaymentAfterCounterCollectionIsRecordedAsLate() {
        var settlements = mock(ai.neargo.shop.trade.service.StoreOrderSettlementService.class);
        var routed = new OrderPaymentResultServiceImpl(orders, settle, repair);
        routed.useStoreOrderCollections(null, settlements);
        String raw = RAW.replace("\"bizType\":\"MALL_ORDER\"", "\"bizType\":\"FOOD_CHECK\"");
        var counter = order(OrdOrder.PAID);
        counter.setPayTradeNo("COUNTER:SO1");
        when(orders.selectOne(any())).thenReturn(counter, order(OrdOrder.PAID));
        when(settle.successPayment("O1")).thenReturn(receipt("PO1", 10000));
        when(settlements.recordLateOnline("O1", "PO1", "FOOD_CHECK", 10000, "TWD", "NEWEBPAY_CARD_ONETIME"))
                .thenReturn(true);

        assertThat(routed.receive(raw).status()).isEqualTo("APPLIED");
        assertThat(routed.receive(raw).status()).isEqualTo("DUPLICATE");
        verify(settlements, org.mockito.Mockito.times(1)).recordLateOnline(any(), any(), any(), anyLong(), any(), any());
        verify(repair, never()).markPaid(any(), any(), any());
    }

    /** 读订单时还待付、确认付款前店员刚好收齐：第一笔算数，这笔线上付款记晚到、自动退；没人抢先的照旧只确认一次 */
    @Test
    void onlinePaymentOvertakenByTheCounterIsRecordedAsLate() {
        var settlements = mock(ai.neargo.shop.trade.service.StoreOrderSettlementService.class);
        var routed = new OrderPaymentResultServiceImpl(orders, settle, repair);
        routed.useStoreOrderCollections(null, settlements);
        String raw = RAW.replace("\"bizType\":\"MALL_ORDER\"", "\"bizType\":\"PAY_GROUP\"");
        var counter = order(OrdOrder.PAID);
        counter.setPayTradeNo("COUNTER:SO1");
        var online = order(OrdOrder.PAID);
        online.setPayTradeNo("RQ1");
        when(orders.selectOne(any())).thenReturn(order(OrdOrder.WAIT_PAY), counter, order(OrdOrder.WAIT_PAY), online);
        when(settle.successPayment("O1")).thenReturn(receipt("PO1", 10000));
        when(settlements.recordLateOnline("O1", "PO1", "PAY_GROUP", 10000, "TWD", "NEWEBPAY_CARD_ONETIME"))
                .thenReturn(true);

        assertThat(routed.receive(raw).status()).isEqualTo("APPLIED");
        verify(settlements).recordLateOnline("O1", "PO1", "PAY_GROUP", 10000, "TWD", "NEWEBPAY_CARD_ONETIME");

        assertThat(routed.receive(raw).status()).isEqualTo("APPLIED");
        verify(settlements, times(1)).recordLateOnline(any(), any(), any(), anyLong(), any(), any());
    }

    /** 订单改造 C7 / G4：线上单关了以后才付成功，回查确认后记晚到（自动退回），不转订单状态；回查不符让 near-pay 再推 */
    @Test
    void paymentAfterTheOrderClosedIsRecordedAsLate() {
        var settlements = mock(ai.neargo.shop.trade.service.StoreOrderSettlementService.class);
        var routed = new OrderPaymentResultServiceImpl(orders, settle, repair);
        routed.useStoreOrderCollections(null, settlements);
        String raw = RAW.replace("\"bizType\":\"MALL_ORDER\"", "\"bizType\":\"PAY_GROUP\"");
        when(orders.selectOne(any())).thenReturn(order(OrdOrder.CANCELLED), order(OrdOrder.CLOSED));
        when(settle.successPayment("O1")).thenReturn(receipt("PO1", 10000), receipt("PO1", 10000), receipt("PO9", 10000));
        when(settlements.recordLateOnline("O1", "PO1", "PAY_GROUP", 10000, "TWD", "NEWEBPAY_CARD_ONETIME"))
                .thenReturn(true, false);

        assertThat(routed.receive(raw).status()).isEqualTo("APPLIED");
        assertThat(routed.receive(raw).status()).isEqualTo("IGNORED");
        assertThatThrownBy(() -> routed.receive(raw)).isInstanceOf(ResponseStatusException.class)
                .extracting(e -> ((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        verify(repair, never()).markPaid(any(), any(), any());
    }

    @Test
    void terminalAttemptIsRoutedBeforeTheOrderLookup() {
        var terminal = mock(StoreTerminalPaymentResultPort.class);
        var routed = new OrderPaymentResultServiceImpl(orders, settle, repair,
                new StaticListableBeanFactory(Map.of("t", terminal)).getBeanProvider(StoreTerminalPaymentResultPort.class));
        String raw = RAW.replace("\"outOrderNo\":\"O1\"", "\"outOrderNo\":\"TPA2612100000000001\"").replace("MALL_ORDER", "STORE_ORDER");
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
        String raw = RAW.replace("\"outOrderNo\":\"O1\"", "\"outOrderNo\":\"TPA2612100000000001\"").replace("MALL_ORDER", "STORE_ORDER")
                .replace("\"platformProduct\"", "\"terminalNo\":\"P3-01\",\"authCode\":\"930412\","
                        + "\"card\":{\"brand\":\"VISA\",\"last4\":\"3294\",\"entryMode\":\"CONTACTLESS\"},"
                        + "\"paymentMethod\":\"CARD\",\"platformProduct\"");
        when(terminal.apply(any(), any(), any())).thenReturn(Outcome.APPLIED);

        assertThat(routed.receive(raw).status()).isEqualTo("APPLIED");

        verify(terminal).apply("TPA2612100000000001", "PAYMENT_SUCCEEDED|PO1|2",
                new StoreTerminalPaymentResultPort.PaidFacts("P3-01", "930412", "VISA", "3294", "CONTACTLESS", "T1", 1000L,
                        "CARD"));
        // 旧载荷（没有 P3 字段）也照收，字段为空
        routed.receive(RAW.replace("\"outOrderNo\":\"O1\"", "\"outOrderNo\":\"TPA2612100000000002\"").replace("MALL_ORDER", "STORE_ORDER"));
        verify(terminal).apply("TPA2612100000000002", "PAYMENT_SUCCEEDED|PO1|2",
                new StoreTerminalPaymentResultPort.PaidFacts(null, null, null, null, null, "T1", 1000L));
    }

    /** 三端契约 §3.2 的关单事件载荷 */
    private static final String CLOSED = """
            {"schemaVersion":1,"eventId":"PAYMENT_CLOSED|PO1|1","eventType":"PAYMENT_CLOSED","bizType":"STORE_ORDER",\
            "bizNo":"SO1","outOrderNo":"TPA2612100000000001","payOrderNo":"PO1","amountMinor":10000,"currency":"TWD",\
            "closedAt":1765400000000,"reason":"CANCELLED"}""";
    /** 三端契约 §3.2 的退款事件载荷 */
    /** 退款推送里的到账时刻，记进流水存 UTC */
    private static final java.time.LocalDateTime REFUNDED_AT_UTC =
            java.time.LocalDateTime.ofEpochSecond(1765400000L, 0, java.time.ZoneOffset.UTC);
    private static final String REFUND = """
            {"schemaVersion":1,"eventId":"REFUND_SUCCEEDED|RF1|1","eventType":"REFUND_SUCCEEDED","bizType":"STORE_ORDER",\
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

    /** 28 号 AS2：终端结果只认 STORE_ORDER；带尝试号的 MALL_ORDER 三种事件都不入账，也不碰订单 */
    @Test
    void terminalResultsWithMallOrderAreNotBooked() {
        var terminal = mock(StoreTerminalPaymentResultPort.class);
        var routed = new OrderPaymentResultServiceImpl(orders, settle, repair,
                new StaticListableBeanFactory(Map.of("t", terminal)).getBeanProvider(StoreTerminalPaymentResultPort.class));
        for (String raw : List.of(RAW.replace("\"outOrderNo\":\"O1\"", "\"outOrderNo\":\"TPA2612100000000001\""),
                CLOSED.replace("STORE_ORDER", "MALL_ORDER"), REFUND.replace("STORE_ORDER", "MALL_ORDER"))) {
            assertThat(routed.receive(raw).status()).as(raw).isEqualTo("IGNORED");
        }
        verifyNoInteractions(terminal, settle, repair);
    }

    @Test
    void closedAndRefundEventsForMallOrdersAreDeliveredOnlyAndMalformedOnesRejected() {
        var terminal = mock(StoreTerminalPaymentResultPort.class);
        var routed = new OrderPaymentResultServiceImpl(orders, settle, repair,
                new StaticListableBeanFactory(Map.of("t", terminal)).getBeanProvider(StoreTerminalPaymentResultPort.class));
        // 商城单：送达即可
        assertThat(routed.receive(CLOSED.replace("STORE_ORDER", "MALL_ORDER").replace("TPA2612100000000001", "O1")).status()).isEqualTo("IGNORED");
        assertThat(routed.receive(REFUND.replace("STORE_ORDER", "MALL_ORDER").replace("TPA2612100000000001", "O1")).status()).isEqualTo("IGNORED");
        // eventId 与单号对不上、金额不对、累计小于本笔：400
        for (String bad : List.of(CLOSED.replace("PAYMENT_CLOSED|PO1|1", "PAYMENT_CLOSED|PO2|1"),
                REFUND.replace("REFUND_SUCCEEDED|RF1|1", "REFUND_SUCCEEDED|RF2|1"),
                REFUND.replace("\"refundMinor\":3000", "\"refundMinor\":0"),
                REFUND.replace("\"refundedMinorTotal\":3000", "\"refundedMinorTotal\":2000"),
                REFUND.replace("STORE_ORDER", "TOPUP"))) {
            assertThatThrownBy(() -> routed.receive(bad)).as(bad).isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("400");
        }
        verifyNoInteractions(terminal, orders, settle, repair);
    }

    /** 线上付款的退款成功也落到门店订单（含先判失败、后来才成功的）；对不上的仍是送达即可 */
    @Test
    void refundEventsOfOnlinePaymentsAreHandedToTheOrder() {
        for (String type : List.of("PAY_GROUP", "MALL_ORDER", "FOOD_CHECK")) {
            var settlements = mock(ai.neargo.shop.trade.service.StoreOrderSettlementService.class);
            var service = new OrderPaymentResultServiceImpl(orders, settle, repair);
            service.useStoreOrderCollections(null, settlements);
            when(settlements.recordOnlineRefund(any(), any(), org.mockito.ArgumentMatchers.anyLong(), any(), any()))
                    .thenReturn(true, false);
            String raw = REFUND.replace("STORE_ORDER", type).replace("TPA2612100000000001", "O1");
            assertThat(service.receive(raw).status()).as(type).isEqualTo("APPLIED");
            assertThat(service.receive(raw).status()).as(type).isEqualTo("IGNORED");
            verify(settlements, times(2)).recordOnlineRefund(org.mockito.ArgumentMatchers.eq("PO1"),
                    org.mockito.ArgumentMatchers.eq("RF1"), org.mockito.ArgumentMatchers.eq(3000L), eq(REFUNDED_AT_UTC),
                    org.mockito.ArgumentMatchers.eq("U9"));
            org.mockito.Mockito.verifyNoMoreInteractions(settlements);
        }
    }

    // ------------------------------------------------------------ 订单改造 C2：STORE_ORDER 目的地

    private static final String STORE_COLLECTION = RAW.replace("\"outOrderNo\":\"O1\"", "\"outOrderNo\":\"PYX1\"")
            .replace("\"bizType\":\"MALL_ORDER\"", "\"bizType\":\"STORE_ORDER\"")
            .replace("\"bizNo\":\"O1\"", "\"bizNo\":\"OS261215000001\"");

    private final StoreOrderCollectionLookup lookup = mock(StoreOrderCollectionLookup.class);
    private final ai.neargo.shop.trade.service.StoreOrderSettlementService settlements =
            mock(ai.neargo.shop.trade.service.StoreOrderSettlementService.class);

    private OrderPaymentResultServiceImpl storeOrderRouted(StoreTerminalPaymentResultPort terminal) {
        var routed = new OrderPaymentResultServiceImpl(orders, settle, repair,
                new StaticListableBeanFactory(terminal == null ? Map.of() : Map.of("t", terminal))
                        .getBeanProvider(StoreTerminalPaymentResultPort.class));
        routed.useStoreOrderCollections(lookup, settlements);
        return routed;
    }

    private static ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection paid(String bizNo, long minor) {
        return new ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection("PO1", "ST1", bizNo, "TWD", minor, "TWQR");
    }

    /** 出码 / 付款链接收的门店订单款：按支付单号回查，一致才交落帐挂单；挂不上或已挂过回 IGNORED */
    @Test
    void storeOrderCollectionIsConfirmedByQueryThenAttached() {
        var routed = storeOrderRouted(null);
        when(lookup.paid("ST1", "PO1", "STORE_ORDER")).thenReturn(java.util.Optional.of(paid("OS261215000001", 10000)));
        when(settlements.attachCollection(any())).thenReturn(true, false);

        assertThat(routed.receive(STORE_COLLECTION).status()).isEqualTo("APPLIED");
        assertThat(routed.receive(STORE_COLLECTION).status()).isEqualTo("IGNORED");
        verify(settlements, times(2)).attachCollection(paid("OS261215000001", 10000));
        verifyNoInteractions(orders, settle, repair);
    }

    /** 回查没有、金额或业务单号不符：409 等回查追上；near-pay 不可达：503 */
    @Test
    void storeOrderCollectionNotConfirmedIsRetried() {
        var routed = storeOrderRouted(null);
        when(lookup.paid("ST1", "PO1", "STORE_ORDER")).thenReturn(java.util.Optional.empty(),
                java.util.Optional.of(paid("OS261215000001", 9900)), java.util.Optional.of(paid("OS-OTHER", 10000)));
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> routed.receive(STORE_COLLECTION)).isInstanceOf(ResponseStatusException.class)
                    .extracting(e -> ((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        }
        when(lookup.paid(any(), any(), any())).thenThrow(new IllegalStateException("pay down"));
        assertThatThrownBy(() -> routed.receive(STORE_COLLECTION)).isInstanceOf(ResponseStatusException.class)
                .extracting(e -> ((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        verify(settlements, never()).attachCollection(any());
    }

    /** C3 起终端收款用 bizType=STORE_ORDER：同样按尝试号交交易域，关单、退款也一样 */
    @Test
    void storeOrderTerminalAttemptsAreRoutedLikeMallOnes() {
        var terminal = mock(StoreTerminalPaymentResultPort.class);
        var routed = storeOrderRouted(terminal);
        when(terminal.apply(any(), any(), any())).thenReturn(Outcome.APPLIED);
        when(terminal.closed(any(), any())).thenReturn(Outcome.APPLIED);
        when(terminal.refunded(any(), any(), any())).thenReturn(Outcome.APPLIED);

        assertThat(routed.receive(STORE_COLLECTION.replace("PYX1", "TPA2612150000001")).status()).isEqualTo("APPLIED");
        assertThat(routed.receive(CLOSED).status()).isEqualTo("APPLIED");
        assertThat(routed.receive(REFUND).status()).isEqualTo("APPLIED");
        verify(terminal).apply(eq("TPA2612150000001"), eq("PAYMENT_SUCCEEDED|PO1|2"), any());
        verifyNoInteractions(lookup, settlements, orders);
    }

    /** 订单领域 C5、F5：是不是终端收款看收款尝试行的入口，不看单号前缀；订单收款到账写回执（播报），没挂上的也写 */
    @Test
    void routesByTheEntryOfTheAttemptAndWritesAReceipt() {
        var terminal = mock(StoreTerminalPaymentResultPort.class);
        var routed = storeOrderRouted(terminal);
        var attempts = mock(ai.neargo.shop.trade.service.CollectionAttempts.class);
        var receipts = mock(ai.neargo.shop.trade.service.StoreCollectionReceipts.class);
        var beans = new StaticListableBeanFactory(Map.of("a", attempts, "r", receipts));
        routed.setCollectionAttempts(beans.getBeanProvider(ai.neargo.shop.trade.service.CollectionAttempts.class),
                beans.getBeanProvider(ai.neargo.shop.trade.service.StoreCollectionReceipts.class));
        when(terminal.apply(any(), any(), any())).thenReturn(Outcome.APPLIED);
        when(attempts.entryOf("PYX1")).thenReturn(java.util.Optional.of("TERMINAL_READER"), java.util.Optional.of("COLLECT_LINK"));
        when(lookup.paid("ST1", "PO1", "STORE_ORDER")).thenReturn(java.util.Optional.of(paid("OS261215000001", 10000)));

        routed.receive(STORE_COLLECTION);
        verify(terminal).apply(eq("PYX1"), any(), any());
        verifyNoInteractions(settlements, receipts);
        routed.receive(STORE_COLLECTION);
        verify(settlements).attachCollection(any());
        verify(receipts).record(paid("OS261215000001", 10000));
    }

    /** 「＋收款」的关单：送达即可，不碰订单（合并支付单 C7 起与商城单同一条路，见 payGroupResultTakesTheMallPath） */
    @Test
    void bizCollectCloseIsDeliveredOnly() {
        var routed = storeOrderRouted(mock(StoreTerminalPaymentResultPort.class));
        assertThat(routed.receive(CLOSED.replace("STORE_ORDER", "BIZ_COLLECT").replace("TPA2612100000000001", "PYX1"))
                .status()).isEqualTo("IGNORED");
        verifyNoInteractions(lookup, settlements, orders, settle, repair);
    }

    /**
     * TDD-扫码付款与退款统一 AS-2 / AC6：「＋收款」带了订单号、付款后挂进了门店订单的，原路退款成功要记进子单的账；
     * 没挂单的（纯收款）交落帐找不到收款行，送达即可。
     */
    @Test
    void bizCollectRefundIsBookedWhenTheCollectionWasAttachedToAnOrder() {
        var routed = storeOrderRouted(mock(StoreTerminalPaymentResultPort.class));
        String refund = REFUND.replace("STORE_ORDER", "BIZ_COLLECT").replace("TPA2612100000000001", "BZK1");
        when(settlements.recordCollectionRefund(eq("PO1"), eq("RF1"), eq(3000L), any(), eq("U9"))).thenReturn(true, false);

        assertThat(routed.receive(refund).status()).isEqualTo("APPLIED");
        assertThat(routed.receive(refund).status()).as("没挂单").isEqualTo("IGNORED");
        verify(settlements, times(2)).recordCollectionRefund(eq("PO1"), eq("RF1"), eq(3000L), eq(REFUNDED_AT_UTC),
                eq("U9"));
        verifyNoInteractions(lookup, orders, settle, repair);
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
        assertThatThrownBy(() -> service.receive(RAW.replace("\"MALL_ORDER\"", "\"BEAUTY_VISIT\"")))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(e -> ((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThatThrownBy(() -> service.receive(RAW.replace("PAYMENT_SUCCEEDED|PO1|2", "PAYMENT_SUCCEEDED|PO9|2")))
                .isInstanceOf(ResponseStatusException.class);
    }

    // ------------------------------------------------------------ 多收的付款（TDD-多收付款通知接收）

    private static final String EXCEPTION = """
            {"eventId":"PAYMENT_EXCEPTION|EX1|1","eventType":"PAYMENT_EXCEPTION","sourceType":"INTERNAL","tenantNo":"T1",\
            "storeNo":"ST1","merchantNo":"PM1","terminalNo":null,"payEntry":null,"bizType":"PAY_GROUP","bizNo":"O1",\
            "outOrderNo":"O1","payOrderNo":"PO1","exceptionNo":"EX1","kind":"LATE","paymentNo":"PAY2",\
            "amountMinor":10000,"currency":"TWD","detectedAt":1000}""";
    private static final String EXCEPTION_RETURNED = EXCEPTION.replace("PAYMENT_EXCEPTION", "PAYMENT_EXCEPTION_CLOSED")
            .replace("\"detectedAt\":1000", "\"detectedAt\":1000,\"result\":\"RETURNED\",\"refundNo\":\"RF1\",\"closedAt\":2000");
    private static final String EXCEPTION_IGNORED = EXCEPTION_RETURNED.replace("RETURNED", "IGNORED").replace("\"RF1\"", "null");

    private void rejected(String raw, HttpStatus status) {
        assertThatThrownBy(() -> storeOrderRouted(null).receive(raw)).as(raw).isInstanceOf(ResponseStatusException.class)
                .extracting(e -> ((ResponseStatusException) e).getStatusCode()).isEqualTo(status);
    }

    /** 登记成了 APPLIED、已经记过 DUPLICATE；字段逐个交给登记；订单、收款、退款一概不碰 */
    @Test
    void paymentExceptionNoticesAreRecordedAndAcknowledged() throws Exception {
        var notices = mock(PaymentExceptionNotices.class);
        var service = storeOrderRouted(null);
        service.setPaymentExceptions(notices);
        when(notices.record(any())).thenReturn(true, false, true, true);

        var ack = service.receive(EXCEPTION);
        assertThat(ack.status()).isEqualTo("APPLIED");
        assertThat(ack.eventId()).isEqualTo("PAYMENT_EXCEPTION|EX1|1");
        assertThat(ack.payloadSha256()).isEqualTo(sha(EXCEPTION));
        assertThat(service.receive(EXCEPTION).status()).isEqualTo("DUPLICATE");
        assertThat(service.receive(EXCEPTION_RETURNED).status()).isEqualTo("APPLIED");
        assertThat(service.receive(EXCEPTION_IGNORED).status()).isEqualTo("APPLIED");

        verify(notices, times(2)).record(notice(null, null, null));
        verify(notices).record(notice("RETURNED", "RF1", 2000L));
        verify(notices).record(notice("IGNORED", null, 2000L));
        verifyNoInteractions(orders, settle, repair, lookup, settlements);
    }

    private static PaymentExceptionNotices.Notice notice(String result, String refundNo, Long closedAt) {
        return new PaymentExceptionNotices.Notice("EX1", "LATE", "ST1", "PAY_GROUP", "O1", "PO1", "PAY2", 10000, "TWD",
                1000, result, refundNo, closedAt);
    }

    /** 没登记成就不回执，对方保留重发：登记服务没装是 503，写库失败照抛 */
    @Test
    void paymentExceptionNoticesAreNotAcknowledgedWhenNotStored() {
        rejected(EXCEPTION, HttpStatus.SERVICE_UNAVAILABLE);
        rejected(EXCEPTION_RETURNED, HttpStatus.SERVICE_UNAVAILABLE);

        var notices = mock(PaymentExceptionNotices.class);
        var down = new org.springframework.dao.DataAccessResourceFailureException("db down");
        when(notices.record(any())).thenThrow(down);
        var service = storeOrderRouted(null);
        service.setPaymentExceptions(notices);
        assertThatThrownBy(() -> service.receive(EXCEPTION)).isSameAs(down);
    }

    @Test
    void malformedPaymentExceptionNoticesAreBadRequests() {
        for (String raw : List.of(EXCEPTION.replace("PAYMENT_EXCEPTION|EX1|1", "PAYMENT_EXCEPTION|EX2|1"),
                EXCEPTION.replace("LATE", "AMOUNT_MISMATCH"), EXCEPTION.replace("PAY_GROUP", "TOPUP"),
                EXCEPTION.replace("\"amountMinor\":10000", "\"amountMinor\":0"), EXCEPTION.replace("\"PAY2\"", "null"),
                EXCEPTION_RETURNED.replace("\"RF1\"", "null"), EXCEPTION_RETURNED.replace("RETURNED", "FAILED"),
                EXCEPTION_RETURNED.replace("\"closedAt\":2000", "\"closedAt\":null"))) {
            rejected(raw, HttpStatus.BAD_REQUEST);
        }
        verifyNoInteractions(orders, settle, repair, lookup, settlements);
    }

    /** 只有付款成功才走入账；不认识的类型、不带类型的一律拒绝 */
    @Test
    void unknownOrMissingEventTypeIsRejected() {
        for (String raw : List.of(RAW.replace("\"eventType\":\"PAYMENT_SUCCEEDED\"", "\"eventType\":\"PAYMENT_REVIEWED\""),
                RAW.replace("\"eventType\":\"PAYMENT_SUCCEEDED\",", ""))) {
            rejected(raw, HttpStatus.BAD_REQUEST);
        }
        verifyNoInteractions(orders, settle, repair, lookup, settlements);
    }
}

package ai.neargo.shop.paybridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ai.neargo.shop.event.broker.BrokerDeadLetterException;
import ai.neargo.shop.event.broker.InboundBinding;
import ai.neargo.shop.event.broker.InboundMessage;

import jakarta.validation.ConstraintViolationException;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/** TDD-沙箱收款消息与SSE 2026-12-04 增量 D3/D4：MQ 入口验签不看时效、按路由键分流，永久错误进死信、暂时错误重投。 */
class PaymentResultMqConsumerTest {
    private static final String RAW = "{\"eventId\":\"PAYMENT_SUCCEEDED|PO1|2\"}";

    private final PaymentCollectionProperties properties = properties();
    private final PaymentCollectionSecurity security = new PaymentCollectionSecurity(properties, Clock.systemUTC());
    private final PaymentResultIntake intake = mock(PaymentResultIntake.class);
    private final OrderPaymentResultService orders = mock(OrderPaymentResultService.class);
    private InboundBinding binding;
    private Consumer<InboundMessage> handler;
    private final PaymentResultMqConsumer consumer = new PaymentResultMqConsumer((b, h) -> {
        binding = b;
        handler = h;
    }, properties.getMq(), security, intake, orders);

    private static PaymentCollectionProperties properties() {
        var p = new PaymentCollectionProperties();
        p.setEnabled(true);
        p.setEnvironments(Set.of("SANDBOX"));
        p.setSecrets(Map.of("SANDBOX", "sandbox-only-test-secret-32-characters"));
        p.setCursorSecret("cursor-only-test-secret-32-characters!!");
        return p;
    }

    private static final String COLLECTION = "MERCHANT_COLLECTION.PAYMENT_SUCCEEDED";

    private InboundMessage signed(String raw, long epochSecond) {
        return signed(COLLECTION, raw, epochSecond);
    }

    private InboundMessage signed(String routingKey, String raw, long epochSecond) {
        String at = Long.toString(epochSecond), nonce = UUID.randomUUID().toString();
        return new InboundMessage("EV1", routingKey, Map.of(
                "X-Payment-Environment", "SANDBOX", "X-Payment-Timestamp", at, "X-Payment-Nonce", nonce,
                "X-Payment-Signature", security.signature(at, nonce, "SANDBOX", raw), "X-Event-Type", "PAYMENT_SUCCEEDED"),
                raw);
    }

    @Test
    void subscribesTheConfiguredQueueToNearPayResults() {
        assertEquals(new InboundBinding("nearpay.results", "shop.payment-results", List.of("MALL.PAYMENT_SUCCEEDED",
                "MALL.PAYMENT_CLOSED", "MALL.REFUND_SUCCEEDED", "MALL.PAYMENT_EXCEPTION", "MALL.PAYMENT_EXCEPTION_CLOSED",
                "STORE_ORDER.PAYMENT_SUCCEEDED", "STORE_ORDER.PAYMENT_CLOSED", "STORE_ORDER.REFUND_SUCCEEDED",
                "STORE_ORDER.PAYMENT_EXCEPTION", "STORE_ORDER.PAYMENT_EXCEPTION_CLOSED",
                "MERCHANT_COLLECTION.PAYMENT_SUCCEEDED"), 5),
                binding);
    }

    /** 26 号文档 §7 第 3 项：收单 v2 下部署只写了部分 MALL.* 也补齐关单 / 退款两个键；与 .81 现配置一致时绑定不变 */
    @Test
    void acquiringV2AlwaysBindsTheClosedAndRefundKeys() {
        var mq = properties().getMq();
        mq.setRoutingKeys(List.of("MALL.PAYMENT_SUCCEEDED", "MERCHANT_COLLECTION.PAYMENT_SUCCEEDED"));
        var bound = new InboundBinding[1];
        new PaymentResultMqConsumer((b, h) -> bound[0] = b, mq, security, intake, orders);
        assertEquals(List.of("MALL.PAYMENT_SUCCEEDED", "MERCHANT_COLLECTION.PAYMENT_SUCCEEDED",
                "MALL.PAYMENT_CLOSED", "MALL.REFUND_SUCCEEDED", "MALL.PAYMENT_EXCEPTION", "MALL.PAYMENT_EXCEPTION_CLOSED",
                "STORE_ORDER.PAYMENT_SUCCEEDED", "STORE_ORDER.PAYMENT_CLOSED", "STORE_ORDER.REFUND_SUCCEEDED",
                "STORE_ORDER.PAYMENT_EXCEPTION", "STORE_ORDER.PAYMENT_EXCEPTION_CLOSED"), bound[0].routingKeys());

        // 订单改造 C2：.81 现配置（只有 MALL.* 与 MERCHANT_COLLECTION）再补上 STORE_ORDER.* 三个键，其余不变
        var at81 = List.of("MALL.PAYMENT_SUCCEEDED", "MALL.PAYMENT_CLOSED", "MALL.REFUND_SUCCEEDED",
                "MERCHANT_COLLECTION.PAYMENT_SUCCEEDED");
        mq.setRoutingKeys(at81);
        new PaymentResultMqConsumer((b, h) -> bound[0] = b, mq, security, intake, orders);
        assertEquals(List.of("MALL.PAYMENT_SUCCEEDED", "MALL.PAYMENT_CLOSED", "MALL.REFUND_SUCCEEDED",
                "MERCHANT_COLLECTION.PAYMENT_SUCCEEDED", "MALL.PAYMENT_EXCEPTION", "MALL.PAYMENT_EXCEPTION_CLOSED",
                "STORE_ORDER.PAYMENT_SUCCEEDED", "STORE_ORDER.PAYMENT_CLOSED", "STORE_ORDER.REFUND_SUCCEEDED",
                "STORE_ORDER.PAYMENT_EXCEPTION", "STORE_ORDER.PAYMENT_EXCEPTION_CLOSED"), bound[0].routingKeys());
    }

    /** 没开收单 v2：只订 MERCHANT_COLLECTION.*，照常启动、不补 MALL.* */
    @Test
    void withoutAcquiringV2TheCollectionOnlyBindingIsUntouched() {
        var mq = properties().getMq();
        mq.setRoutingKeys(List.of("MERCHANT_COLLECTION.PAYMENT_SUCCEEDED"));
        var bound = new InboundBinding[1];
        new PaymentResultMqConsumer((b, h) -> bound[0] = b, mq, security, intake, null);
        assertEquals(List.of("MERCHANT_COLLECTION.PAYMENT_SUCCEEDED"), bound[0].routingKeys());
    }

    /** 订单改造 C2：near-pay 的 STORE_ORDER 目的地（C1）与 MALL 同一份载荷，交同一个接收口 */
    @Test
    void storeOrderResultsGoToTheOrderReceiver() {
        for (String key : List.of("STORE_ORDER.PAYMENT_SUCCEEDED", "STORE_ORDER.PAYMENT_CLOSED",
                "STORE_ORDER.REFUND_SUCCEEDED")) {
            handler.accept(signed(key, RAW, Instant.now().getEpochSecond()));
        }
        verify(orders, org.mockito.Mockito.times(3)).receive(RAW);
        verifyNoInteractions(intake);
    }

    /** 只订了 STORE_ORDER.* 而没开收单 v2：启动即失败，不会默默丢消息 */
    @Test
    void storeOrderKeysWithoutAcquiringV2FailAtStartup() {
        var mq = properties().getMq();
        mq.setRoutingKeys(List.of("STORE_ORDER.PAYMENT_SUCCEEDED", "MERCHANT_COLLECTION.PAYMENT_SUCCEEDED"));
        assertThrows(IllegalStateException.class,
                () -> new PaymentResultMqConsumer((b, h) -> {}, mq, security, intake, null));
    }

    @Test
    void closedAndRefundEventsGoToTheOrderReceiver() {
        for (String key : List.of("MALL.PAYMENT_CLOSED", "MALL.REFUND_SUCCEEDED")) {
            handler.accept(signed(key, RAW, Instant.now().getEpochSecond()));
        }
        verify(orders, org.mockito.Mockito.times(2)).receive(RAW);
        verifyNoInteractions(intake);
    }

    /** 多收的付款：两种通知都交订单接收口；还不能登记（503）时退回重投，不当成已处理 */
    @Test
    void paymentExceptionNoticesGoToTheOrderReceiverAndAreRequeuedWhenNotStored() {
        var notStored = new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        doThrow(notStored).when(orders).receive(any());
        for (String key : List.of("MALL.PAYMENT_EXCEPTION", "MALL.PAYMENT_EXCEPTION_CLOSED",
                "STORE_ORDER.PAYMENT_EXCEPTION", "STORE_ORDER.PAYMENT_EXCEPTION_CLOSED")) {
            assertSame(notStored, assertThrows(ResponseStatusException.class,
                    () -> handler.accept(signed(key, RAW, Instant.now().getEpochSecond()))));
        }
        verifyNoInteractions(intake);
    }

    @Test
    void signedMessageReachesTheSharedIntakeEvenWhenOld() {
        handler.accept(signed(RAW, Instant.now().minusSeconds(86_400).getEpochSecond()));
        verify(intake).accept("SANDBOX", RAW);
        verifyNoInteractions(orders);
    }

    @Test
    void mallResultsGoToTheOrderReceiverAndUnknownKeysAreDeadLettered() {
        handler.accept(signed("MALL.PAYMENT_SUCCEEDED", RAW, Instant.now().minusSeconds(86_400).getEpochSecond()));
        verify(orders).receive(RAW);
        verifyNoInteractions(intake);
        assertThrows(BrokerDeadLetterException.class,
                () -> handler.accept(signed("FOOD.PAYMENT_SUCCEEDED", RAW, Instant.now().getEpochSecond())));
        // 推送与回查不符（409）、回查不可用（503）都等回查追上：重投
        for (var status : List.of(HttpStatus.CONFLICT, HttpStatus.SERVICE_UNAVAILABLE)) {
            doThrow(new ResponseStatusException(status)).when(orders).receive(any());
            assertThrows(ResponseStatusException.class,
                    () -> handler.accept(signed("MALL.PAYMENT_SUCCEEDED", RAW, Instant.now().getEpochSecond())));
        }
    }

    @Test
    void mallKeysWithoutAcquiringV2FailAtStartup() {
        assertThrows(IllegalStateException.class,
                () -> new PaymentResultMqConsumer((b, h) -> {}, properties.getMq(), security, intake, null));
    }

    @Test
    void missingHeadersAndBadSignaturesAreDeadLettered() {
        assertThrows(BrokerDeadLetterException.class,
                () -> handler.accept(new InboundMessage("EV1", COLLECTION, Map.of("X-Payment-Environment", "SANDBOX"), RAW)));
        var tampered = signed(RAW, Instant.now().getEpochSecond());
        assertThrows(BrokerDeadLetterException.class,
                () -> handler.accept(new InboundMessage("EV1", COLLECTION, tampered.headers(), RAW.replace("PO1", "PO2"))));
        var production = signed(RAW, Instant.now().getEpochSecond());
        var headers = new java.util.HashMap<>(production.headers());
        headers.put("X-Payment-Environment", "PRODUCTION");
        assertThrows(BrokerDeadLetterException.class, () -> handler.accept(new InboundMessage("EV1", COLLECTION, headers, RAW)));
        verifyNoInteractions(intake);
    }

    @Test
    void permanentRejectionsAreDeadLetteredAndTransientFailuresRequeue() {
        var message = signed(RAW, Instant.now().getEpochSecond());
        for (var status : List.of(HttpStatus.BAD_REQUEST, HttpStatus.FORBIDDEN, HttpStatus.UNPROCESSABLE_ENTITY)) {
            doThrow(new ResponseStatusException(status)).when(intake).accept(any(), any());
            assertThrows(BrokerDeadLetterException.class, () -> handler.accept(message));
        }
        doThrow(new ConstraintViolationException(Set.of())).when(intake).accept(any(), any());
        assertThrows(BrokerDeadLetterException.class, () -> handler.accept(message));

        var conflict = new ResponseStatusException(HttpStatus.CONFLICT);
        doThrow(conflict).when(intake).accept(any(), any());
        assertSame(conflict, assertThrows(ResponseStatusException.class, () -> handler.accept(message)));
        var database = new IllegalStateException("database unavailable");
        doThrow(database).when(intake).accept(any(), any());
        assertSame(database, assertThrows(IllegalStateException.class, () -> handler.accept(message)));
    }
}

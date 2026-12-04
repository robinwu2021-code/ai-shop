package ai.neargo.shop.paybridge;

import ai.neargo.shop.event.broker.BrokerDeadLetterException;
import ai.neargo.shop.event.broker.InboundBinding;
import ai.neargo.shop.event.broker.InboundMessage;
import ai.neargo.shop.event.broker.InboundQueues;

import jakarta.validation.ValidationException;

import org.springframework.web.server.ResponseStatusException;

import tools.jackson.core.JacksonException;

/**
 * near-pay 支付成功结果的 MQ 入口：消息正文与 HTTP 逐字节相同，签名头相同；验签（不看时效）后按路由键分流，
 * 与对应 HTTP 端点走同一处理（TDD-沙箱收款消息与SSE 2026-12-04 增量 D3/D4）：
 * {@code MERCHANT_COLLECTION.*} 交 {@link PaymentResultIntake}（回执去重），{@code MALL.*} 交
 * {@link OrderPaymentResultService}（回查后入账，幂等）。
 *
 * <p>验签失败、格式不符、门店不可信这类永久错误直接转死信；数据库等暂时错误退回重投，超上限进死信。
 */
public class PaymentResultMqConsumer {
    static final String ENVIRONMENT = "X-Payment-Environment";
    static final String TIMESTAMP = "X-Payment-Timestamp";
    static final String NONCE = "X-Payment-Nonce";
    static final String SIGNATURE = "X-Payment-Signature";

    static final String MERCHANT_COLLECTION = "MERCHANT_COLLECTION.";
    static final String MALL = "MALL.";

    private final PaymentCollectionSecurity security;
    private final PaymentResultIntake intake;
    private final OrderPaymentResultService orders;

    /** @param orders 商城单结果处理；未启用收单 v2 时为 null，此时不得订阅 {@code MALL.*} */
    public PaymentResultMqConsumer(
            InboundQueues queues, PaymentCollectionProperties.Mq mq,
            PaymentCollectionSecurity security, PaymentResultIntake intake, OrderPaymentResultService orders) {
        if (orders == null && mq.getRoutingKeys().stream().anyMatch(k -> k.startsWith(MALL))) {
            throw new IllegalStateException("MALL.* routing keys require shop.pay.acquiring.mode=v2");
        }
        this.security = security;
        this.intake = intake;
        this.orders = orders;
        queues.consume(new InboundBinding(mq.getExchange(), mq.getQueue(), mq.getRoutingKeys(), mq.getDeliveryLimit()),
                this::handle);
    }

    void handle(InboundMessage message) {
        String environment = message.header(ENVIRONMENT);
        try {
            if (environment == null || message.header(TIMESTAMP) == null || message.header(NONCE) == null
                    || message.header(SIGNATURE) == null || message.body() == null) {
                throw new BrokerDeadLetterException("支付结果消息缺签名头：" + message.messageId());
            }
            security.verifySignature(message.header(TIMESTAMP), message.header(NONCE), environment,
                    message.header(SIGNATURE), message.body());
            String key = message.routingKey() == null ? "" : message.routingKey();
            if (key.startsWith(MERCHANT_COLLECTION)) intake.accept(environment, message.body());
            else if (key.startsWith(MALL) && orders != null) orders.receive(message.body());
            else throw new BrokerDeadLetterException("支付结果消息路由键不认识 " + message.messageId() + "：" + key);
        } catch (ResponseStatusException e) {
            if (permanent(e.getStatusCode().value())) {
                throw new BrokerDeadLetterException("支付结果消息拒收 " + message.messageId() + "：" + e.getStatusCode());
            }
            throw e;
        } catch (ValidationException | JacksonException e) {
            throw new BrokerDeadLetterException("支付结果消息格式不符 " + message.messageId() + "：" + e.getMessage());
        }
    }

    /**
     * 401 验签、400 格式、403 门店不可信、422 非正常收款：重投也不会变。409（商城单推送与回查不符，可能回查尚未
     * 追上）、503（回查不可用）等按暂时失败重投，超投递上限进死信。
     */
    private static boolean permanent(int status) {
        return status == 400 || status == 401 || status == 403 || status == 422;
    }
}

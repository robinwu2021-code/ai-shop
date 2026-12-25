package ai.neargo.shop.paybridge;

import ai.neargo.shop.event.broker.BrokerDeadLetterException;
import ai.neargo.shop.event.broker.InboundBinding;
import ai.neargo.shop.event.broker.InboundMessage;
import ai.neargo.shop.event.broker.InboundQueues;

import jakarta.validation.ValidationException;

import lombok.extern.slf4j.Slf4j;

import org.springframework.web.server.ResponseStatusException;

import tools.jackson.core.JacksonException;

/**
 * near-pay 支付成功结果的 MQ 入口：消息正文与 HTTP 逐字节相同，签名头相同；验签（不看时效）后按路由键分流，
 * 与对应 HTTP 端点走同一处理（TDD-沙箱收款消息与SSE 2026-12-04 增量 D3/D4）：
 * {@code MERCHANT_COLLECTION.*} 交 {@link PaymentResultIntake}（回执去重），{@code MALL.*} 交
 * {@link OrderPaymentResultService}（回查后入账，幂等）。
 *
 * <p>验签失败、格式不符、门店不可信这类永久错误直接转死信；数据库等暂时错误隔一段时间重试，超上限进死信。
 */
@Slf4j
public class PaymentResultMqConsumer {
    static final String ENVIRONMENT = "X-Payment-Environment";
    static final String TIMESTAMP = "X-Payment-Timestamp";
    static final String NONCE = "X-Payment-Nonce";
    static final String SIGNATURE = "X-Payment-Signature";

    static final String MERCHANT_COLLECTION = "MERCHANT_COLLECTION.";
    static final String MALL = "MALL.";
    /** 订了 {@code MALL.*} 就必须一起订的键：near-pay mandatory 发送，漏订会被退回并一直重推（26 号文档 §7 第 3 项） */
    static final java.util.List<String> MALL_REQUIRED = java.util.List.of("MALL.PAYMENT_CLOSED", "MALL.REFUND_SUCCEEDED",
            "MALL.PAYMENT_EXCEPTION", "MALL.PAYMENT_EXCEPTION_CLOSED");
    /**
     * 订单改造 C2：near-pay（C1）把门店订单、合并支付单的成功 / 关单 / 退款和「＋收款」的关单 / 退款发到 {@code STORE_ORDER}，
     * 同样 mandatory。收单 v2 下与 {@code MALL.*} 一起补齐；载荷同 MALL，交同一个 {@link OrderPaymentResultService}
     */
    static final String STORE_ORDER = "STORE_ORDER.";
    static final java.util.List<String> STORE_ORDER_REQUIRED = java.util.List.of(
            "STORE_ORDER.PAYMENT_SUCCEEDED", "STORE_ORDER.PAYMENT_CLOSED", "STORE_ORDER.REFUND_SUCCEEDED",
            "STORE_ORDER.PAYMENT_EXCEPTION", "STORE_ORDER.PAYMENT_EXCEPTION_CLOSED");

    private final PaymentCollectionSecurity security;
    private final PaymentResultIntake intake;
    private final OrderPaymentResultService orders;

    /** @param orders 商城单结果处理；未启用收单 v2 时为 null，此时不得订阅 {@code MALL.*} */
    public PaymentResultMqConsumer(
            InboundQueues queues, PaymentCollectionProperties.Mq mq,
            PaymentCollectionSecurity security, PaymentResultIntake intake, OrderPaymentResultService orders) {
        if (orders == null && mq.getRoutingKeys().stream().anyMatch(k -> k.startsWith(MALL) || k.startsWith(STORE_ORDER))) {
            throw new IllegalStateException("MALL.* / STORE_ORDER.* routing keys require shop.pay.acquiring.mode=v2");
        }
        this.security = security;
        this.intake = intake;
        this.orders = orders;
        queues.consume(new InboundBinding(mq.getExchange(), mq.getQueue(), routingKeys(mq.getRoutingKeys()),
                mq.getDeliveryLimit()), this::handle);
    }

    /**
     * 实际绑定的键：配了 {@code MALL.*}（只在收单 v2 下允许）就补齐 {@link #MALL_REQUIRED}，保持原顺序、不重复；
     * 没配 {@code MALL.*}（没开 v2，或有意不收商城单推送）原样不动。
     */
    static java.util.List<String> routingKeys(java.util.List<String> configured) {
        if (configured.stream().noneMatch(k -> k.startsWith(MALL) || k.startsWith(STORE_ORDER))) return configured;
        var keys = new java.util.ArrayList<>(configured);
        var added = java.util.stream.Stream.concat(MALL_REQUIRED.stream(), STORE_ORDER_REQUIRED.stream())
                .filter(k -> !keys.contains(k)).toList();
        if (added.isEmpty()) return configured;
        keys.addAll(added);
        log.info("[inbound] 收单 v2 的 MALL.* / STORE_ORDER.* 订阅补上 {}（near-pay mandatory 发送，漏订会被退回重推）", added);
        return java.util.List.copyOf(keys);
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
            else if ((key.startsWith(MALL) || key.startsWith(STORE_ORDER)) && orders != null) orders.receive(message.body());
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

package ai.neargo.shop.paybridge;

import ai.neargo.shop.event.broker.BrokerDeadLetterException;
import ai.neargo.shop.event.broker.InboundBinding;
import ai.neargo.shop.event.broker.InboundMessage;
import ai.neargo.shop.event.broker.InboundQueues;

import jakarta.validation.ValidationException;

import org.springframework.web.server.ResponseStatusException;

import tools.jackson.core.JacksonException;

/**
 * near-pay 支付成功结果的 MQ 入口：消息正文与 HTTP 逐字节相同，签名头相同；验签（不看时效）后交给
 * {@link PaymentResultIntake}，与 HTTP 共用回执去重（TDD-沙箱收款消息与SSE 2026-12-04 增量 D3/D4）。
 *
 * <p>验签失败、格式不符、门店不可信这类永久错误直接转死信；数据库等暂时错误退回重投，超上限进死信。
 */
public class PaymentResultMqConsumer {
    static final String ENVIRONMENT = "X-Payment-Environment";
    static final String TIMESTAMP = "X-Payment-Timestamp";
    static final String NONCE = "X-Payment-Nonce";
    static final String SIGNATURE = "X-Payment-Signature";

    private final PaymentCollectionSecurity security;
    private final PaymentResultIntake intake;

    public PaymentResultMqConsumer(
            InboundQueues queues, PaymentCollectionProperties.Mq mq,
            PaymentCollectionSecurity security, PaymentResultIntake intake) {
        this.security = security;
        this.intake = intake;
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
            intake.accept(environment, message.body());
        } catch (ResponseStatusException e) {
            if (permanent(e.getStatusCode().value())) {
                throw new BrokerDeadLetterException("支付结果消息拒收 " + message.messageId() + "：" + e.getStatusCode());
            }
            throw e;
        } catch (ValidationException | JacksonException e) {
            throw new BrokerDeadLetterException("支付结果消息格式不符 " + message.messageId() + "：" + e.getMessage());
        }
    }

    /** 401 验签、400 格式、403 门店不可信、422 非正常收款：重投也不会变。409 等按暂时失败重投。 */
    private static boolean permanent(int status) {
        return status == 400 || status == 401 || status == 403 || status == 422;
    }
}

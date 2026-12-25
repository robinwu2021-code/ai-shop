package ai.neargo.shop.event.rabbit;

import ai.neargo.shop.event.broker.BrokerDeadLetterException;
import ai.neargo.shop.event.broker.InboundBinding;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** 外部消息入口（near-pay 支付结果走这里）连真 broker。环境变量与 {@link RabbitMessageBrokerIT} 相同，没配就跳过。 */
@EnabledIfEnvironmentVariable(named = "SHOP_RABBITMQ_IT_HOST", matches = ".+")
@DisplayName("外部消息入口（真 broker）")
class RabbitInboundQueuesIT {
    private static final int DELIVERY_LIMIT = 3;
    private static final String KEY = "MERCHANT_COLLECTION.PAYMENT_SUCCEEDED";

    private final String exchange = "it." + UUID.randomUUID().toString().substring(0, 8);
    private final String queue = exchange + ".payment-results";
    private final CachingConnectionFactory factory = factory();
    private final RabbitInboundQueues inbound = new RabbitInboundQueues(factory);
    private final RabbitTemplate template = new RabbitTemplate(factory);

    private static CachingConnectionFactory factory() {
        var f = new CachingConnectionFactory(System.getenv("SHOP_RABBITMQ_IT_HOST"),
                Integer.parseInt(System.getenv().getOrDefault("SHOP_RABBITMQ_IT_PORT", "5672")));
        f.setVirtualHost(System.getenv().getOrDefault("SHOP_RABBITMQ_IT_VHOST", "/"));
        f.setUsername(System.getenv("SHOP_RABBITMQ_IT_USERNAME"));
        f.setPassword(System.getenv("SHOP_RABBITMQ_IT_PASSWORD"));
        return f;
    }

    @AfterEach
    void cleanUp() {
        inbound.stop();
        var admin = new RabbitAdmin(factory);
        admin.deleteQueue(queue);
        admin.deleteQueue(queue + ".dlq");
        admin.deleteExchange(queue + ".dlx");
        admin.deleteExchange(exchange);
        factory.destroy();
    }

    @Test
    @DisplayName("一直失败的重试到上限后原样进死信；中途恢复的正常处理；永久失败只处理一次就进死信；正常消息照收")
    void failingMessageStopsAtTheDeliveryLimitAndIsKeptInTheDeadLetterQueue() throws Exception {
        Map<String, AtomicInteger> attempts = new ConcurrentHashMap<>();
        Map<String, String> handled = new ConcurrentHashMap<>();
        inbound.consume(new InboundBinding(exchange, queue, List.of(KEY), DELIVERY_LIMIT), m -> {
            int n = attempts.computeIfAbsent(m.messageId(), k -> new AtomicInteger()).incrementAndGet();
            if (m.messageId().equals("BAD")) throw new IllegalStateException("db down");
            if (m.messageId().equals("RECOVERS") && n < 3) throw new IllegalStateException("db down");
            if (m.messageId().equals("PERMANENT")) throw new BrokerDeadLetterException("bad signature");
            handled.put(m.messageId(), m.body());
        });
        inbound.start();
        for (String id : List.of("BAD", "RECOVERS", "PERMANENT", "GOOD")) send(id);

        Map<String, Message> dead = new ConcurrentHashMap<>();
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline && (dead.size() < 2 || handled.size() < 2)) {
            Message m = template.receive(queue + ".dlq", 200);
            if (m != null) dead.put(m.getMessageProperties().getMessageId(), m);
        }

        assertThat(handled).as("正常与中途恢复的消息").containsOnlyKeys("GOOD", "RECOVERS");
        assertThat(attempts.get("BAD").get()).as("首次投递加重试次数").isEqualTo(DELIVERY_LIMIT + 1);
        assertThat(attempts.get("PERMANENT").get()).isEqualTo(1);
        assertThat(dead).as("死信队列").containsOnlyKeys("BAD", "PERMANENT");
        var kept = dead.get("BAD");
        assertThat(new String(kept.getBody(), StandardCharsets.UTF_8)).isEqualTo(body("BAD"));
        assertThat(kept.getMessageProperties().getHeaders()).as("签名头留着，才能重新验签处理")
                .containsEntry("X-Payment-Signature", "sig-BAD");
    }

    private void send(String id) {
        template.send(exchange, KEY, MessageBuilder.withBody(body(id).getBytes(StandardCharsets.UTF_8))
                .setMessageId(id).setHeader("X-Payment-Signature", "sig-" + id).build());
    }

    private static String body(String id) {
        return "{\"paymentNo\":\"" + id + "\",\"subject\":\"收款\"}";
    }
}

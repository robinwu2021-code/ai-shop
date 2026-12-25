package ai.neargo.shop.event.rabbit;

import ai.neargo.shop.event.broker.BrokerDeadLetterException;
import ai.neargo.shop.event.broker.InboundBinding;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** 外部消息入口（near-pay 支付结果走这里）连真 broker。环境变量与 {@link RabbitMessageBrokerIT} 相同，没配就跳过。 */
@EnabledIfEnvironmentVariable(named = "SHOP_RABBITMQ_IT_HOST", matches = ".+")
@DisplayName("外部消息入口（真 broker）")
class RabbitInboundQueuesIT {
    private static final int DELIVERY_LIMIT = 3;
    private static final List<Duration> DELAYS = List.of(Duration.ofMillis(500), Duration.ofMillis(1500));
    private static final String KEY = "MERCHANT_COLLECTION.PAYMENT_SUCCEEDED";

    private final String exchange = "it." + UUID.randomUUID().toString().substring(0, 8);
    private final String queue = exchange + ".payment-results";
    private final CachingConnectionFactory factory = factory();
    private final RabbitInboundQueues inbound = new RabbitInboundQueues(factory, DELAYS);
    private final RabbitTemplate template = new RabbitTemplate(factory);

    private static CachingConnectionFactory factory() {
        var f = new CachingConnectionFactory(System.getenv("SHOP_RABBITMQ_IT_HOST"),
                Integer.parseInt(System.getenv().getOrDefault("SHOP_RABBITMQ_IT_PORT", "5672")));
        f.setVirtualHost(System.getenv().getOrDefault("SHOP_RABBITMQ_IT_VHOST", "/"));
        f.setUsername(System.getenv("SHOP_RABBITMQ_IT_USERNAME"));
        f.setPassword(System.getenv("SHOP_RABBITMQ_IT_PASSWORD"));
        f.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
        f.setPublisherReturns(true);
        return f;
    }

    @AfterEach
    void cleanUp() {
        inbound.stop();
        var admin = new RabbitAdmin(factory);
        admin.deleteQueue(queue);
        admin.deleteQueue(queue + ".dlq");
        DELAYS.forEach(d -> admin.deleteQueue(queue + ".retry." + d.toMillis() + "ms"));
        admin.deleteExchange(queue + ".dlx");
        admin.deleteExchange(exchange);
        factory.destroy();
    }

    @Test
    @DisplayName("一直失败的重试到上限后原样进死信；中途恢复的正常处理；永久失败只处理一次就进死信；正常消息照收")
    void failingMessageStopsAtTheDeliveryLimitAndIsKeptInTheDeadLetterQueue() throws Exception {
        Map<String, AtomicInteger> attempts = new ConcurrentHashMap<>();
        Map<String, String> handled = new ConcurrentHashMap<>();
        Map<String, String> routingKeys = new ConcurrentHashMap<>();
        inbound.consume(new InboundBinding(exchange, queue, List.of(KEY), DELIVERY_LIMIT), m -> {
            int n = attempts.computeIfAbsent(m.messageId(), k -> new AtomicInteger()).incrementAndGet();
            if (m.messageId().equals("BAD")) throw new IllegalStateException("db down");
            if (m.messageId().equals("RECOVERS") && n < 3) throw new IllegalStateException("db down");
            if (m.messageId().equals("PERMANENT")) throw new BrokerDeadLetterException("bad signature");
            handled.put(m.messageId(), m.body());
            routingKeys.put(m.messageId(), m.routingKey());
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
        assertThat(routingKeys.get("RECOVERS")).as("按路由键分流，重试后不能变").isEqualTo(KEY);
        assertThat(attempts.get("BAD").get()).as("首次投递加重试次数").isEqualTo(DELIVERY_LIMIT + 1);
        assertThat(attempts.get("PERMANENT").get()).isEqualTo(1);
        assertThat(dead).as("死信队列").containsOnlyKeys("BAD", "PERMANENT");
        var kept = dead.get("BAD");
        assertThat(new String(kept.getBody(), StandardCharsets.UTF_8)).isEqualTo(body("BAD"));
        assertThat(kept.getMessageProperties().getHeaders()).as("签名头留着，才能重新验签处理")
                .containsEntry("X-Payment-Signature", "sig-BAD");
    }

    @Test
    @DisplayName("中断期间不进死信，恢复后全部处理；等重试时不堵别的消息；线上已有的旧队列照用")
    void outageIsWaitedOutWithoutDeadLetteringOrBlockingOthers() throws Exception {
        // 旧版本建的队列：参数写死在这里，与线上一致
        var admin = new RabbitAdmin(factory);
        admin.declareQueue(QueueBuilder.durable(queue).quorum().deliveryLimit(DELIVERY_LIMIT)
                .deadLetterExchange(queue + ".dlx").deadLetterRoutingKey(queue).build());
        var down = new AtomicBoolean(true);
        Map<String, AtomicInteger> handled = new ConcurrentHashMap<>();
        inbound.consume(new InboundBinding(exchange, queue, List.of(KEY), DELIVERY_LIMIT), m -> {
            if (down.get() && !m.messageId().equals("OTHER")) throw new IllegalStateException("db down");
            handled.computeIfAbsent(m.messageId(), k -> new AtomicInteger()).incrementAndGet();
        });
        inbound.start();
        for (int i = 0; i < 20; i++) send("PAY-" + i);
        long sent = System.currentTimeMillis();
        send("OTHER");
        while (!handled.containsKey("OTHER") && System.currentTimeMillis() - sent < 5_000) Thread.sleep(10);
        // 若等待占着消费线程，前面 20 条各等 500ms，至少要 10 秒才轮到它
        assertThat(handled).as("别的消息不用等重试").containsKey("OTHER");

        Thread.sleep(Math.max(0, 1_200 - (System.currentTimeMillis() - sent))); // 第 1 次重试（500ms）也失败了
        assertThat(template.receive(queue + ".dlq", 100)).as("中断期间不进死信").isNull();
        down.set(false);
        long deadline = System.currentTimeMillis() + 10_000;
        while (handled.size() < 21 && System.currentTimeMillis() < deadline) Thread.sleep(50);

        assertThat(handled).hasSize(21);
        assertThat(handled.values()).as("各处理成功一次").allMatch(n -> n.get() == 1);
        assertThat(template.receive(queue + ".dlq", 100)).isNull();
    }

    @Test
    @DisplayName("重试队列不在时退回原队列重投，到上限进死信，不丢")
    void missingRetryQueueFallsBackToBrokerRedelivery() {
        inbound.consume(new InboundBinding(exchange, queue, List.of(KEY), DELIVERY_LIMIT), m -> {
            throw new IllegalStateException("db down");
        });
        inbound.start();
        var admin = new RabbitAdmin(factory);
        DELAYS.forEach(d -> admin.deleteQueue(queue + ".retry." + d.toMillis() + "ms"));
        send("PAY");

        var dead = template.receive(queue + ".dlq", 10_000);
        assertThat(dead).isNotNull();
        assertThat(dead.getMessageProperties().getMessageId()).isEqualTo("PAY");
    }

    private void send(String id) {
        template.send(exchange, KEY, MessageBuilder.withBody(body(id).getBytes(StandardCharsets.UTF_8))
                .setMessageId(id).setHeader("X-Payment-Signature", "sig-" + id).build());
    }

    private static String body(String id) {
        return "{\"paymentNo\":\"" + id + "\",\"subject\":\"收款\"}";
    }
}

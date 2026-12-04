package ai.neargo.shop.event.rabbit;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.event.broker.InboundBinding;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Exchange;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.Queue;

import java.nio.charset.StandardCharsets;
import java.util.List;

@DisplayName("外部消息入口的 RabbitMQ 拓扑与消息转换")
class RabbitInboundQueuesTest {

    @Test
    void declaresTopicExchangeQuorumQueueWithDeliveryLimitAndDeadLetter() {
        var d = RabbitInboundQueues.topology(
                new InboundBinding("nearpay.results", "shop.payment-results", List.of("MALL.PAYMENT_SUCCEEDED"), 5));
        assertThat(d.getDeclarablesByType(Exchange.class))
                .extracting(Exchange::getName, Exchange::getType, Exchange::isDurable)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("nearpay.results", "topic", true),
                        org.assertj.core.groups.Tuple.tuple("shop.payment-results.dlx", "direct", true));
        var work = d.getDeclarablesByType(Queue.class).stream()
                .filter(q -> q.getName().equals("shop.payment-results")).findFirst().orElseThrow();
        assertThat(work.getArguments())
                .containsEntry("x-queue-type", "quorum")
                .containsEntry("x-delivery-limit", 5)
                .containsEntry("x-dead-letter-exchange", "shop.payment-results.dlx")
                .containsEntry("x-dead-letter-routing-key", "shop.payment-results");
        assertThat(d.getDeclarablesByType(Queue.class)).extracting(Queue::getName)
                .contains("shop.payment-results.dlq");
        assertThat(d.getDeclarablesByType(Binding.class))
                .extracting(Binding::getExchange, Binding::getRoutingKey, Binding::getDestination)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("nearpay.results", "MALL.PAYMENT_SUCCEEDED", "shop.payment-results"),
                        org.assertj.core.groups.Tuple.tuple("shop.payment-results.dlx", "shop.payment-results", "shop.payment-results.dlq"));
    }

    @Test
    void messageKeepsIdRoutingKeyHeadersAndRawUtf8Body() {
        var props = new MessageProperties();
        props.setMessageId("EV1");
        props.setReceivedRoutingKey("MALL.PAYMENT_SUCCEEDED");
        props.setHeader("X-Payment-Environment", "SANDBOX");
        props.setHeader("X-Payment-Timestamp", 1764830000L);
        String raw = "{\"storeNo\":\"ST1\",\"subject\":\"收款\"}";
        var inbound = RabbitInboundQueues.toInbound(new Message(raw.getBytes(StandardCharsets.UTF_8), props));
        assertThat(inbound.messageId()).isEqualTo("EV1");
        assertThat(inbound.routingKey()).isEqualTo("MALL.PAYMENT_SUCCEEDED");
        assertThat(inbound.header("X-Payment-Environment")).isEqualTo("SANDBOX");
        assertThat(inbound.header("X-Payment-Timestamp")).isEqualTo("1764830000");
        assertThat(inbound.body()).isEqualTo(raw);
    }
}

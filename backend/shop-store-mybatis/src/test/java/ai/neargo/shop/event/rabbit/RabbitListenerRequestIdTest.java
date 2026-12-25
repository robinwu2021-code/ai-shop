package ai.neargo.shop.event.rabbit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.event.broker.BrokerDeadLetterException;
import ai.neargo.shop.event.broker.BrokerMessage;
import ai.neargo.shop.event.broker.BrokerSubscription;
import ai.neargo.shop.event.broker.InboundBinding;
import ai.neargo.shop.observability.MdcTasks;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import tools.jackson.databind.ObjectMapper;

/** RabbitMQ 的两个消费入口：消息里没有请求号，每收一次生成一个，永久失败也不留在容器线程上。 */
class RabbitListenerRequestIdTest {

    private final ObjectMapper json = new ObjectMapper();
    private final List<String> seen = new ArrayList<>();

    @Test
    @DisplayName("内部事件：每条一个号，转死信后线程上不留")
    void internalEvents() {
        var broker = new RabbitMessageBroker(mock(CachingConnectionFactory.class), new RabbitEventsProperties(), json);
        Message message = EventMessages.toMessage(new BrokerMessage("EV-1", "ORDER", "O-1", "ORDER_PAID", "{}"), json);
        var listener = broker.listener(new BrokerSubscription("s", Set.of("ORDER_PAID"), true), m -> {
            seen.add(MDC.get(MdcTasks.REQUEST_ID));
            if (seen.size() == 2) throw new BrokerDeadLetterException("bad");
        });
        listener.onMessage(message);
        assertThatThrownBy(() -> listener.onMessage(message)).isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verifyIds();
    }

    @Test
    @DisplayName("外部消息：同上")
    void inboundMessages() {
        var queues = new RabbitInboundQueues(mock(CachingConnectionFactory.class));
        Message message = new Message("{}".getBytes(), new MessageProperties());
        var listener = queues.listener(new InboundBinding("x", "q", List.of("K"), 5), m -> {
            seen.add(MDC.get(MdcTasks.REQUEST_ID));
            if (seen.size() == 2) throw new BrokerDeadLetterException("bad");
        });
        listener.onMessage(message);
        assertThatThrownBy(() -> listener.onMessage(message)).isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verifyIds();
    }

    private void verifyIds() {
        assertThat(seen).hasSize(2).doesNotHaveDuplicates().allMatch(x -> x.matches("[0-9a-f]{32}"));
        assertThat(MDC.get(MdcTasks.REQUEST_ID)).isNull();
    }
}

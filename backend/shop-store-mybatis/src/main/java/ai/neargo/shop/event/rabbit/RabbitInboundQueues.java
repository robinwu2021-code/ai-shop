package ai.neargo.shop.event.rabbit;

import ai.neargo.shop.event.broker.BrokerDeadLetterException;
import ai.neargo.shop.event.broker.InboundBinding;
import ai.neargo.shop.event.broker.InboundMessage;
import ai.neargo.shop.event.broker.InboundQueues;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Exchange;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.context.SmartLifecycle;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * {@link InboundQueues} 的 RabbitMQ 实现。外部交换机是 topic、持久（两端都可声明，幂等）；本服务的队列是仲裁队列，
 * 带投递上限，死信经 {@code <queue>.dlx} 到 {@code <queue>.dlq}。broker 暂时连不上不阻止启动：声明失败只记日志，
 * 连接恢复后再声明，容器自己重连。
 */
public class RabbitInboundQueues implements InboundQueues, SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(RabbitInboundQueues.class);

    private final CachingConnectionFactory connections;
    private final List<Registered> registered = new ArrayList<>();
    private final List<SimpleMessageListenerContainer> containers = new ArrayList<>();
    private volatile boolean running;

    private record Registered(InboundBinding binding, Consumer<InboundMessage> handler) {}

    public RabbitInboundQueues(CachingConnectionFactory connections) {
        this.connections = connections;
    }

    @Override
    public synchronized void consume(InboundBinding binding, Consumer<InboundMessage> handler) {
        var r = new Registered(binding, handler);
        registered.add(r);
        if (running) {
            RabbitAdmin admin = new RabbitAdmin(connections);
            declare(admin, List.of(r));
            startContainer(admin, r);
        }
    }

    @Override
    public synchronized void start() {
        RabbitAdmin admin = new RabbitAdmin(connections);
        var snapshot = List.copyOf(registered);
        declare(admin, snapshot);
        connections.addConnectionListener(connection -> declare(admin, List.copyOf(registered)));
        snapshot.forEach(r -> startContainer(admin, r));
        running = true;
        log.info("[inbound] RabbitMQ 已启动：{} 条外部订阅", snapshot.size());
    }

    static Declarables topology(InboundBinding b) {
        var exchange = new TopicExchange(b.exchange(), true, false);
        var dlx = new DirectExchange(b.queue() + ".dlx", true, false);
        Queue dlq = QueueBuilder.durable(b.queue() + ".dlq").quorum().build();
        Queue work = QueueBuilder.durable(b.queue()).quorum()
                .deliveryLimit(b.deliveryLimit())
                .deadLetterExchange(dlx.getName())
                .deadLetterRoutingKey(b.queue())
                .build();
        var declarables = new ArrayList<org.springframework.amqp.core.Declarable>(
                List.of(exchange, dlx, dlq, work, BindingBuilder.bind(dlq).to(dlx).with(b.queue())));
        b.routingKeys().forEach(key -> declarables.add(BindingBuilder.bind(work).to(exchange).with(key)));
        return new Declarables(declarables);
    }

    static InboundMessage toInbound(Message m) {
        var props = m.getMessageProperties();
        Map<String, String> headers = new HashMap<>();
        props.getHeaders().forEach((k, v) -> {
            if (v != null) headers.put(k, v.toString());
        });
        return new InboundMessage(props.getMessageId(), props.getReceivedRoutingKey(), headers, new String(m.getBody(), StandardCharsets.UTF_8));
    }

    private void startContainer(RabbitAdmin admin, Registered r) {
        var c = new SimpleMessageListenerContainer(connections);
        c.setQueueNames(r.binding().queue());
        c.setMessageListener(m -> {
            try {
                r.handler().accept(toInbound(m));
            } catch (BrokerDeadLetterException e) {
                // 永久失败：不重投，直接转死信
                throw new AmqpRejectAndDontRequeueException(e.getMessage(), e);
            }
        });
        c.setAcknowledgeMode(AcknowledgeMode.AUTO);
        c.setDefaultRequeueRejected(true);
        c.setPrefetchCount(10);
        c.setMissingQueuesFatal(false);
        c.setAmqpAdmin(admin);
        c.start();
        containers.add(c);
    }

    private void declare(RabbitAdmin admin, List<Registered> list) {
        try {
            for (Registered r : list) {
                Declarables d = topology(r.binding());
                d.getDeclarablesByType(Exchange.class).forEach(admin::declareExchange);
                d.getDeclarablesByType(Queue.class).forEach(admin::declareQueue);
                d.getDeclarablesByType(Binding.class).forEach(admin::declareBinding);
            }
        } catch (AmqpException e) {
            log.warn("[inbound] RabbitMQ 拓扑声明失败，连接恢复后重试：{}", e.toString());
        }
    }

    @Override
    public synchronized void stop() {
        containers.forEach(SimpleMessageListenerContainer::stop);
        containers.clear();
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}

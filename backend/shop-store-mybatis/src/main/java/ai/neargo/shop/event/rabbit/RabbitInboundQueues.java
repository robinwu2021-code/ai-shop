package ai.neargo.shop.event.rabbit;

import ai.neargo.shop.event.broker.BrokerDeadLetterException;
import ai.neargo.shop.event.broker.InboundBinding;
import ai.neargo.shop.event.broker.InboundMessage;
import ai.neargo.shop.event.broker.InboundQueues;
import ai.neargo.shop.observability.MdcTasks;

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
import org.springframework.amqp.core.MessageListener;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.context.SmartLifecycle;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * {@link InboundQueues} 的 RabbitMQ 实现。外部交换机是 topic、持久（两端都可声明，幂等）；本服务的队列是仲裁队列，
 * 带投递上限，死信经 {@code <queue>.dlx} 到 {@code <queue>.dlq}。broker 暂时连不上不阻止启动：声明失败只记日志，
 * 连接恢复后再声明，容器自己重连。
 *
 * <p><b>重试间隔</b>：暂时失败的消息另存进 {@code <queue>.retry.<毫秒>ms}，到时由 broker 送回原队列，消费线程不等待。
 * 第 1 次等 5 秒，之后每次 30 秒；投递上限 5 时共等 125 秒，盖得住一两分钟的数据库中断。
 * 不用给原队列加参数：仲裁队列的参数不能原地改，线上已有同名队列。
 */
public class RabbitInboundQueues implements InboundQueues, SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(RabbitInboundQueues.class);

    static final List<Duration> RETRY_DELAYS = List.of(Duration.ofSeconds(5), Duration.ofSeconds(30));
    /** 已重试次数、原路由键（从重试队列送回时路由键会变成队列名） */
    static final String RETRIES = "x-shop-retries";
    static final String ROUTING_KEY = "x-shop-routing-key";
    private static final int CONFIRM_TIMEOUT_SECONDS = 5;

    private final CachingConnectionFactory connections;
    private final List<Duration> retryDelays;
    private final RabbitTemplate retryTemplate;
    private final List<Registered> registered = new ArrayList<>();
    private final List<SimpleMessageListenerContainer> containers = new ArrayList<>();
    private volatile boolean running;

    private record Registered(InboundBinding binding, Consumer<InboundMessage> handler) {}

    /** @param connections 须开启发布确认（CORRELATED）与退回，重试消息确认落队后才确认原消息 */
    public RabbitInboundQueues(CachingConnectionFactory connections) {
        this(connections, RETRY_DELAYS);
    }

    RabbitInboundQueues(CachingConnectionFactory connections, List<Duration> retryDelays) {
        this.connections = connections;
        this.retryDelays = List.copyOf(retryDelays);
        this.retryTemplate = new RabbitTemplate(connections);
        this.retryTemplate.setMandatory(true);
        this.retryTemplate.setUsePublisherConnection(true);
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

    /** 重试队列：到时送回原队列；at-least-once 保证原队列暂时收不了时消息不丢。间隔写进队列名，以后改间隔不会撞参数。 */
    static List<Queue> retryQueues(String queue, List<Duration> delays) {
        return delays.stream().distinct().map(delay -> QueueBuilder.durable(retryQueue(queue, delay)).quorum()
                .ttl((int) delay.toMillis())
                .deadLetterExchange("")
                .deadLetterRoutingKey(queue)
                .overflow(QueueBuilder.Overflow.rejectPublish)
                .withArgument("x-dead-letter-strategy", "at-least-once")
                .build()).toList();
    }

    private static String retryQueue(String queue, Duration delay) {
        return queue + ".retry." + delay.toMillis() + "ms";
    }

    static InboundMessage toInbound(Message m) {
        var props = m.getMessageProperties();
        Map<String, String> headers = new HashMap<>();
        props.getHeaders().forEach((k, v) -> {
            if (v != null) headers.put(k, v.toString());
        });
        return new InboundMessage(props.getMessageId(), routingKey(props), headers, new String(m.getBody(), StandardCharsets.UTF_8));
    }

    private static String routingKey(MessageProperties props) {
        Object original = props.getHeaders().get(ROUTING_KEY);
        return original != null ? original.toString() : props.getReceivedRoutingKey();
    }

    /** 暂时失败：还有次数就存进重试队列，正常返回即确认原消息；次数用完转死信；存不进去就按原样退回重投。 */
    private void retryLater(InboundBinding binding, Message m, RuntimeException cause) {
        var props = m.getMessageProperties();
        int retries = props.getHeaders().get(RETRIES) instanceof Number n ? n.intValue() : 0;
        if (retries >= binding.deliveryLimit()) {
            throw new AmqpRejectAndDontRequeueException("重试 " + retries + " 次仍失败，转死信：" + cause.getMessage(), cause);
        }
        Duration delay = retryDelays.get(Math.min(retries, retryDelays.size() - 1));
        Message copy = MessageBuilder.fromClonedMessage(m)
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .setHeader(RETRIES, retries + 1)
                .setHeader(ROUTING_KEY, routingKey(props))
                .build();
        copy.getMessageProperties().getHeaders().keySet()
                .removeIf(k -> k.equals("x-death") || k.startsWith("x-first-death-") || k.startsWith("x-last-death-"));
        var correlation = new CorrelationData();
        try {
            retryTemplate.send("", retryQueue(binding.queue(), delay), copy, correlation);
            var confirm = correlation.getFuture().get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!confirm.ack() || correlation.getReturned() != null) {
                throw new AmqpException("重试队列没有接收：" + confirm.reason());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw cause;
        } catch (AmqpException | ExecutionException | TimeoutException e) {
            log.warn("[inbound] {} 存不进重试队列，退回重投：{}", props.getMessageId(), e.toString());
            throw cause;
        }
        log.warn("[inbound] {} 处理失败，{} 秒后第 {} 次重试（最多 {} 次）：{}", props.getMessageId(), delay.toSeconds(),
                retries + 1, binding.deliveryLimit(), cause.toString());
    }

    private void startContainer(RabbitAdmin admin, Registered r) {
        var c = new SimpleMessageListenerContainer(connections);
        c.setQueueNames(r.binding().queue());
        c.setMessageListener(listener(r.binding(), r.handler()));
        c.setAcknowledgeMode(AcknowledgeMode.AUTO);
        c.setDefaultRequeueRejected(true);
        c.setPrefetchCount(10);
        c.setMissingQueuesFatal(false);
        c.setAmqpAdmin(admin);
        c.start();
        containers.add(c);
    }

    /** 外部消息没有我们的请求号，每收一次生成一个；失败日志也要带，所以包在最外。 */
    MessageListener listener(InboundBinding binding, Consumer<InboundMessage> handler) {
        return m -> {
            try (var ignored = MdcTasks.requestScope()) {
                consume(binding, handler, m);
            }
        };
    }

    private void consume(InboundBinding binding, Consumer<InboundMessage> handler, Message m) {
        try {
            handler.accept(toInbound(m));
        } catch (BrokerDeadLetterException e) {
            // 永久失败：不重投，直接转死信
            throw new AmqpRejectAndDontRequeueException(e.getMessage(), e);
        } catch (RuntimeException e) {
            retryLater(binding, m, e);
        }
    }

    private void declare(RabbitAdmin admin, List<Registered> list) {
        try {
            for (Registered r : list) {
                Declarables d = topology(r.binding());
                d.getDeclarablesByType(Exchange.class).forEach(admin::declareExchange);
                d.getDeclarablesByType(Queue.class).forEach(admin::declareQueue);
                d.getDeclarablesByType(Binding.class).forEach(admin::declareBinding);
            }
            for (Registered r : list) retryQueues(r.binding().queue(), retryDelays).forEach(admin::declareQueue);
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

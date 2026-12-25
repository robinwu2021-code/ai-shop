package ai.neargo.shop.realtime;

import ai.neargo.shop.event.broker.BrokerMessage;
import ai.neargo.shop.event.broker.BrokerSubscription;
import ai.neargo.shop.event.broker.MessageBroker;
import ai.neargo.shop.observability.MdcTasks;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 实时通知用哪条 MQ（TDD-实时通知模块SSE §2.2）：发送与接收共用这一处判断。
 *
 * <ul>
 *   <li>{@code shop.realtime.enabled} 没开（默认）→ 空：不发、不收，主程序照常起，部署时按需打开；</li>
 *   <li>开了且有 {@link MessageBroker}（{@code shop.events.transport=rabbitmq}）→ 真 MQ，多实例可用；</li>
 *   <li>开了但没有 MQ（本机、测试）→ <b>进程内 MQ 替身</b>：同一套发布 / 广播订阅语义，只支持单实例。</li>
 * </ul>
 *
 * <p>替身<b>不注册成 {@link MessageBroker} bean</b>：别的模块按「有没有 MessageBroker」决定走不走中间件，
 * 不能被它误导。
 */
@Component
public class RealtimeBrokerSource implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(RealtimeBrokerSource.class);

    private final ObjectProvider<MessageBroker> brokers;
    private final boolean enabled;
    private final InProcessBroker local = new InProcessBroker();

    public RealtimeBrokerSource(ObjectProvider<MessageBroker> brokers,
                                @Value("${shop.realtime.enabled:false}") boolean enabled) {
        this.brokers = brokers;
        this.enabled = enabled;
    }

    public boolean enabled() {
        return enabled;
    }

    /** 没开返回空；开了返回真 MQ，没有真 MQ 时返回进程内替身 */
    public Optional<MessageBroker> broker() {
        if (!enabled) return Optional.empty();
        MessageBroker real = brokers.getIfAvailable();
        return Optional.of(real != null ? real : local);
    }

    public boolean inProcess() {
        return enabled && brokers.getIfAvailable() == null;
    }

    @Override
    public void destroy() {
        local.executor.shutdownNow();
    }

    /** 进程内替身：发布后在单独的虚拟线程上交给每条订阅（广播语义），不占业务线程 */
    static final class InProcessBroker implements MessageBroker {
        private record Subscription(BrokerSubscription spec, Consumer<BrokerMessage> handler) { }

        private final List<Subscription> subscriptions = new CopyOnWriteArrayList<>();
        final ExecutorService executor = Executors.newSingleThreadExecutor(
                Thread.ofVirtual().name("realtime-local-mq").factory());

        @Override
        public void publish(BrokerMessage message) {
            executor.execute(MdcTasks.wrapRequest(() -> deliver(message)));
        }

        private void deliver(BrokerMessage message) {
            for (var s : subscriptions) {
                if (!s.spec().eventTypes().contains(message.eventType())) continue;
                try {
                    s.handler().accept(message);
                } catch (RuntimeException e) {
                    log.warn("realtime in-process delivery failed subscription={} cause={}", s.spec().name(),
                            e.getClass().getSimpleName());
                }
            }
        }

        @Override
        public void subscribe(BrokerSubscription subscription, Consumer<BrokerMessage> handler) {
            subscriptions.add(new Subscription(subscription, handler));
        }
    }
}

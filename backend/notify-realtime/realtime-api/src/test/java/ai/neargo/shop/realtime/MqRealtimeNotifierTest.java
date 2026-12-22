package ai.neargo.shop.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import ai.neargo.shop.event.broker.BrokerMessage;
import ai.neargo.shop.event.broker.BrokerSubscription;
import ai.neargo.shop.event.broker.MessageBroker;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

/** 统一发送工具（AC7）：合格的经 MQ 发出、信封固定；不合格的丢弃；没有 MQ 或 MQ 出错都不抛。 */
class MqRealtimeNotifierTest {

    static final class RecordingBroker implements MessageBroker {
        final List<BrokerMessage> published = new ArrayList<>();
        boolean fail;

        @Override
        public void publish(BrokerMessage message) {
            if (fail) throw new IllegalStateException("broker down");
            published.add(message);
        }

        @Override
        public void subscribe(BrokerSubscription subscription, Consumer<BrokerMessage> handler) {
        }
    }

    private static MqRealtimeNotifier notifier(MessageBroker broker) {
        var beans = new DefaultListableBeanFactory();
        if (broker != null) beans.registerSingleton("broker", broker);
        return new MqRealtimeNotifier(new RealtimeBrokerSource(beans.getBeanProvider(MessageBroker.class), true));
    }

    private static RealtimeNotice kitchen() {
        return RealtimeNotice.signal("EV1:FOOD_KITCHEN", RealtimeBiz.FOOD_KITCHEN, "FOOD", "E1", "S1",
                RealtimeTarget.stations(List.of("ST1")));
    }

    @Test
    @DisplayName("合格的通知经 MQ 发出：信封固定，载荷能原样读回")
    void publishes() {
        var broker = new RecordingBroker();
        notifier(broker).send(kitchen());
        assertThat(broker.published).hasSize(1);
        var m = broker.published.get(0);
        assertThat(m.eventType()).isEqualTo(RealtimeMessages.EVENT_TYPE);
        assertThat(m.aggregateType()).isEqualTo(RealtimeMessages.AGGREGATE_TYPE);
        assertThat(m.aggregateId()).isEqualTo("S1");
        var back = MqRealtimeNotifier.JSON.readValue(m.payload(), RealtimeNotice.class);
        assertThat(back.noticeId()).isEqualTo("EV1:FOOD_KITCHEN");
        assertThat(back.target().values()).containsExactly("ST1");
        assertThat(back.ttlSeconds()).isEqualTo(60);
        assertThat(back.occurredAt()).isNotNull();
    }

    @Test
    @DisplayName("不合格的不进 MQ；没开模块不发；进程内替身、MQ 出错、传 null 都不抛")
    void neverThrows() {
        var broker = new RecordingBroker();
        notifier(broker).send(RealtimeNotice.signal("EV1", "NOPE", "FOOD", "E1", "S1", RealtimeTarget.store()));
        assertThat(broker.published).isEmpty();
        assertThatCode(() -> notifier(null).send(kitchen())).doesNotThrowAnyException();
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("broker", broker);
        new MqRealtimeNotifier(new RealtimeBrokerSource(beans.getBeanProvider(MessageBroker.class), false)).send(kitchen());
        assertThat(broker.published).isEmpty();
        broker.fail = true;
        assertThatCode(() -> notifier(broker).send(kitchen())).doesNotThrowAnyException();
        assertThatCode(() -> notifier(broker).send(null)).doesNotThrowAnyException();
    }
}

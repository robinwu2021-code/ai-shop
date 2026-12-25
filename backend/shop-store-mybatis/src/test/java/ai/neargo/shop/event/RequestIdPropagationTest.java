package ai.neargo.shop.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.observability.MdcTasks;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** 一次请求 → 线程池 → 消息消费，看到的是同一个请求号。 */
@DisplayName("请求号进到消息消费里")
class RequestIdPropagationTest {

    private final List<String> seen = new CopyOnWriteArrayList<>();

    @AfterEach
    void clear() {
        MDC.clear();
    }

    private OutboxConsumer consumer(boolean afterCommitOnly) {
        return new OutboxConsumer() {
            @Override public boolean afterCommitOnly() { return afterCommitOnly; }
            @Override public boolean supports(String type) { return true; }
            @Override public void consume(SysOutbox e) { seen.add(String.valueOf(MDC.get(MdcTasks.REQUEST_ID))); }
        };
    }

    /** 不用 awaitIdle：任务刚取出、还没记成在跑的那一瞬它也算空闲。 */
    private void waitForSeen(int count) throws InterruptedException {
        for (int i = 0; i < 1000 && seen.size() < count; i++) Thread.sleep(10);
    }

    private static SysOutbox pending(long id) {
        SysOutbox e = new SysOutbox();
        e.setId(id);
        e.setEventNo("EV-" + id);
        e.setEventType("ORDER_PAID");
        e.setStatus(SysOutbox.PENDING);
        return e;
    }

    private OutboxDispatcher dispatcher(SysOutboxMapper mapper) {
        return new OutboxDispatcher(mapper, List.of(consumer(false)), mock(PlatformTransactionManager.class));
    }

    @Test
    @DisplayName("发件箱：请求线程先交线程池，再进投递泵，消费者里还是那个号；没有号的那条另生成，不串前一条的")
    void outboxConsumerSeesTheRequestId() throws Exception {
        SysOutboxMapper mapper = mock(SysOutboxMapper.class);
        when(mapper.selectById(1L)).thenReturn(pending(1));
        when(mapper.selectById(2L)).thenReturn(pending(2));
        OutboxPump pump = new OutboxPump(dispatcher(mapper), true);
        MDC.put(MdcTasks.REQUEST_ID, "req-1");
        Thread worker = new Thread(MdcTasks.wrap(() -> pump.submit(1, "ORDER-A")));
        worker.start();
        worker.join();
        MDC.clear();
        waitForSeen(1);
        pump.submit(2, "ORDER-A");
        waitForSeen(2);
        pump.shutdown();
        assertThat(seen).hasSize(2);
        assertThat(seen.get(0)).isEqualTo("req-1");
        assertThat(seen.get(1)).matches("[0-9a-f]{32}");
    }

    @Test
    @DisplayName("发件箱：失败重排之后还是同一个号")
    void retryKeepsTheRequestId() throws Exception {
        OutboxDispatcher failing = mock(OutboxDispatcher.class);
        when(failing.dispatchOne(anyLong())).thenAnswer(inv -> {
            seen.add(String.valueOf(MDC.get(MdcTasks.REQUEST_ID)));
            return new OutboxDispatcher.Outcome(false, seen.size() == 1 ? Duration.ZERO : null);
        });
        OutboxPump pump = new OutboxPump(failing, true);
        MDC.put(MdcTasks.REQUEST_ID, "req-1");
        pump.submit(1, "ORDER-A");
        waitForSeen(2);
        pump.shutdown();
        assertThat(seen).containsExactly("req-1", "req-1");
    }

    @Test
    @DisplayName("扫描补投：每条各有一个号，处理完不留在线程上")
    void scannedEventsGetTheirOwnId() {
        SysOutboxMapper mapper = mock(SysOutboxMapper.class);
        when(mapper.selectList(any())).thenReturn(new ArrayList<>(List.of(pending(1), pending(2))));
        when(mapper.selectById(1L)).thenReturn(pending(1));
        when(mapper.selectById(2L)).thenReturn(pending(2));
        assertThat(dispatcher(mapper).dispatchPending()).isEqualTo(2);
        assertThat(seen).hasSize(2).doesNotHaveDuplicates().allMatch(x -> x.matches("[0-9a-f]{32}"));
        assertThat(MDC.get(MdcTasks.REQUEST_ID)).isNull();
    }

    @Test
    @DisplayName("提交后通知：后台线程上的消费者看到请求的号")
    void notificationConsumerSeesTheRequestId() throws Exception {
        @SuppressWarnings("unchecked")
        ObjectProvider<OutboxConsumer> provider = mock(ObjectProvider.class);
        when(provider.orderedStream()).thenAnswer(inv -> Stream.of(consumer(true)));
        var notifications = new AfterCommitNotifications(provider, new ObjectMapper(), true);
        MDC.put(MdcTasks.REQUEST_ID, "req-1");
        notifications.publish(new Paid("O1"));
        MDC.clear();
        notifications.publish(new Paid("O2"));
        notifications.destroy();
        assertThat(seen).hasSize(2);
        assertThat(seen.get(0)).isEqualTo("req-1");
        assertThat(seen.get(1)).matches("[0-9a-f]{32}");
    }

    private record Paid(String id) implements DomainEvent {
        @Override public String aggregateType() { return "ORDER"; }
        @Override public String aggregateId() { return id; }
        @Override public String eventType() { return "ORDER_PAID"; }
    }
}

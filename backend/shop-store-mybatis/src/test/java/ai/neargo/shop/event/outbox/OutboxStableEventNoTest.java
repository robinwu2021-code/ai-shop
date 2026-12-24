package ai.neargo.shop.event.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import ai.neargo.shop.event.DomainEvent;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.event.SysOutboxMapper;
import ai.neargo.shop.event.outbox.runtime.UnifiedOutboxFacade;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import tools.jackson.databind.ObjectMapper;

/**
 * 统一模式下，发布入口的每一种写法都按现行格式落发件箱。
 *
 * <p>漏掉一种的后果（D33，2026-12-24）：那些行没有来源标记，既不投递，又让下次启动检查拒绝整个服务。
 */
@DisplayName("统一模式：带稳定事件号的发布也按现行格式写发件箱")
class OutboxStableEventNoTest extends OutboxTestFixture {

    record Fact(String aggregateId, String detail) implements DomainEvent {
        @Override public String aggregateType() { return "ORDER"; }
        @Override public String eventType() { return "PRINT_CONTROL"; }
    }

    private final SysOutboxMapper legacy = mock(SysOutboxMapper.class);
    private OutboxEventBus bus;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void bus() {
        var facade = new UnifiedOutboxFacade(new ObjectMapper());
        facade.register(store, List.of(new OutboxHandler() {
            @Override public String handlerId() { return "print"; }
            @Override public boolean supports(String type) { return "PRINT_CONTROL".equals(type); }
            @Override public DeliveryResult handle(OutboxEnvelope event) { return DeliveryResult.sent(); }
        }));
        bus = new OutboxEventBus(legacy, new ObjectMapper(), mock(ObjectProvider.class));
        bus.setUnified(facade);
    }

    @Test
    @DisplayName("事务里发布：同事务提交，有来源、有投递目标，启动检查不再拦")
    void joinsBusinessTransactionAndIsDeliverable() {
        tx.executeWithoutResult(s -> {
            bus.publish("PC-1", new Fact("O1", "a"));
            s.setRollbackOnly();
        });
        assertThat(count()).isZero();

        tx.executeWithoutResult(s -> bus.publish("PC-1", new Fact("O1", "a")));

        var row = jdbc.queryForMap("SELECT * FROM sys_outbox");
        assertThat(row.get("event_no")).isEqualTo("PC-1");
        assertThat(row.get("source_system")).isEqualTo("PLATFORM");
        assertThat(row.get("source_event_no")).isEqualTo("PC-1");
        assertThat(store.unadoptedCount()).isZero();
        assertThat(store.findDue(java.time.Instant.now().plusSeconds(1), 10)).hasSize(1);
        verifyNoInteractions(legacy);
    }

    @Test
    @DisplayName("没有事务的调用方：自己起一个事务写入")
    void opensItsOwnTransactionWhenCallerHasNone() {
        bus.publish("PC-1", new Fact("O1", "a"));
        assertThat(count()).isEqualTo(1);
        assertThat(store.unadoptedCount()).isZero();
    }

    @Test
    @DisplayName("同号同内容重发只留一条；同号不同内容报错")
    void replayIsIdempotentAndConflictIsRejected() {
        tx.executeWithoutResult(s -> {
            bus.publish("PC-1", new Fact("O1", "a"));
            bus.publish("PC-1", new Fact("O1", "a"));
        });
        bus.publish("PC-1", new Fact("O1", "a"));
        assertThat(count()).isEqualTo(1);
        assertThatThrownBy(() -> bus.publish("PC-1", new Fact("O1", "b")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("PC-1");
    }

    @Test
    @DisplayName("切到统一模式之前就发过的同号事件，不再发第二次")
    void legacyRowWithSameNumberCountsAsPublished() {
        jdbc.update("INSERT INTO sys_outbox (event_no,aggregate_type,aggregate_id,event_type,payload,status,"
                + "retry_count,created_at) VALUES ('PC-1','ORDER','O1','PRINT_CONTROL',"
                + "'{\"detail\": \"a\", \"aggregateId\": \"O1\"}','SENT',0,?)", Timestamp.from(now));
        bus.publish("PC-1", new Fact("O1", "a"));
        assertThat(count()).isEqualTo(1);
    }

    @Test
    @DisplayName("约束：发布入口的每个公开方法，在统一模式下都不碰旧格式的写法")
    void everyPublishMethodUsesTheCurrentFormat() throws Exception {
        List<Method> entries = Arrays.stream(OutboxEventBus.class.getDeclaredMethods())
                .filter(m -> Modifier.isPublic(m.getModifiers()) && !m.isSynthetic())
                .filter(m -> List.of(m.getParameterTypes()).contains(DomainEvent.class))
                .toList();
        assertThat(entries).hasSizeGreaterThanOrEqualTo(3);
        int no = 0;
        for (Method entry : entries) {
            String eventNo = "EV-" + no++;
            Object[] args = Arrays.stream(entry.getParameterTypes())
                    .map(t -> t == DomainEvent.class ? new Fact(eventNo, "a") : (Object) eventNo).toArray();
            tx.executeWithoutResult(s -> {
                try {
                    entry.invoke(bus, args);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(entry.toString(), e);
                }
            });
        }
        assertThat(count()).isEqualTo(entries.size());
        assertThat(store.unadoptedCount()).isZero();
        verifyNoInteractions(legacy);
    }

    private long count() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM sys_outbox", Long.class);
    }
}

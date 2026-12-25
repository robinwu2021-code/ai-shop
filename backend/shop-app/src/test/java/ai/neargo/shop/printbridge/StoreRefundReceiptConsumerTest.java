package ai.neargo.shop.printbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.runtime.TransactionalOutboxHandler;
import ai.neargo.shop.spi.trade.OrderEvents.StoreOrderRefunded;
import ai.neargo.shop.trade.order.printing.BusinessPrintFactService;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import tools.jackson.databind.ObjectMapper;

/** 退款小票事实要在交易事务里写（{@code recordStoreRefund} 是 MANDATORY），时刻取事件落表的时刻 */
class StoreRefundReceiptConsumerTest {

    private static final StoreOrderRefunded EVENT = new StoreOrderRefunded("OS1", null, "RETAIL", "E1", "S1", "RF1",
            100, 100, true, null, "TWD", 100L, 1L);

    private final BusinessPrintFactService facts = mock(BusinessPrintFactService.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
    private final ObjectMapper json = new ObjectMapper();
    private final StoreRefundReceiptConsumer consumer = new StoreRefundReceiptConsumer(facts, json, manager);

    private SysOutbox row(String storeOrderNo) {
        var row = new SysOutbox();
        row.setAggregateId(storeOrderNo);
        row.setPayload(json.writeValueAsString(EVENT));
        row.setCreatedAt(LocalDateTime.of(2026, 12, 23, 10, 0));
        return row;
    }

    @Test
    void theFactIsWrittenInsideATradeTransactionWithTheEventTime() {
        var status = mock(TransactionStatus.class);
        when(manager.getTransaction(any())).thenReturn(status);

        consumer.consume(row("OS1"));

        var order = inOrder(manager, facts);
        order.verify(manager).getTransaction(any());
        order.verify(facts).recordStoreRefund(EVENT,
                LocalDateTime.of(2026, 12, 23, 10, 0).atZone(ZoneId.systemDefault()).toInstant());
        order.verify(manager).commit(status);
        assertThat(consumer.supports(EVENT.eventType())).isTrue();
    }

    @Test
    void aFailedWriteRollsBackAndLeavesTheEventToBeRetried() {
        var status = mock(TransactionStatus.class);
        when(manager.getTransaction(any())).thenReturn(status);
        when(facts.recordStoreRefund(any(), any())).thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> consumer.consume(row("OS1"))).hasMessage("boom");
        verify(manager).rollback(status);
        verify(manager, never()).commit(any());
    }

    /** 统一投递还原出来的事件只有发生时刻、没有落表时刻：以前每次都是空指针，门店单的退款小票一张也出不来 */
    @Test
    void theReceiptIsWrittenUnderUnifiedDeliveryToo() {
        when(manager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        var source = new DriverManagerDataSource("jdbc:h2:mem:store-refund-receipt;DB_CLOSE_DELAY=-1");
        new JdbcTemplate(source).execute("CREATE TABLE sys_event_consumed (event_no VARCHAR(64),"
                + "handler VARCHAR(128),consumed_at TIMESTAMP,UNIQUE(event_no,handler))");
        var handler = new TransactionalOutboxHandler(consumer, source, new DataSourceTransactionManager(source),
                "sys_event_consumed");
        var occurredAt = Instant.parse("2026-12-23T02:00:00Z");

        var result = handler.handle(new OutboxEnvelope("EV1", "PLATFORM", "EV1", EVENT.aggregateType(), "OS1",
                EVENT.eventType(), 1, "OS1", 1, json.writeValueAsString(EVENT), occurredAt));

        assertThat(result).isEqualTo(DeliveryResult.sent());
        verify(facts).recordStoreRefund(EVENT, occurredAt);
    }

    @Test
    void anEventOfAnotherOrderIsRefused() {
        assertThatThrownBy(() -> consumer.consume(row("OS2"))).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(facts, manager);
    }
}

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
import ai.neargo.shop.spi.trade.OrderEvents.StoreOrderRefunded;
import ai.neargo.shop.trade.order.printing.BusinessPrintFactService;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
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

    @Test
    void anEventOfAnotherOrderIsRefused() {
        assertThatThrownBy(() -> consumer.consume(row("OS2"))).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(facts, manager);
    }
}

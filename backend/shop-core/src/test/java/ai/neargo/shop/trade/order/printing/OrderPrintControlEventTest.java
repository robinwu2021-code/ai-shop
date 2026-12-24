package ai.neargo.shop.trade.order.printing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.print.api.OrderPrintControlChanged;
import ai.neargo.shop.store.entity.BizPrintFact;
import ai.neargo.shop.store.mapper.PrintFactMappers.PrintFactMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.printing.service.impl.OrderPrintFactServiceImpl;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import tools.jackson.databind.ObjectMapper;

class OrderPrintControlEventTest {

    @Test
    @DisplayName("单店零售单没有合并支付单：控制事件归到门店订单号，不能是空的")
    void controlEventAlwaysHasARootNumber() {
        var facts = mock(PrintFactMapper.class);
        var events = mock(OutboxEventBus.class);
        var row = new BizPrintFact();
        row.setTenantNo("T");
        row.setEntityNo("E");
        row.setStoreNo("S");
        row.setPrintFactNo("PF1");
        row.setBizRevision("1");
        row.setScene("ORDER_PAID");
        row.setSnapshotHash("H");
        row.setStoreOrderNo("SO1");
        when(facts.selectList(any())).thenReturn(List.of(row));
        var service = new OrderPrintFactServiceImpl(facts, mock(StoreOrderMapper.class), mock(PaymentMapper.class),
                mock(OrderPrintFactRecorder.class), events, new ObjectMapper());

        service.recordControl(null, "SO1", "REFUND_CONFIRMED", "REFUND:1", Instant.EPOCH);

        var event = ArgumentCaptor.forClass(OrderPrintControlChanged.class);
        verify(events).publish(startsWith("PC"), event.capture());
        assertThat(event.getValue().aggregateId()).isEqualTo("SO1");
        assertThat(event.getValue().fact().orderNo()).isEqualTo("SO1");
    }
}

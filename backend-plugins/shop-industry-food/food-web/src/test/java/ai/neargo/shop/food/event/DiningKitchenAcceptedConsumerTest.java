package ai.neargo.shop.food.event;

import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.RetryableOutboxException;
import ai.neargo.shop.food.dto.KitchenContracts.TaskVO;
import ai.neargo.shop.food.dto.KitchenContracts.TicketVO;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.spi.food.DiningOrderAccepted;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** Kitchen dispatch only: paper tickets come back when food joins the print center (D4 E1). */
class DiningKitchenAcceptedConsumerTest {
    private final KitchenTaskService kitchen=mock(KitchenTaskService.class);
    private final JsonMapper json=JsonMapper.builder().build();
    private final DiningKitchenAcceptedConsumer consumer=new DiningKitchenAcceptedConsumer(kitchen,json);

    @Test void acceptedBatchIsDispatchedToTheKitchenOnce() {
        dispatched("HOT");
        consumer.handle(event());
        verify(kitchen).accepted("E1","S1","B1","EV1");
        verifyNoMoreInteractions(kitchen);
    }

    @Test void failedKitchenDispatchPropagates() {
        when(kitchen.accepted(anyString(),anyString(),anyString(),anyString()))
                .thenThrow(new IllegalStateException("dispatch did not persist"));
        assertThatThrownBy(() -> consumer.handle(event())).isInstanceOf(IllegalStateException.class)
                .hasMessage("dispatch did not persist");
    }

    @Test void uncertainKitchenTransportIsRetryableWithTheSameOriginalIdentity() {
        when(kitchen.accepted("E1","S1","B1","EV1")).thenThrow(transport()).thenReturn(null);
        assertThatThrownBy(() -> consumer.handle(event())).isInstanceOf(RetryableOutboxException.class);
        consumer.handle(event());
        verify(kitchen,times(2)).accepted("E1","S1","B1","EV1");
    }

    private void dispatched(String station) {
        var task=new TaskVO("TASK1","TICKET1","B1","LINE1",null,station,"MAKE",1,
                BigDecimal.ONE,BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ZERO,BigDecimal.ZERO,
                "QUEUED",null,null,0,"MAKE",null,null,null,null,null);
        when(kitchen.accepted("E1","S1","B1","EV1"))
                .thenReturn(new TicketVO("TICKET1","B1","MAKE",null,"QUEUED",List.of(task)));
    }
    private static ServiceCallException transport() {
        return new ServiceCallException(CallOutcome.TIMEOUT,"kitchen",0,"Kitchen owner reply unavailable");
    }
    private OutboxEnvelope event() {
        var instant=Instant.parse("2026-10-24T00:00:00Z");
        var accepted=new DiningOrderAccepted("B1","E1","S1","C1","O1","SUB1",
                LocalDate.of(2026,10,24),"DINE_IN",instant);
        return new OutboxEnvelope("EV1","PLATFORM","EV1","FOOD_BATCH","B1",
                "DINING_ORDER_ACCEPTED",1,"B1",1,json.writeValueAsString(accepted),instant);
    }
}

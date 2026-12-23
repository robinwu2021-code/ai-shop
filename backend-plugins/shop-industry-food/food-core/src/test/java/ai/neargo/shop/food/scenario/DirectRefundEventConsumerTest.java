package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.food.service.OrderExceptionService;
import ai.neargo.shop.food.service.support.DirectRefundEventConsumer;
import ai.neargo.shop.spi.trade.OrderEvents.StoreOrderRefunded;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

class DirectRefundEventConsumerTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    @SuppressWarnings("unchecked")
    void onlyFoodRefundsAreRecordedAndDeliveryIsDurable() {
        var service = mock(OrderExceptionService.class);
        ObjectProvider<OrderExceptionService> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(service);
        var consumer = new DirectRefundEventConsumer(provider, json);
        assertThat(consumer.afterCommitOnly()).isFalse();
        assertThat(consumer.supports("STORE_ORDER_REFUNDED")).isTrue();
        consumer.consume(refunded("FOOD"));
        verify(service).recordRefund("E", "A", "SO", "RF", 1200, "CNY");
        consumer.consume(refunded("RETAIL"));
        verifyNoMoreInteractions(service);
    }

    private SysOutbox refunded(String caller) {
        var payload = new StoreOrderRefunded("SO", "G", caller, "E", "A", "RF", 1200, 1200, false, "U", "CNY",
                3600L, 1L);
        var event = new SysOutbox();
        event.setEventType(payload.eventType());
        event.setPayload(json.writeValueAsString(payload));
        return event;
    }
}

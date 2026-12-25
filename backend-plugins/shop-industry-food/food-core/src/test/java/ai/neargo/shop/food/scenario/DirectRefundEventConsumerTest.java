package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.food.service.OrderExceptionService;
import ai.neargo.shop.food.service.support.DirectRefundEventConsumer;
import ai.neargo.shop.spi.trade.OrderEvents.StoreOrderRefunded;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class DirectRefundEventConsumerTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    @SuppressWarnings("unchecked")
    void onlyFoodRefundsAreRecordedAndDeliveryIsDurable() {
        var service = mock(OrderExceptionService.class);
        ObjectProvider<OrderExceptionService> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(service);
        var consumer = new DirectRefundEventConsumer(provider, managers(mock(PlatformTransactionManager.class)), json);
        assertThat(consumer.afterCommitOnly()).isFalse();
        assertThat(consumer.supports("STORE_ORDER_REFUNDED")).isTrue();
        consumer.consume(refunded("FOOD"));
        verify(service).recordRefund("E", "A", "SO", "RF", 1200, 1500, "CNY", "SRF");
        consumer.consume(refunded("RETAIL"));
        verifyNoMoreInteractions(service);
    }

    /** 发件箱投递时开着事务；向零售问结果要在事务外。 */
    @Test
    @SuppressWarnings("unchecked")
    void asksRetailOutsideTheOutboxTransaction() {
        var manager = new DataSourceTransactionManager(
                new DriverManagerDataSource("jdbc:h2:mem:food_direct_refund;MODE=MySQL"));
        var service = mock(OrderExceptionService.class);
        ObjectProvider<OrderExceptionService> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(service);
        var active = new ArrayList<Boolean>();
        doAnswer(call -> active.add(TransactionSynchronizationManager.isActualTransactionActive()))
                .when(service).recordRefund(any(), any(), any(), any(), anyLong(), anyLong(), any(), any());
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            new DirectRefundEventConsumer(provider, managers(manager), json).consume(refunded("FOOD"));
            active.add(TransactionSynchronizationManager.isActualTransactionActive());
        });
        assertThat(active).containsExactly(false, true);
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<PlatformTransactionManager> managers(PlatformTransactionManager manager) {
        ObjectProvider<PlatformTransactionManager> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(manager);
        return provider;
    }

    private SysOutbox refunded(String caller) {
        var payload = new StoreOrderRefunded("SO", "G", caller, "E", "A", "RF", 1200, 1500, false, "U", "CNY",
                3600L, 1L, "SRF", null, null);
        var event = new SysOutbox();
        event.setEventType(payload.eventType());
        event.setPayload(json.writeValueAsString(payload));
        return event;
    }
}

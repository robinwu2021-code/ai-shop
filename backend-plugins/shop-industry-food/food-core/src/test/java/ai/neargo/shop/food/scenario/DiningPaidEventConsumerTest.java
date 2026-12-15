package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.food.service.DiningTransactionRecoveryService;
import ai.neargo.shop.food.service.impl.DiningTransactionRecoveryServiceImpl;
import ai.neargo.shop.food.service.support.DiningPaidEventConsumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

/** R1：核心的门店订单已付事件立刻触发餐饮结账受理；只收这一种、提交后通知、不落发件箱。 */
class DiningPaidEventConsumerTest {
    @SuppressWarnings("unchecked")
    final ObjectProvider<DiningTransactionRecoveryService> provider = mock(ObjectProvider.class);
    final DiningPaidEventConsumer consumer = new DiningPaidEventConsumer(provider, new ObjectMapper());

    static SysOutbox paid() {
        var event = new SysOutbox();
        event.setEventType("SUB_ORDER_PAID");
        event.setPayload("{\"subOrderNo\":\"SUB\",\"orderNo\":\"O\",\"entityNo\":\"E\",\"storeNo\":\"A\","
                + "\"userNo\":\"U\",\"payAmount\":100}");
        return event;
    }

    @Test void subscribesOnlyToStoreOrderPaidAsAnAfterCommitNotification() {
        assertThat(consumer.supports("SUB_ORDER_PAID")).isTrue();
        assertThat(consumer.supports("ORDER_PAID")).isFalse();
        assertThat(consumer.supports("STORE_ORDER_PAID")).isTrue();
        assertThat(consumer.eventTypes()).containsExactlyInAnyOrder("SUB_ORDER_PAID", "STORE_ORDER_PAID");
        assertThat(consumer.afterCommitOnly()).isTrue();
        assertThat(consumer.handlerId()).isEqualTo("food-dining-paid");
    }

    @Test void paidStoreOrderRecoversTheLocalSettlement() {
        var local = mock(DiningTransactionRecoveryServiceImpl.class);
        when(provider.getIfAvailable()).thenReturn(local);
        consumer.consume(paid());
        verify(local).recoverPaid("E", "SUB");
    }

    static SysOutbox storeOrderPaid(String caller) {
        var event = new SysOutbox();
        event.setEventType("STORE_ORDER_PAID");
        event.setPayload("{\"storeOrderNo\":\"SO\",\"payGroupNo\":\"G\",\"caller\":\"" + caller
                + "\",\"entityNo\":\"E\",\"storeNo\":\"A\",\"payAmount\":100}");
        return event;
    }

    @Test void storeOrderPaidOnlyForFoodOrders() {
        var local = mock(DiningTransactionRecoveryServiceImpl.class);
        when(provider.getIfAvailable()).thenReturn(local);
        consumer.consume(storeOrderPaid("FOOD"));
        verify(local).recoverPaid("E", "SO");
        consumer.consume(storeOrderPaid("RETAIL"));
        verifyNoMoreInteractions(local);
    }

    @Test void remoteRecoveryIsLeftToPolling() {
        var remote = mock(DiningTransactionRecoveryService.class);
        when(provider.getIfAvailable()).thenReturn(remote);
        consumer.consume(paid());
        verifyNoInteractions(remote);
    }
}

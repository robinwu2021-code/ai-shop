package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.food.service.DiningTransactionRecoveryService;
import ai.neargo.shop.food.service.impl.DiningOrderServiceImpl;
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

    @Test void subscribesToStoreOrderPaidAndCancelledAsAnAfterCommitNotification() {
        assertThat(consumer.supports("SUB_ORDER_PAID")).isTrue();
        assertThat(consumer.supports("ORDER_PAID")).isFalse();
        assertThat(consumer.supports("STORE_ORDER_PAID")).isTrue();
        assertThat(consumer.supports("STORE_ORDER_CANCELLED")).isTrue();
        assertThat(consumer.eventTypes()).containsExactlyInAnyOrder("SUB_ORDER_PAID", "STORE_ORDER_PAID",
                "STORE_ORDER_CANCELLED");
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
        // 先付堂食当面收付清（M11 第 5 步）：同一事件受理对应的待付批次
        verify(local).reconcileStoreOrder("E", "SO", null);
        consumer.consume(storeOrderPaid("RETAIL"));
        verifyNoMoreInteractions(local);
    }

    /** 订单改造 V2：后付结帐建的门店订单取消，同样按门店订单号恢复结帐单（→ CANCELLED），只认餐饮的单 */
    @Test void storeOrderCancelledOnlyForFoodOrders() {
        var local = mock(DiningTransactionRecoveryServiceImpl.class);
        when(provider.getIfAvailable()).thenReturn(local);
        var food = storeOrderPaid("FOOD");
        food.setEventType("STORE_ORDER_CANCELLED");
        consumer.consume(food);
        verify(local).recoverPaid("E", "SO");
        // 先付堂食没付就关单：同一事件立刻作废对应批次（M11 第 3a 步），关单原因带过去分撤单与超时
        verify(local).reconcileStoreOrder("E", "SO", null);
        var retail = storeOrderPaid("RETAIL");
        retail.setEventType("STORE_ORDER_CANCELLED");
        consumer.consume(retail);
        verifyNoMoreInteractions(local);
    }

    /** 店员撤单的原因是店员自己填的，认不出来；零售的事件写明是「取消」，就不能当成超时 */
    @Test void staffCancelIsNotTakenForATimeout() {
        var local = mock(DiningTransactionRecoveryServiceImpl.class);
        when(provider.getIfAvailable()).thenReturn(local);
        var event = storeOrderPaid("FOOD");
        event.setEventType("STORE_ORDER_CANCELLED");
        event.setPayload(event.getPayload().replace("}", ",\"event\":\"CANCEL\",\"reason\":\"客人走了\"}"));
        consumer.consume(event);
        verify(local).reconcileStoreOrder("E", "SO", DiningOrderServiceImpl.STAFF_CANCEL_REASON);
        event.setPayload(event.getPayload().replace("CANCEL", "TIMEOUT").replace("客人走了", "PAY_TIMEOUT"));
        consumer.consume(event);
        verify(local).reconcileStoreOrder("E", "SO", "PAY_TIMEOUT");
    }

    @Test void remoteRecoveryIsLeftToPolling() {
        var remote = mock(DiningTransactionRecoveryService.class);
        when(provider.getIfAvailable()).thenReturn(remote);
        consumer.consume(paid());
        verifyNoInteractions(remote);
    }
}

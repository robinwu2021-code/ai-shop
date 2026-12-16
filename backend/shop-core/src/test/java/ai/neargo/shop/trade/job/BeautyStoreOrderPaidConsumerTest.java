package ai.neargo.shop.trade.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.trade.service.ManualServiceAdmissionService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** 订单改造 V4：门店订单已付事件只推进美业柜台单的收款，提交后通知、不落发件箱。 */
class BeautyStoreOrderPaidConsumerTest {
    @SuppressWarnings("unchecked")
    final ObjectProvider<ManualServiceAdmissionService> provider = mock(ObjectProvider.class);
    final ManualServiceAdmissionService admissions = mock(ManualServiceAdmissionService.class);
    final BeautyStoreOrderPaidConsumer consumer = new BeautyStoreOrderPaidConsumer(provider);

    static SysOutbox paid(String caller) {
        var event = new SysOutbox();
        event.setEventType("STORE_ORDER_PAID");
        event.setPayload("{\"storeOrderNo\":\"OS1\",\"payGroupNo\":\"OD1\",\"caller\":\"" + caller
                + "\",\"entityNo\":\"E\",\"storeNo\":\"S\",\"payAmount\":100,\"channel\":\"CASH\"}");
        return event;
    }

    @Test
    void afterCommitNotificationOnPaidAndRefundedOnly() {
        assertThat(consumer.afterCommitOnly()).isTrue();
        assertThat(consumer.eventTypes()).containsExactlyInAnyOrder("STORE_ORDER_PAID", "STORE_ORDER_REFUNDED");
        assertThat(consumer.supports("SUB_ORDER_PAID")).isFalse();
        assertThat(consumer.handlerId()).isEqualTo("beauty-store-order-paid");
    }

    @Test
    void onlyBeautyOrdersAreProgressed() {
        when(provider.getIfAvailable()).thenReturn(admissions);
        consumer.consume(paid("RETAIL"));
        verifyNoInteractions(admissions);
        consumer.consume(paid("BEAUTY"));
        verify(admissions).progressStoreOrder("OS1");
    }

    static SysOutbox refunded(String caller, boolean full) {
        var event = new SysOutbox();
        event.setEventType("STORE_ORDER_REFUNDED");
        event.setPayload("{\"storeOrderNo\":\"OS1\",\"caller\":\"" + caller + "\",\"refundNo\":\"RF1\",\"full\":" + full + "}");
        return event;
    }

    /** 订单领域 E4：退完才反转美业收款；只退一部分、别的来源的单都不动 */
    @Test
    void onlyFullyRefundedBeautyOrdersAreReversed() {
        when(provider.getIfAvailable()).thenReturn(admissions);
        consumer.consume(refunded("BEAUTY", false));
        consumer.consume(refunded("RETAIL", true));
        verifyNoInteractions(admissions);
        consumer.consume(refunded("BEAUTY", true));
        verify(admissions).reverseRefundedStoreOrder("OS1");
    }
}

package ai.neargo.shop.product.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ai.neargo.shop.spi.product.SaleRestrictionPort;
import ai.neargo.shop.spi.trade.OrderEvents;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 没付款就取消的单还回限量（TDD-限量与临时停售 AC5）；付清、退款都不还。 */
class SaleRestrictionOrderConsumerTest {

    private final SaleRestrictionPort restrictions = mock(SaleRestrictionPort.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final SaleRestrictionOrderConsumer consumer = new SaleRestrictionOrderConsumer(restrictions, json);

    @Test
    @DisplayName("★★ 只听取消事件，按门店订单号还")
    void releasesTheCancelledOrder() {
        assertThat(consumer.eventTypes()).containsExactly("STORE_ORDER_CANCELLED");
        assertThat(consumer.supports("STORE_ORDER_CANCELLED")).isTrue();
        assertThat(consumer.supports("STORE_ORDER_REFUNDED")).isFalse();
        var event = new OrderEvents.StoreOrderCancelled("SUB1", "SO1", "RETAIL", "E1", "S1", "CANCEL", "TIMEOUT");
        consumer.consume("STORE_ORDER_CANCELLED", json.writeValueAsString(event));
        verify(restrictions).release("SUB1");
    }
}

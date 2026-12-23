package ai.neargo.shop.food.service.support;

import ai.neargo.shop.event.PayloadOutboxConsumer;
import ai.neargo.shop.food.service.OrderExceptionService;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

/**
 * 门店订单退款落账（{@code STORE_ORDER_REFUNDED}）→ 不是餐饮退菜发起的，记一条异常给店员（§2.4）。
 *
 * <p>必达：丢了没有别处能补，所以走发件箱，失败会重投。只认餐饮的单。
 */
public class DirectRefundEventConsumer extends PayloadOutboxConsumer {
    static final String STORE_ORDER_REFUNDED = "STORE_ORDER_REFUNDED";

    private final ObjectProvider<OrderExceptionService> exceptions;
    private final ObjectMapper json;

    public DirectRefundEventConsumer(ObjectProvider<OrderExceptionService> exceptions, ObjectMapper json) {
        this.exceptions = exceptions;
        this.json = json;
    }

    @Override public String handlerId() { return "food-direct-refund"; }
    @Override public Set<String> eventTypes() { return Set.of(STORE_ORDER_REFUNDED); }
    @Override public boolean supports(String eventType) { return STORE_ORDER_REFUNDED.equals(eventType); }

    @Override
    protected void consume(String eventType, String body) {
        var payload = json.readTree(body);
        if (!DiningPaidEventConsumer.FOOD.equals(payload.path("caller").asString(null))) return;
        exceptions.getObject().recordRefund(payload.path("entityNo").asString(null),
                payload.path("storeNo").asString(null), payload.path("storeOrderNo").asString(null),
                payload.path("refundNo").asString(null), payload.path("refundedMinorTotal").asLong(),
                payload.path("currency").asString(null));
    }
}

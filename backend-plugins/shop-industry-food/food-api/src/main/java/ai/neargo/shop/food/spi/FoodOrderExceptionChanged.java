package ai.neargo.shop.food.spi;

import ai.neargo.shop.event.DomainEvent;

/** 点单异常要人处理（{@code action=OPENED}）或已处理（{@code HANDLED}）；门店通知按 action 找规则。 */
public record FoodOrderExceptionChanged(String entityNo, String storeNo, String exceptionNo, String kind,
        String batchNo, String checkNo, String tableNo, String action) implements DomainEvent {
    public static final String TYPE = "FOOD_ORDER_EXCEPTION";

    @Override public String aggregateType() { return "FOOD_ORDER_EXCEPTION"; }
    @Override public String aggregateId() { return exceptionNo; }
    @Override public String eventType() { return TYPE; }
}

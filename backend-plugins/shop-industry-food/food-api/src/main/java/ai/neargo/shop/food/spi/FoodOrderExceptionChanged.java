package ai.neargo.shop.food.spi;

import ai.neargo.shop.event.DomainEvent;

/** 点单异常要人处理（{@code action=OPENED}）或已处理（{@code HANDLED}）；门店通知按 action 找规则。
 * {@code round} 是重新打开过几次：同一条异常重新打开要再提醒，不能按编号去重掉。 */
public record FoodOrderExceptionChanged(String entityNo, String storeNo, String exceptionNo, String kind,
        String batchNo, String checkNo, String tableNo, String action, int round) implements DomainEvent {
    public static final String TYPE = "FOOD_ORDER_EXCEPTION";

    @Override public String aggregateType() { return "FOOD_ORDER_EXCEPTION"; }
    @Override public String aggregateId() { return exceptionNo; }
    @Override public String eventType() { return TYPE; }
}

package ai.neargo.shop.food.spi;

import ai.neargo.shop.event.DomainEvent;

/** 购物车变了（加、改、删行，清空），{@code version} 是改完的购物车版本；给同步推送让同桌的人刷新。 */
public record FoodCartChanged(String entityNo, String storeNo, String checkNo, String cartNo, String action,
        long version) implements DomainEvent {
    public static final String TYPE = "FOOD_CART_CHANGED";

    @Override public String aggregateType() { return "FOOD_CART"; }
    @Override public String aggregateId() { return cartNo; }
    @Override public String eventType() { return TYPE; }
}

package ai.neargo.shop.food.spi;

import ai.neargo.shop.event.DomainEvent;

/**
 * 购物车变了（加、改、删行，清空），{@code version} 是改完的购物车版本；给同步推送让同桌的人刷新。
 * {@code tableNo} 只有先付桌共用的车有值（它没有预点单，只能按桌推）；早先的事件没有这一栏，读进来是空。
 */
public record FoodCartChanged(String entityNo, String storeNo, String checkNo, String cartNo, String action,
        long version, String tableNo) implements DomainEvent {
    public static final String TYPE = "FOOD_CART_CHANGED";

    @Override public String aggregateType() { return "FOOD_CART"; }
    @Override public String aggregateId() { return cartNo; }
    @Override public String eventType() { return TYPE; }
}

package ai.neargo.shop.food.spi;

import ai.neargo.shop.event.DomainEvent;

/**
 * 顾客入桌会话变了：{@code JOINED}、{@code LEFT}、{@code REVOKED}、{@code REJECTED}（店员拒绝）、
 * {@code MOVED}（先付换桌，{@code tableNo} 是新桌，不带会话号）。给同步推送让同桌的人与 POS 刷新；
 * 没有预点单的会话按桌号归集。
 */
public record FoodSessionChanged(String entityNo, String storeNo, String checkNo, String tableNo,
        String sessionNo, String action) implements DomainEvent {
    public static final String TYPE = "FOOD_SESSION_CHANGED";

    @Override public String aggregateType() { return checkNo != null ? "FOOD_CHECK" : "FOOD_TABLE"; }
    @Override public String aggregateId() { return checkNo != null ? checkNo : tableNo; }
    @Override public String eventType() { return TYPE; }
}

package ai.neargo.shop.food.spi;

import ai.neargo.shop.event.DomainEvent;

/**
 * 沽清、限量设了或解除了（{@code action} 是 CREATE、CLEAR）；给同步推送让本店各端重新拉菜单。
 * 限量被订单卖完不发这一条：那一步在下单里。
 */
public record FoodSalesRestrictionChanged(String entityNo, String storeNo, String restrictionNo, String skuNo,
        String mode, String action, long version) implements DomainEvent {
    public static final String TYPE = "FOOD_SALES_RESTRICTION_CHANGED";

    @Override public String aggregateType() { return "FOOD_SALES_RESTRICTION"; }
    @Override public String aggregateId() { return restrictionNo; }
    @Override public String eventType() { return TYPE; }
}

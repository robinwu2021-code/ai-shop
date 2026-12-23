package ai.neargo.shop.food.spi;

import ai.neargo.shop.event.DomainEvent;

/**
 * 顾客在桌边叫人。{@code action} 是 SERVICE、URGE、BILL；门店通知按它找规则，文案能用 {@code {tableLabel}}。
 * 没有预点单的桌（先付、还没开单）{@code checkNo} 为空。
 */
public record FoodCustomerCalled(String entityNo, String storeNo, String checkNo, String tableNo, String sessionNo,
        String callNo, String batchNo, String note, String action) implements DomainEvent {
    public static final String TYPE = "CUSTOMER_CALL";

    @Override public String aggregateType() { return "FOOD_CALL"; }
    @Override public String aggregateId() { return callNo; }
    @Override public String eventType() { return TYPE; }
}

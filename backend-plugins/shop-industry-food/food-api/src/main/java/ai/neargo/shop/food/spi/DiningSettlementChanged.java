package ai.neargo.shop.food.spi;

import ai.neargo.shop.event.DomainEvent;

/**
 * 后付一桌结帐的状态变了：{@code STARTED}（门店订单建好，开始收款）、{@code CANCELLED}、{@code SETTLED}。
 * 只带编号，打印、通知、同步推送要内容按结帐单号查。与预点单事件同一个流键，保证同一桌按顺序；
 * 结帐单没有版本栏位，三个动作只会单向发生，动作本身就是先后。
 */
public record DiningSettlementChanged(String entityNo, String storeNo, String checkNo, String settlementNo,
        String storeOrderNo, String action) implements DomainEvent {
    public static final String TYPE = "DINING_SETTLEMENT_CHANGED";

    @Override public String aggregateType() { return "FOOD_CHECK"; }
    @Override public String aggregateId() { return checkNo; }
    @Override public String eventType() { return TYPE; }
}

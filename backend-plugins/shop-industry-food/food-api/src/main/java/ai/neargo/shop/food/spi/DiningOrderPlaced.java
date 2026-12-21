package ai.neargo.shop.food.spi;

import ai.neargo.shop.event.DomainEvent;

/**
 * 先付的批次在等付款或不再等了（TDD-餐饮先付堂食 §2.6）：{@code PLACED}（零售订单建好、待付）、
 * {@code CANCELLED}（撤单）、{@code EXPIRED}（超时作废）。先付没有预点单，同步推送按桌号刷新同桌的人；
 * 自提的批次 {@code tableNo} 为空。只带编号，要内容按批次号查。
 */
public record DiningOrderPlaced(String entityNo, String storeNo, String batchNo, String tableNo,
        String fulfillment, String storeOrderNo, String action) implements DomainEvent {
    public static final String TYPE = "DINING_ORDER_PLACED";

    @Override public String aggregateType() { return "FOOD_BATCH"; }
    @Override public String aggregateId() { return batchNo; }
    @Override public String eventType() { return TYPE; }
}

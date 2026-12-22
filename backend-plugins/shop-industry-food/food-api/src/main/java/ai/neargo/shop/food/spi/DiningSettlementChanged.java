package ai.neargo.shop.food.spi;

import ai.neargo.shop.event.DomainEvent;

/**
 * 结帐的状态变了：{@code STARTED}（开始收款）、{@code CANCELLED}、{@code SETTLED}。
 * 只带编号，打印、通知、同步推送要内容按结帐单号查。结帐单没有版本栏位，三个动作只会单向发生，动作本身就是先后。
 *
 * <p>后付一桌结帐挂预点单（{@code checkNo}），与预点单事件同一个流键，保证同一桌按顺序；
 * 先付堂食的结帐单没有预点单，带 {@code batchNo}，按批次分流（TDD-餐饮先付堂食 §2.6）。
 */
public record DiningSettlementChanged(String entityNo, String storeNo, String checkNo, String settlementNo,
        String storeOrderNo, String action, String batchNo) implements DomainEvent {
    public static final String TYPE = "DINING_SETTLEMENT_CHANGED";

    public DiningSettlementChanged(String entityNo, String storeNo, String checkNo, String settlementNo,
            String storeOrderNo, String action) {
        this(entityNo, storeNo, checkNo, settlementNo, storeOrderNo, action, null);
    }

    @Override public String aggregateType() { return checkNo == null ? "FOOD_BATCH" : "FOOD_CHECK"; }
    @Override public String aggregateId() { return checkNo == null ? batchNo : checkNo; }
    @Override public String eventType() { return TYPE; }
}

package ai.neargo.shop.food.spi;

import ai.neargo.shop.event.DomainEvent;
import java.util.List;

/**
 * 先付桌换了桌（没有预点单，后付换台走 {@code FOOD_CHECK_CHANGED}）。后厨据此打换台单，原桌与新桌的顾客、店员端刷新。
 * 与批次改桌在同一事务里发；换桌期间漏在原桌的单补移时再发一条，{@code transferNo} 另取。
 */
public record FoodPrepayTableMoved(String entityNo, String storeNo, String transferNo, List<String> batchNos,
        String fromTableNo, String toTableNo) implements DomainEvent {
    public static final String TYPE = "FOOD_PREPAY_TABLE_MOVED";

    public FoodPrepayTableMoved {
        batchNos = List.copyOf(batchNos);
    }

    @Override public String aggregateType() { return "FOOD_TABLE"; }
    @Override public String aggregateId() { return fromTableNo; }
    @Override public String eventType() { return TYPE; }
}

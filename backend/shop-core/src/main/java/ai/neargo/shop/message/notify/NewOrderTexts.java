package ai.neargo.shop.message.notify;

import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.spi.trade.SubOrderBuyerPort.Placement;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** 提醒店员「新订单」的文案：按履约方式说要做什么；台湾、香港、澳门用繁体，其余（含查不到市场）用简体。 */
public final class NewOrderTexts {
    private static final Set<String> TRADITIONAL_MARKETS = Set.of("TW", "HK", "MO");

    /** 提醒的标题与正文 */
    public record Text(String title, String body) {}

    private record Body(String simplified, String traditional) {}

    private static final Map<String, Body> BODIES = Map.of(
            Fulfillments.NEIGHBOR_PICKUP, new Body("有新的订单待备货，记得按时送到自提点", "有新的訂單待備貨，記得按時送到自取點"),
            Fulfillments.STORE_PICKUP, new Body("有新的自取单，请准备好等顾客来取", "有新的自取單，請準備好等顧客來取"),
            Fulfillments.MERCHANT_DELIVERY, new Body("有新的配送单，请准备好按时送达", "有新的外送單，請準備好準時送達"),
            Fulfillments.EXPRESS, new Body("有新的快递单，请尽快发货", "有新的宅配單，請盡快出貨"),
            Fulfillments.DINE_IN, new Body("有新的堂食单，请备餐", "有新的內用單，請備餐"),
            Fulfillments.STORE_VERIFY, new Body("有新的到店服务单，请留意顾客到店", "有新的到店服務單，請留意顧客到店"),
            Fulfillments.APPOINTMENT, new Body("有新的预约单，请按约定时间安排", "有新的預約單，請按約定時間安排"));
    /** 没有履约方式：门店收银，结帐时货已交付 */
    private static final Body SOLD = new Body("门店有一笔新的成交", "門市有一筆新的成交");
    private static final Body OTHER = new Body("有新的订单，请及时处理", "有新的訂單，請及時處理");

    private NewOrderTexts() {}

    public static Text of(Optional<Placement> placement, String market) {
        Body body = placement.map(p -> p.fulfillment() == null ? SOLD : BODIES.getOrDefault(p.fulfillment(), OTHER))
                .orElse(OTHER);
        return market != null && TRADITIONAL_MARKETS.contains(market)
                ? new Text("新訂單", body.traditional()) : new Text("新订单", body.simplified());
    }
}

package ai.neargo.shop.trade.order.projection;

import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.trade.order.StoreOrderValues.Admission;

/**
 * 门店订单的下单渠道 {@code order_channel}（建单时写定）：外部平台导入 → PLATFORM；门店收银、代客录入，
 * 或结帐即交付的（履约方式为空、堂食、预约），或店员代下的自取 → STORE；其余（顾客线上下单）→ ONLINE。
 * 发布脚本 42 的回填用同一规则；那时还没有店员代下的自取单，所以没写那一条。
 */
public final class StoreOrderChannel {

    public static final String STORE = "STORE";
    public static final String ONLINE = "ONLINE";
    public static final String PLATFORM = "PLATFORM";

    private StoreOrderChannel() {}

    public static String of(String admissionKind, String fulfillment) {
        return of(admissionKind, fulfillment, false);
    }

    /** @param staffPlaced 店员替顾客下的单；建单时由来源核对过，库里没有单独一列 */
    public static String of(String admissionKind, String fulfillment, boolean staffPlaced) {
        if (Admission.CHANNEL.equals(admissionKind)) return PLATFORM;
        if (Admission.STORE_SALE.equals(admissionKind) || Admission.MANUAL_OFFLINE.equals(admissionKind)) return STORE;
        if (fulfillment == null || Fulfillments.DINE_IN.equals(fulfillment)
                || Fulfillments.APPOINTMENT.equals(fulfillment)) return STORE;
        if (staffPlaced && Fulfillments.STORE_PICKUP.equals(fulfillment)) return STORE;
        return ONLINE;
    }
}

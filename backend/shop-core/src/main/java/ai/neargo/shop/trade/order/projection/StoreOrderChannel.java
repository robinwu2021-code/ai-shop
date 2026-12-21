package ai.neargo.shop.trade.order.projection;

import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.trade.order.StoreOrderValues.Admission;

/**
 * 门店订单的下单渠道 {@code order_channel}（建单时写定）：外部平台导入 → PLATFORM；门店收银、代客录入，
 * 或结帐即交付的（履约方式为空、堂食、预约）→ STORE；其余（顾客线上下单）→ ONLINE。发布脚本 42 的回填用同一规则。
 */
public final class StoreOrderChannel {

    public static final String STORE = "STORE";
    public static final String ONLINE = "ONLINE";
    public static final String PLATFORM = "PLATFORM";

    private StoreOrderChannel() {}

    public static String of(String admissionKind, String fulfillment) {
        if (Admission.CHANNEL.equals(admissionKind)) return PLATFORM;
        if (Admission.STORE_SALE.equals(admissionKind) || Admission.MANUAL_OFFLINE.equals(admissionKind)) return STORE;
        if (fulfillment == null || Fulfillments.DINE_IN.equals(fulfillment)
                || Fulfillments.APPOINTMENT.equals(fulfillment)) return STORE;
        return ONLINE;
    }
}

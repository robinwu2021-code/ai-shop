package ai.neargo.shop.trade.order.service.ship;

import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import java.util.List;

/** 发货读出口（小 port），便于 ShipHandler 纯逻辑单测。 */
public interface ShipmentReadStore {

    /** 订单（子单）；不存在返回 null。 */
    OrdSubOrder findOrder(String subOrderNo);

    /** 该订单的全部行。 */
    List<OrdItem> itemsOf(String subOrderNo);

    /** 这个（快递公司, 单号）是否已被<b>别的</b>快递订单用了。 */
    boolean waybillTaken(String carrier, String waybillNo, String subOrderNo);
}

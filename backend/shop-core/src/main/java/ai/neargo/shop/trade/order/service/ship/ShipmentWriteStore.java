package ai.neargo.shop.trade.order.service.ship;

import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.transition.Operator;
import java.util.List;

/** 发货写出口（小 port）。只写交易库；运单由物流消费发货事件登记。 */
public interface ShipmentWriteStore {

    /** 更新行的发货归属（shipment_no / shipped_qty）。 */
    void bindItems(List<OrdItem> items);

    /** 改单号：旧的那次发货作废，记一条流水。 */
    void corrected(OrderDispatch old, Operator operator, String reason);

    /** 订单上的快递公司与单号。 */
    void saveExpress(OrdSubOrder order, String carrier, String waybillNo);
}

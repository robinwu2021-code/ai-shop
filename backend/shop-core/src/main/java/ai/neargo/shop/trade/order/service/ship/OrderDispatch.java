package ai.neargo.shop.trade.order.service.ship;

import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import java.util.List;
import java.util.Objects;

/**
 * 订单当前这次快递发货，从订单与订单行推出来，不单独存表（TDD-快递发货改写运单 §1.1）。
 * 运输状态与签收在物流的运单上，这里没有。
 */
public record OrderDispatch(String shipmentNo, String subOrderNo, String storeNo, String carrier, String waybillNo) {

    /** @return 没发过货、或只有旧系统的单号（订单行没有发货编号）时返回 null */
    public static OrderDispatch of(OrdSubOrder order, List<OrdItem> items) {
        if (order.getExpressNo() == null || order.getExpressNo().isBlank()) {
            return null;
        }
        List<String> nos = items.stream().map(OrdItem::getShipmentNo).filter(Objects::nonNull).distinct().toList();
        return nos.size() != 1 ? null : new OrderDispatch(nos.getFirst(), order.getStoreOrderNo(), order.getStoreNo(),
                order.getExpressCompany(), order.getExpressNo());
    }
}

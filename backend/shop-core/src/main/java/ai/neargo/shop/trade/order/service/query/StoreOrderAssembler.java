package ai.neargo.shop.trade.order.service.query;

import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.service.ship.OrderDispatch;
import java.util.List;
import ai.neargo.shop.trade.order.contract.StoreOrderSummary;
import ai.neargo.shop.trade.order.contract.StoreOrderView;
import ai.neargo.shop.trade.service.OrderStatusView;

/** Only saved order/item/shipment facts enter this projection; no repricing or external tracking. */
public final class StoreOrderAssembler {
    private StoreOrderAssembler() {
    }

    public static StoreOrderView view(StoreOrderMaterial material) {
        var order = material.order();
        return new StoreOrderView(order.getStoreOrderNo(), order.getPayGroupNo(), order.getStoreNo(), status(material),
                nz(order.getPayAmount()), nz(order.getRefundedMinor()), nz(order.getVersion()),
                material.items().stream().map(line -> new StoreOrderView.Item(line.getGoodsNo(), line.getSkuNo(),
                        line.getTitle(), line.getCover(), line.getSpec(), nz(line.getPrice()),
                        line.getQty() == null ? 0 : line.getQty(), nz(line.getAmount()),
                        Boolean.TRUE.equals(line.getIsGift()), line.getShipmentNo())).toList(),
                shipments(material));
    }

    /** 契约里的发货状态只分「已发出」和「已收货」；运输进度看物流 */
    private static List<StoreOrderView.Shipment> shipments(StoreOrderMaterial material) {
        OrderDispatch dispatch = OrderDispatch.of(material.order(), material.items());
        return dispatch == null ? List.of() : List.of(new StoreOrderView.Shipment(dispatch.shipmentNo(),
                dispatch.storeNo(), dispatch.carrier(), dispatch.waybillNo(),
                OrdSubOrder.COMPLETED.equals(material.order().getStatus()) ? "RECEIVED" : "SHIPPED"));
    }

    public static StoreOrderSummary summary(StoreOrderMaterial material) {
        var order = material.order();
        var first = material.items().isEmpty() ? null : material.items().get(0);
        return new StoreOrderSummary(order.getStoreOrderNo(), order.getPayGroupNo(), order.getStoreNo(), status(material),
                nz(order.getPayAmount()), nz(order.getRefundedMinor()), nz(order.getVersion()), order.getFulfillment(),
                first == null ? null : first.getTitle(), first == null ? null : first.getCover(),
                material.items().stream().mapToInt(item -> item.getQty() == null ? 0 : item.getQty()).sum());
    }

    private static String status(StoreOrderMaterial material) {
        return OrderStatusView.toContract(material.order().getStatus(), material.payment().getStatus());
    }

    private static long nz(Long number) {
        return number == null ? 0L : number;
    }
}

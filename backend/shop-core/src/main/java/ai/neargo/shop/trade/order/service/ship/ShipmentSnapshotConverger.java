package ai.neargo.shop.trade.order.service.ship;

/** 收物流的运单快照：可信的签收让订单完成，其余状态交易侧不记（运输状态只在运单上）。 */
public interface ShipmentSnapshotConverger {

    /**
     * @param signedNodeAt 带时间的签收节点；没有（只有「已签收」这个状态）就不动订单
     * @param firstTraceAt 首条轨迹时间；早于发货说明是复用的旧单号
     */
    void converge(String subOrderNo, String shipmentNo, long version, String waybillNo, String status,
                  Long signedNodeAt, Long firstTraceAt, String source);
}

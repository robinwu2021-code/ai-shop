package ai.neargo.shop.trade.order.service.receipt;

/** 扫描器只找候选；每单经独立代理事务重新验证后完成，避免扫描事务半成功。 */
public interface OrderReceiptCompleter {

    /** 到期自动确认收货。@return 这次有没有完成 */
    boolean completeAuto(String subOrderNo, long now, int shippedDays, int signedDays);

    /** 物流签收后完成，在调用方的事务里。发货编号、单号对不上当前这次发货，或时间早于发货，都不算。 */
    boolean completeSigned(String subOrderNo, String shipmentNo, String waybillNo, long signedAt, long firstTraceAt,
                           String source);
}

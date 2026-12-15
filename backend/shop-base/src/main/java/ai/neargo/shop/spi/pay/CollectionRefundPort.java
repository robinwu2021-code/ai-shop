package ai.neargo.shop.spi.pay;

/**
 * 收款单（出码、付款链接）原路退款，在支付服务那边（订单改造 C8）。同一个 {@code outRefundNo} 重发回同一笔退款，可拿来回查。
 */
public interface CollectionRefundPort {

    /** {@code status}：SUCCEEDED 已退、FAILED 失败、PROCESSING 处理中（结果走事件或回查） */
    record Result(String refundNo, String status, Long succeededAt) { }

    Result refund(String storeNo, String operatorNo, String payOrderNo, long amountMinor, String reason,
                  String outRefundNo);
}

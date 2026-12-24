package ai.neargo.shop.spi.pay;

/**
 * 收款单（出码、付款链接）与线上付款的原路退款，在支付服务那边（订单改造 C8）。同一个 {@code outRefundNo} 重发回同一笔退款，可拿来回查。
 */
public interface CollectionRefundPort {

    /**
     * {@code status}：SUCCEEDED 已退、FAILED 失败、PROCESSING 处理中（结果走事件或回查）。
     * {@code failCode}：失败时渠道给的原因码；{@code pendingReason}：处理中的子原因，{@code MANUAL_CONFIRM} 待人工确认。
     */
    record Result(String refundNo, String status, Long succeededAt, String failCode, String pendingReason) {
        public Result(String refundNo, String status, Long succeededAt) {
            this(refundNo, status, succeededAt, null, null);
        }
    }

    Result refund(String storeNo, String operatorNo, String payOrderNo, long amountMinor, String reason,
                  String outRefundNo);

    /**
     * 线上付的那笔（支付单由核心建）原路退；幂等与结果同 {@link #refund}。
     *
     * @param industry 是不是行业单：行业单与零售单的支付单建在不同的业务类型名下
     */
    default Result refundOnline(boolean industry, String payOrderNo, long amountMinor, String outRefundNo,
                                String operatorNo, String reason) {
        throw new UnsupportedOperationException("online payment refund unavailable");
    }

    /** 关单后才到账的线上款原路退：支付单在 {@code bizType}（入账时记下的 near-pay 业务类型）名下；幂等与结果同 {@link #refund} */
    default Result refundLateOnline(String bizType, String payOrderNo, long amountMinor, String outRefundNo,
                                    String operatorNo, String reason) {
        throw new UnsupportedOperationException("online payment refund unavailable");
    }
}

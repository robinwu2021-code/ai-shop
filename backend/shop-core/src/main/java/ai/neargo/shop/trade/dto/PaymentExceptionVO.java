package ai.neargo.shop.trade.dto;

/**
 * 订单上的一笔多收付款（TDD-多收付款通知接收 §4.3）。只供显示，不算进订单金额、实收与可退。
 *
 * @param amountMinor 多收的这一笔，不是订单金额
 * @param reason      LATE 支付单关闭后才到账 / DUPLICATE 同一支付单又付成一笔
 * @param result      null 待处理 / RETURNED 已原路退回 / IGNORED 核对后不退
 * @param refundNo    支付侧退款单号，已退回才有
 * @param detectedAt  发现时间，毫秒
 * @param closedAt    处理完的时间，毫秒；待处理时为空
 */
public record PaymentExceptionVO(long amountMinor, String currency, String reason, String result, String refundNo,
                                 long detectedAt, Long closedAt) {
}

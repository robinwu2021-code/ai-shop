package ai.neargo.shop.trade.service;

import java.util.List;

/**
 * 门店订单统一退款（订单改造 C8，调用链 §4.4）：按原付款方式分流，混合付款按付款顺序倒序逐笔退，直到退满金额。
 * 一次退款 = 一个退款号（{@code SRX…}，由门店、订单与请求键算出）+ 退款义务表 {@code ord_refund_obligation} 里每笔一行；
 * 同一请求键重放回同一结果，不会多退。
 */
public interface StoreOrderRefundService {

    record Scope(String entityNo, String storeNo, String operatorNo, boolean cashRefund, boolean channelRefund) {
        public boolean allows(String kind) {
            return switch (kind) {
                case "CASH" -> cashRefund;
                case "CARD", "COLLECT" -> channelRefund;
                default -> false;
            };
        }
    }

    /** {@code amountMinor} 为空 = 退剩余可退全额 */
    record RefundCmd(String storeOrderNo, Long amountMinor, String reason, String requestKey) { }

    /**
     * 一笔的结果。{@code kind}：CASH 现金、CARD 终端刷卡、COLLECT 收款码 / 付款链接 / 线上。
     * {@code outcome}：CASH_TO_RETURN 请退现金；TERMINAL_REQUIRED 到终端执行；PROCESSING 原路退处理中；SUCCEEDED 已退；FAILED 失败。
     * {@code refundNo}：终端是退款尝试号，收款单是 near-pay 退款单号，现金是退款行的去重键。
     */
    record Leg(String kind, String payOrderNo, long amountMinor, String outcome, String refundNo, String failCode) { }

    record RefundResult(String refundNo, String storeOrderNo, long amountMinor, String currency, List<Leg> legs,
                        boolean replayed) { }

    RefundResult refund(Scope scope, RefundCmd cmd);

    /** 查退款进度：给 {@code refundNo} 查那一次，只给订单号查最近一次；在途的终端、原路退顺带回查 */
    RefundResult get(Scope scope, String storeOrderNo, String refundNo);
}

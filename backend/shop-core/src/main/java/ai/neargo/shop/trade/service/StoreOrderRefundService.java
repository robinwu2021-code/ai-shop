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

    /** 退这一行的几份 */
    record LineQty(Long orderItemId, Integer qty) { }

    /**
     * {@code amountMinor} 为空 = 退剩余可退全额。{@code lines} 给了就按行退，金额由后端算；不给就只退钱，不动份数。
     *
     * @param industry 行业侧发起（{@code IndustryOrderRefundPort}，自己管出品与库存）。门店退款入口的按行退只收到店服务的
     *     行业先付单（零售单按商品退走售后），同时给 {@code amountMinor} 时两者须一致；行业侧的不限这一类，{@code amountMinor} 不看
     */
    record RefundCmd(String storeOrderNo, Long amountMinor, String reason, String requestKey, List<LineQty> lines,
            boolean industry) {
        public RefundCmd {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }

        public RefundCmd(String storeOrderNo, Long amountMinor, String reason, String requestKey, List<LineQty> lines) {
            this(storeOrderNo, amountMinor, reason, requestKey, lines, false);
        }

        public RefundCmd(String storeOrderNo, Long amountMinor, String reason, String requestKey) {
            this(storeOrderNo, amountMinor, reason, requestKey, List.of());
        }
    }

    /** 退回路线：CASH 店员退现金、TERMINAL 到刷卡机退、ORIGINAL 系统原路退 */
    enum Route { CASH, TERMINAL, ORIGINAL }

    /** 下一步：退现金给客人、到刷卡机操作、等结果、等人工确认、没有了（已退或失败） */
    enum NextStep { RETURN_CASH, GO_TERMINAL, WAIT, MANUAL_CONFIRM, NONE }

    /**
     * 一笔的结果。{@code kind}：CASH 现金、CARD 终端刷卡、COLLECT 收款码 / 付款链接 / 线上；{@code paymentMethod} 是原来的付款方式。
     * {@code outcome}：CASH_TO_RETURN 请退现金；TERMINAL_REQUIRED 到终端执行；PROCESSING 处理中；SUCCEEDED 已退；FAILED 失败。
     * {@code refundNo}：终端是退款尝试号，收款单是 near-pay 退款单号，现金是退款行的去重键。
     * {@code failMessage}：失败原因，按请求语言给店员看的话。
     */
    record Leg(String kind, Route route, String paymentMethod, String payOrderNo, long amountMinor, String outcome,
               NextStep nextStep, String refundNo, String failCode, String failMessage) { }

    /** 预览的一笔：从哪笔收款退多少、走哪条路线 */
    record PlanLeg(String kind, Route route, String paymentMethod, String payOrderNo, long amountMinor) { }

    /** 一行还能退几份 */
    record RefundableLine(Long orderItemId, String title, String spec, int qty, int refundableQty) { }

    /**
     * {@code refundableMinor} 还能退多少（实收 − 已退 − 在途）；{@code legs} 是按所问金额或所问的行会怎么退；
     * {@code lines} 是能按行退的单各行还能退几份，不能按行退的单为空
     */
    record Preview(String storeOrderNo, String currency, long refundableMinor, List<PlanLeg> legs,
                   List<RefundableLine> lines) { }

    record RefundResult(String refundNo, String storeOrderNo, long amountMinor, String currency, List<Leg> legs,
                        boolean replayed) { }

    RefundResult refund(Scope scope, RefundCmd cmd);

    /** 退之前先看：还能退多少、这个金额或这几行会怎么退（都不给 = 全额）。只读，不占额度；不能退的订单可退为 0 */
    Preview preview(Scope scope, String storeOrderNo, Long amountMinor, List<LineQty> lines);

    default Preview preview(Scope scope, String storeOrderNo, Long amountMinor) {
        return preview(scope, storeOrderNo, amountMinor, List.of());
    }

    /** 行业侧按行退之前先看：这几行该退多少、会怎么退。只读，不占额度；超过剩余件数或剩余可退时报 {@code PAY_REFUND_EXCEEDS} */
    Preview previewLines(Scope scope, String storeOrderNo, List<LineQty> lines);

    /** 同 {@link #preview}，只知道支付单号时用；这笔收款不属于任何门店订单时 {@code storeOrderNo} 为空，照旧单独退 */
    Preview previewByPayment(Scope scope, String payOrderNo, Long amountMinor);

    /** 查退款进度：给 {@code refundNo} 查那一次，只给订单号查最近一次；在途的终端、原路退顺带回查 */
    RefundResult get(Scope scope, String storeOrderNo, String refundNo);

    /** 补偿：到时间还没结果的逐笔回查；返回查了几笔 */
    int reconcile(int limit);
}

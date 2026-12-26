package ai.neargo.shop.trade.service;

import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.job.RecoveryBatch;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import java.util.List;
import java.util.Locale;

/**
 * 门店订单统一退款（订单改造 C8，调用链 §4.4）：按原付款方式分流，混合付款按付款顺序倒序逐笔退，直到退满金额。
 * 一次退款 = 一个退款号（{@code SRX…}，由门店、订单与请求键算出）+ 退款义务表 {@code ord_refund_obligation} 里每笔一行；
 * 同一请求键重放回同一结果，不会多退。
 */
public interface StoreOrderRefundService {

    /** 退款分笔的种类：终端刷卡（{@link Leg#kind}），与付款方式、商品种类同字不同义 */
    String LEG_CARD = "CARD";

    /** @param externalRefund 能不能退店里自己收的转账、外接刷卡机、其他；没给就是不能 */
    record Scope(String entityNo, String storeNo, String operatorNo, boolean cashRefund, boolean channelRefund,
                 boolean storedValueRefund, boolean externalRefund) {
        public Scope(String entityNo, String storeNo, String operatorNo, boolean cashRefund, boolean channelRefund,
                     boolean storedValueRefund) {
            this(entityNo, storeNo, operatorNo, cashRefund, channelRefund, storedValueRefund, false);
        }

        public Scope(String entityNo, String storeNo, String operatorNo, boolean cashRefund, boolean channelRefund) {
            this(entityNo, storeNo, operatorNo, cashRefund, channelRefund, false);
        }

        public boolean allows(String kind) {
            return switch (kind) {
                case "CASH" -> cashRefund;
                case LEG_CARD, "COLLECT" -> channelRefund;
                case "STORED_VALUE" -> storedValueRefund;
                case "EXTERNAL" -> externalRefund;
                default -> false;
            };
        }
    }

    /** 退这一行的几份 */
    record LineQty(Long orderItemId, Integer qty) { }

    /**
     * {@code amountMinor} 为空 = 退剩余可退全额。{@code lines} 收零售门店单（柜台按商品退，TDD-柜台按商品退）与到店服务的行业单
     * （餐饮按菜退走 {@link #refundLines}）：给了就按行退，金额由后端算，同时给 {@code amountMinor} 时两者须一致，钱退成后记件数，
     * 零售的那几件随即归还库存；不给就只退钱，不记件数，库存要到整单退完才归还。
     */
    record RefundCmd(String storeOrderNo, Long amountMinor, String reason, String requestKey, List<LineQty> lines) {
        public RefundCmd {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }

        public RefundCmd(String storeOrderNo, Long amountMinor, String reason, String requestKey) {
            this(storeOrderNo, amountMinor, reason, requestKey, List.of());
        }
    }

    /** 退回路线：CASH 店员当面退、TERMINAL 到刷卡机退、ORIGINAL 系统原路退 */
    enum Route { CASH, TERMINAL, ORIGINAL }

    /** 下一步：当面退给客人、到刷卡机操作、等结果、等人工确认、没有了（已退或失败） */
    enum NextStep { RETURN_CASH, GO_TERMINAL, WAIT, MANUAL_CONFIRM, NONE }

    /**
     * 一笔的结果。{@code kind}：CASH 现金、CARD 终端刷卡、COLLECT 收款码 / 付款链接 / 线上、STORED_VALUE 储值余额（只能整笔退）、
     * EXTERNAL 店里自己收的转账、外接刷卡机、其他（店员按原方式当面退，不从钱箱拿）；
     * {@code paymentMethod} 是原来的付款方式，线下收的用对外的词（{@code OfflineReceiptCodes}）。
     * {@code outcome}：CASH_TO_RETURN 请店员退给顾客（现金与 EXTERNAL）；TERMINAL_REQUIRED 到终端执行；PROCESSING 处理中；SUCCEEDED 已退；FAILED 失败。
     * {@code refundNo}：终端是退款尝试号，收款单是 near-pay 退款单号，现金与 EXTERNAL 是退款行的去重键。
     * {@code failMessage}：失败原因，按请求语言给店员看的话。
     */
    record Leg(String kind, Route route, String paymentMethod, String payOrderNo, long amountMinor, String outcome,
               NextStep nextStep, String refundNo, String failCode, String failMessage) { }

    /** 预览的一笔：从哪笔收款退多少、走哪条路线 */
    record PlanLeg(String kind, Route route, String paymentMethod, String payOrderNo, long amountMinor) { }

    /** 一行还能退几份 */
    record RefundableLine(Long orderItemId, String title, String spec, int qty, int refundableQty, String goodsType) { }

    /**
     * {@code refundableMinor} 还能退多少（实收 − 已退 − 在途）；{@code legs} 是按所问金额或所问的行会怎么退；
     * {@code lines} 是能按行退的单各行还能退几份，不能按行退的单为空
     */
    record Preview(String storeOrderNo, String currency, long refundableMinor, List<PlanLeg> legs,
                   List<RefundableLine> lines) { }

    record RefundResult(String refundNo, String storeOrderNo, long amountMinor, String currency, List<Leg> legs,
                        boolean replayed) { }

    /** 一次退款里某笔收款的退款键：发给执行方的幂等键，刷卡的就是终端退款申请的 {@code idem_key}。算法不能改，在途的靠它认 */
    static String legKey(String refundNo, String sourceNo) {
        return "SRK" + IdempotencyScope.requestHash(refundNo, sourceNo).substring(0, 29).toUpperCase(Locale.ROOT);
    }

    RefundResult refund(Scope scope, RefundCmd cmd);

    /**
     * 行业侧批准后按行退（餐饮退菜）：金额由服务端按这几行的实付分摊算，{@code amountMinor} 不看；定计划时行上就记下已退件数与金额，
     * 和售后共用同一份余量。只给行业端口用，不对外：直接从接口按行退不会通知厨房。到店服务单照 {@link #refund} 的规则。
     */
    RefundResult refundLines(Scope scope, RefundCmd cmd);

    /** 退之前先看：还能退多少、这个金额或这几行会怎么退（都不给 = 全额）。只读，不占额度；不能退的订单可退为 0 */
    Preview preview(Scope scope, String storeOrderNo, Long amountMinor, List<LineQty> lines);

    default Preview preview(Scope scope, String storeOrderNo, Long amountMinor) {
        return preview(scope, storeOrderNo, amountMinor, List.of());
    }

    /** 按行退之前先看：这几行该退多少、会怎么退。只读，不占额度；超过剩余件数或剩余可退时报 {@code PAY_REFUND_EXCEEDS} */
    Preview previewLines(Scope scope, String storeOrderNo, List<LineQty> lines);

    /** 同 {@link #preview}，只知道支付单号时用；这笔收款不属于任何门店订单时 {@code storeOrderNo} 为空，照旧单独退 */
    Preview previewByPayment(Scope scope, String payOrderNo, Long amountMinor);

    /** 查退款进度：给 {@code refundNo} 查那一次，只给订单号查最近一次；在途的终端、原路退顺带回查 */
    RefundResult get(Scope scope, String storeOrderNo, String refundNo);

    /**
     * 售后决定要退的一笔钱：{@code refundNo} 由售后单号与第几次算出。
     *
     * @param cashierNo 在店里点退款的员工，当面收的现金由这个人退、进这个人的班次；没有店员在场时为空，现金不退
     */
    record AfterSaleRefund(String refundNo, String afterSaleNo, long amountMinor, String operatorNo,
                           String cashierNo) { }

    /**
     * 给售后定退款计划（TDD-售后退款走统一退款单 §2.5）：退哪几笔收款各退多少。调用方持有事务、已锁订单，
     * 要不要退、退多少由售后定过，这里不再看订单种类与店员权限。
     *
     * <p>用能自动原路退回去的收款；线上单当面收的现金，有店员在场（{@code cashierNo}）才退。柜台登记的现金与刷卡不替售后退。
     * 钱不够时不抛错，留一笔失败的记录：
     * 售后的决定不该因为退不了钱而撤回。
     */
    void planAfterSale(OrdSubOrder order, AfterSaleRefund refund);

    /** 执行定好的计划，在事务外调用；重复调用只做还没开始的 */
    void executePlanned(String storeOrderNo, String refundNo);

    /** 补偿：到时间还没结果的逐笔回查，并接着归还售后的库存与券；还没有结果的算待办，没查成的算失败 */
    RecoveryBatch.Tally reconcile(int limit);
}

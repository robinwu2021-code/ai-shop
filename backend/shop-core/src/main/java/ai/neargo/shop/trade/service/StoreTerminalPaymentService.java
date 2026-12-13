package ai.neargo.shop.trade.service;

import ai.neargo.shop.spi.settle.StoreTerminalPaymentPort;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort.Outcome;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort.PaidFacts;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort.RefundFacts;
import java.time.Instant;
import java.util.List;

/**
 * 门店销售单的指定终端收款（TDD-门店销售单指定终端收款）。
 *
 * <p>一次尝试 = 交易库 {@code ord_terminal_payment} 一行 = near-pay 一张只派给某台终端的支付单。
 * 一张子单同时只能有一笔占用（未决或待人工）；钱到账经 {@link StoreOrderSettlementService#attachCollection} 挂单，
 * 与收款码 / 付款链接同一条入账路径，所以付清、ORDER_PAID、自动开票都不另写。
 */
public interface StoreTerminalPaymentService {

    record Scope(String entityNo, String storeNo, String operatorNo) { }

    /**
     * {@code amountMinor} 为空 = 剩余应收；一期给了也必须等于剩余应收（J-4）。
     * {@code method}：{@code CARD}（缺省）/ {@code WALLET_QR}（06 号契约 §7.2）。
     */
    record CreateCmd(String idemKey, String terminalNo, Long amountMinor, String currency, String method) {
        public CreateCmd {
            if (method == null) method = StoreTerminalPaymentPort.CARD;
        }
        public CreateCmd(String idemKey, String terminalNo, Long amountMinor, String currency) {
            this(idemKey, terminalNo, amountMinor, currency, null);
        }
    }

    /**
     * 三端契约 §4.1；{@code method} 建尝试时的方式、{@code paymentMethod} 实际付款方式（付款成功后才有，§7.2）。{@code card / authCode / paidAt} 成功后才有（来自 near-pay 回查，回查还没返回时取结果推送）；
     * {@code refundedMinor} 终端发起的撤销 / 退款累计，没有为 0。
     */
    record AttemptView(String attemptNo, String orderNo, String subOrderNo, String payOrderNo, String terminalNo,
                       long amountMinor, String currency, String status, Instant expireAt, String failCode,
                       boolean replayed, CardView card, String authCode, Instant paidAt, long refundedMinor,
                       String method, String paymentMethod) {
        public AttemptView(String attemptNo, String orderNo, String subOrderNo, String payOrderNo, String terminalNo,
                           long amountMinor, String currency, String status, Instant expireAt, String failCode,
                           boolean replayed, CardView card, String authCode, Instant paidAt, long refundedMinor,
                           String method) {
            this(attemptNo, orderNo, subOrderNo, payOrderNo, terminalNo, amountMinor, currency, status, expireAt,
                    failCode, replayed, card, authCode, paidAt, refundedMinor, method, null);
        }
        public AttemptView(String attemptNo, String orderNo, String subOrderNo, String payOrderNo, String terminalNo,
                           long amountMinor, String currency, String status, Instant expireAt, String failCode,
                           boolean replayed, CardView card, String authCode, Instant paidAt, long refundedMinor) {
            this(attemptNo, orderNo, subOrderNo, payOrderNo, terminalNo, amountMinor, currency, status, expireAt,
                    failCode, replayed, card, authCode, paidAt, refundedMinor, StoreTerminalPaymentPort.CARD, null);
        }
    }

    /** {@code last4} 只有末四位；不给 BIN 与卡号 */
    record CardView(String brand, String last4, String entryMode) { }

    /** 发起；同 Idempotency-Key 重放返回原尝试 */
    AttemptView create(Scope scope, String orderNo, CreateCmd cmd);

    /** 本单全部尝试，新的在前 */
    List<AttemptView> list(Scope scope, String orderNo);

    /** 读一笔；{@code refresh} 时先向支付服务回查并应用（与推送同一入账路径） */
    AttemptView get(Scope scope, String orderNo, String attemptNo, boolean refresh);

    /** 撤回：置撤回中并请支付服务关单，确认关单后才放开这张子单；其实已付则入账并回 {@code STORE_ORDER_STATE_INVALID} */
    AttemptView cancel(Scope scope, String orderNo, String attemptNo);

    /** 按尝试号回查并应用（推送 / 补偿 / refresh 共用）；支付服务不可达时抛异常 */
    default Outcome apply(String attemptNo, String eventId) {
        return apply(attemptNo, eventId, null);
    }

    /** 同上；{@code pushed} 是 PAYMENT_SUCCEEDED 推送里的卡资料，回查没有时才用 */
    Outcome apply(String attemptNo, String eventId, PaidFacts pushed);

    /** near-pay {@code PAYMENT_CLOSED}：回查确认已关 / 过期才释放（同补偿任务）；已是终态的回 DUPLICATE */
    Outcome closed(String attemptNo, String eventId);

    /** near-pay {@code REFUND_SUCCEEDED}：回查确认后按退款单号幂等记退款、累加已退，退完置子单 REFUNDED */
    Outcome refunded(String attemptNo, String eventId, RefundFacts refund);

    /** 补偿：扫超过宽限期仍未决的尝试逐笔回查 */
    int reconcile(int limit);

    /** 子单是否有占用中的尝试（取消销售单前要挡） */
    boolean hasActive(String subOrderNo);
}

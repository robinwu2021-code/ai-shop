package ai.neargo.shop.spi.trade;

import ai.neargo.shop.job.RecoveryBatch.Tally;

/**
 * 门店销售单指定终端收款的结果入账（TDD-门店销售单指定终端收款 AC6–AC9）：支付结果推送与补偿任务经这里交给交易域。
 *
 * <p>交易域按尝试号回查支付服务原单、核对门店 / 币别 / 金额 / 子单后，经门店销售单的收款挂单入账；同一笔只入账一次。
 * 推送里的事实（卡资料、退款金额）<b>只作回查不全时的补充</b>，以回查为准（P3 刷卡三端契约 §3）。
 */
public interface StoreTerminalPaymentResultPort {

    /** 尝试号前缀（= near-pay outOrderNo 前缀）；推送的 outOrderNo 以它开头才走这里 */
    String ATTEMPT_PREFIX = "TPA";

    /**
     * 按尝试号回查并应用。支付服务不可达时抛异常（推送方据此重试）。
     *
     * @param eventId 推送的事件号；补偿任务传 null
     */
    default Outcome apply(String attemptNo, String eventId) {
        return apply(attemptNo, eventId, null);
    }

    /**
     * 同 {@link #apply(String, String)}，带上 {@code PAYMENT_SUCCEEDED} 推送里的卡资料（契约 §3.1）：
     * 回查已给出的字段以回查为准，回查没有的才取推送值并记来源 EVENT。
     */
    Outcome apply(String attemptNo, String eventId, PaidFacts pushed);

    /**
     * {@code PAYMENT_CLOSED}（契约 §3.2）：回查确认已关 / 过期未付才释放子单，与补偿任务同一结果。
     * 回查仍未关（推送早于支付服务的读）回 {@link Outcome#PENDING}。
     */
    default Outcome closed(String attemptNo, String eventId) {
        return apply(attemptNo, eventId, null);
    }

    /**
     * {@code REFUND_SUCCEEDED}（契约 §3.2）：回查确认原单已部分 / 全额退款后，按退款单号幂等记一笔退款流水、累加已退，
     * 全额退完把子单置 REFUNDED 并发 {@code SUB_ORDER_REFUNDED}。
     */
    Outcome refunded(String attemptNo, String eventId, RefundFacts refund);

    /** 扫描超过宽限期仍未决的尝试逐笔回查；还没有结果的算待办，没查成、没入成账的算失败 */
    Tally reconcile(int limit);

    /** {@code PAYMENT_SUCCEEDED} 推送里的 P3 字段（契约 §3.1），都可空 */
    record PaidFacts(String terminalNo, String authCode, String cardBrand, String cardLast4, String entryMode,
                     String channelTradeNo, Long paidAt, String paymentMethod, String payEntry) {
        /** 推送没带收款入口时（扫码篇 NP-4 之前的事件） */
        public PaidFacts(String terminalNo, String authCode, String cardBrand, String cardLast4, String entryMode,
                         String channelTradeNo, Long paidAt, String paymentMethod) {
            this(terminalNo, authCode, cardBrand, cardLast4, entryMode, channelTradeNo, paidAt, paymentMethod, null);
        }

        /** 推送没带实际付款方式时（06 号契约 §7.3 之前的事件） */
        public PaidFacts(String terminalNo, String authCode, String cardBrand, String cardLast4, String entryMode,
                         String channelTradeNo, Long paidAt) {
            this(terminalNo, authCode, cardBrand, cardLast4, entryMode, channelTradeNo, paidAt, null, null);
        }
    }

    /** {@code REFUND_SUCCEEDED} 推送（契约 §3.2）；{@code kind}：VOID 请款前撤销 / REFUND 请款后退款 */
    record RefundFacts(String payOrderNo, String refundNo, long refundMinor, long refundedMinorTotal, String currency,
                       String kind, Long refundedAt, String operator) { }

    enum Outcome {
        /** 本次入账（或本次确认了终态：过期、关单、退款） */
        APPLIED,
        /** 已入账过 */
        DUPLICATE,
        /** 回查还没跟上推送（仍未付、仍未关、仍未见退款），什么都没改；推送方稍后重试 */
        PENDING,
        /** 已付但核对不过，或到账时销售单已不收款，或退款金额对不上：不入账，待人工 */
        EXCEPTION,
        /** 不认识的尝试号 */
        IGNORED
    }
}

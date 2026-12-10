package ai.neargo.shop.spi.trade;

/**
 * 门店销售单指定终端收款的结果入账（TDD-门店销售单指定终端收款 AC6–AC9）：支付结果推送与补偿任务经这里交给交易域。
 *
 * <p>交易域按尝试号回查支付服务原单、核对门店 / 币别 / 金额 / 子单后，经门店销售单的收款挂单入账；同一笔只入账一次。
 */
public interface StoreTerminalPaymentResultPort {

    /** 尝试号前缀（= near-pay outOrderNo 前缀）；推送的 outOrderNo 以它开头才走这里 */
    String ATTEMPT_PREFIX = "TPA";

    /**
     * 按尝试号回查并应用。支付服务不可达时抛异常（推送方据此重试）。
     *
     * @param eventId 推送的事件号；补偿任务传 null
     */
    Outcome apply(String attemptNo, String eventId);

    /** 扫描超过宽限期仍未决的尝试逐笔回查；返回本次处理的笔数 */
    int reconcile(int limit);

    enum Outcome {
        /** 本次入账（或本次确认了终态：过期、关单） */
        APPLIED,
        /** 已入账过 */
        DUPLICATE,
        /** 仍未付，什么都没改 */
        PENDING,
        /** 已付但核对不过，或到账时销售单已不收款：不入账，待人工 */
        EXCEPTION,
        /** 不认识的尝试号 */
        IGNORED
    }
}

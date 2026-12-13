package ai.neargo.shop.trade.service;

import java.time.Instant;

/**
 * 门店销售单的终端退款申请（06 号契约 §6.1、§6.11，TDD-POS统一登录与角色权限 S-7）。
 *
 * <p>一次尝试 = 交易库 {@code ord_terminal_refund} 一行 = near-pay 一张预建退款单（outRefundNo = 尝试号）。
 * 本服务只核权限、预建、跟状态；钱退出去仍以 {@code REFUND_SUCCEEDED} 推送为准，经
 * {@link StoreTerminalPaymentService#refunded} 记退款流水。
 */
public interface StoreTerminalRefundService {

    /** {@code canRefund}：当前门店上是否有 {@code mch:pay:refund}；没有时要凭一次性店长授权单 */
    record Scope(String entityNo, String storeNo, String operatorNo, boolean canRefund) { }

    /** {@code kind}：AUTO / VOID / REFUND；{@code grantNo} 只在申请人自己没有退款权限时需要 */
    record CreateCmd(String idemKey, String payOrderNo, long amountMinor, String kind, String reason, String grantNo) { }

    /**
     * 契约 §6.1 的应答：{@code refundNo / requestNo / kind / needCard / expireAt} 预建成功后才有。
     * {@code status}：PREPARING、UNKNOWN（预建结果待查）、PREPARED、PROCESSING、SUCCEEDED、FAILED、EXPIRED。
     */
    record RefundView(String refundAttemptNo, String orderNo, String payOrderNo, String refundNo, String requestNo,
                      String kind, Boolean needCard, long amountMinor, String currency, String status,
                      Instant expireAt, String failCode, String operatorNo, String approverNo, boolean replayed) { }

    /** 申请并向 near-pay 预建；同 Idempotency-Key 重放返回原尝试（不再核销授权单） */
    RefundView create(Scope scope, String orderNo, CreateCmd cmd);

    /** 读一笔；{@code refresh} 时预建结果不明的重发预建（near-pay 按尝试号幂等），已预建的向 near-pay 回查 */
    RefundView get(Scope scope, String orderNo, String refundAttemptNo, boolean refresh);

    /** {@code REFUND_SUCCEEDED} 入账后按 near-pay 退款单号置 SUCCEEDED；不是本表的退款单什么也不做 */
    void succeeded(String refundNo);

    /** 补偿：预建结果不明的重发预建；过了执行时限的回查，查不到就置 EXPIRED */
    int reconcile(int limit);
}

package ai.neargo.shop.trade.service;

import ai.neargo.shop.job.RecoveryBatch;
import java.time.Instant;
import java.util.List;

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
     * 退回异常收款（{@link #returnException}）同一形状，{@code kind} 为 near-pay 判定的 VOID / REFUND。
     */
    record RefundView(String refundAttemptNo, String storeOrderNo, String payOrderNo, String refundNo, String requestNo,
                      String kind, Boolean needCard, long amountMinor, String currency, String status,
                      Instant expireAt, String failCode, String operatorNo, String approverNo, boolean replayed) { }

    /** 申请并向 near-pay 预建；同 Idempotency-Key 重放返回原尝试（不再核销授权单） */
    RefundView create(Scope scope, String storeOrderNo, CreateCmd cmd);

    /** 退回异常收款的请求：金额固定为实收全额，{@code grantNo} 同 {@link CreateCmd} */
    record ReturnCmd(String idemKey, String reason, String grantNo) { }

    /**
     * 退回异常收款（P3 review B5）：只认 {@code EXCEPTION} 且有实收的收款尝试，整笔、kind AUTO，复用本表与 near-pay 预建；
     * 行上 {@code kind_requested=RETURN}。退成功后收款尝试置 {@code RETURNED}、释放子单（见
     * {@link StoreTerminalPaymentService#refunded}）。权限、授权单核销、幂等同 {@link #create}；状态之后用 {@link #get} 跟。
     */
    RefundView returnException(Scope scope, String storeOrderNo, String paymentAttemptNo, ReturnCmd cmd);

    /**
     * 运营端异常收款列表的一行。{@code cardLast4} 只有末四位；{@code returnAttemptNo / returnStatus} 是最近一次退回申请。
     */
    record ExceptionCase(String attemptNo, String entityNo, String storeNo, String storeOrderNo,
                         String payOrderNo, String terminalNo, long paidMinor, String currency, String status,
                         String failCode, String cardBrand, String cardLast4, Instant paidAt, Instant settledAt,
                         String returnAttemptNo, String returnStatus) { }

    /** 运营端只读：{@code status} 为 EXCEPTION（待退回）或 RETURNED（已退回），最近的在前，最多 {@code limit} 条 */
    List<ExceptionCase> exceptions(String status, int limit);

    /** 读一笔；{@code refresh} 时预建结果不明的重发预建（near-pay 按尝试号幂等），已预建的向 near-pay 回查 */
    RefundView get(Scope scope, String storeOrderNo, String refundAttemptNo, boolean refresh);

    /**
     * {@code REFUND_SUCCEEDED} 入账后按 near-pay 退款单号置 SUCCEEDED。已判 FAILED 的也改（near-pay 判失败后渠道确认已退会改判再推），
     * fail_code 记 SUCCEEDED_AFTER_FAILURE；只有退回异常收款且同一笔已由另一笔退回退掉时不改，记 LATE_SUCCESS_NEEDS_REVIEW 交人工。
     * 不是本表的退款单什么也不做
     */
    void succeeded(String refundNo);

    /** 补偿：预建结果不明的重发预建；过了执行时限的回查，查不到就置 EXPIRED */
    RecoveryBatch.Tally reconcile(int limit);
}

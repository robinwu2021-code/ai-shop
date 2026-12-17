package ai.neargo.shop.spi.settle;

import java.time.Instant;
import java.util.Optional;

/**
 * 门店销售单的终端退款走 near-pay 退款预建（06 号契约 §6.11，TDD-POS统一登录与角色权限 S-7）。
 *
 * <p>ai-shop 核过权限或店长授权后预建：near-pay 直接记 APPROVED、只预占额度，由 P3 拿 refundNo 执行（刷原卡或撤销）。
 * 退款成功以 {@code REFUND_SUCCEEDED} 推送为准（与终端收款同一入账路径），本端口不管入账。
 */
public interface StoreTerminalRefundPort {

    /** {@code kind}：AUTO / VOID / REFUND；{@code outRefundNo} 是退款尝试号，near-pay 按它幂等 */
    record Prepare(String entityNo, String storeNo, String payOrderNo, long amountMinor, String kind, String reason,
                   String operatorNo, String approverNo, String outRefundNo) {
    }

    /** {@code kind} 是 near-pay 判定后的 VOID / REFUND；{@code requestNo} 等于 {@code refundNo} */
    record Prepared(String refundNo, String requestNo, String kind, boolean needCard, long amountMinor,
                    Instant expireAt) {
    }

    /**
     * near-pay 退款单状态：PREPARED / EXPIRED / PROCESSING / SUCCEEDED / FAILED / REJECTED。
     * {@code failCode}：失败时渠道给的原因码；{@code pendingReason}：处理中的子原因，{@code MANUAL_CONFIRM} 待人工确认。
     */
    record Status(String refundNo, String status, String failCode, String pendingReason) {
        public Status(String refundNo, String status) {
            this(refundNo, status, null, null);
        }
    }

    /**
     * 预建。near-pay 明确拒绝抛 {@code BizException}（已登记的码原样：PAY_ORDER_STATE、PAY_REFUND_EXCEEDS、
     * PAY_APP_REFUND_LIMIT、CONFLICT、BAD_REQUEST）；调用失败、超时抛其他运行时异常，调用方按结果不明处理，
     * 用同一 {@code outRefundNo} 重试。
     */
    Prepared prepare(Prepare cmd);

    /**
     * 查 near-pay 退款单状态（{@code /internal/pay/v1/refunds/query}）。查不到回 empty，补偿任务过了执行时限按 EXPIRED
     * 收尾，之后到的 REFUND_SUCCEEDED 仍会改成 SUCCEEDED（已判 FAILED 的不改，记日志交人工）；调用失败抛异常，调用方不改本地状态。默认实现回 empty（替身用）。
     */
    default Optional<Status> query(String entityNo, String refundNo, String outRefundNo) {
        return Optional.empty();
    }
}

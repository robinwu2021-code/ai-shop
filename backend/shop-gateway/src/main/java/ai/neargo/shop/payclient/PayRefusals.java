package ai.neargo.shop.payclient;

import ai.neargo.shop.common.ErrorCode;
import java.util.List;
import java.util.Map;

/**
 * near-pay 的退款拒绝原因 → ai-shop 错误码（一处翻译，B 端收款单退款与终端预建退款共用）。near-pay 用 ai-shop 发布的
 * shop-base 固定版本，不加错误码，原因放在 {@code PAY_ORDER_STATE} 的参数里：渠道预判（扫码篇 NP-10）与退款准入
 * （扫码篇 M6b，near-pay {@code RefundPolicy} 的原因常量）。认不得的参数原样留 {@code PAY_ORDER_STATE}。
 */
public final class PayRefusals {

    static final Map<String, ErrorCode> REASONS = Map.of(
            "PARTIAL_BEFORE_CAPTURE", ErrorCode.PAY_REFUND_BEFORE_CAPTURE,
            "CAPTURE_IN_PROGRESS", ErrorCode.PAY_REFUND_CAPTURE_IN_PROGRESS,
            "ACCOUNT_DISABLED", ErrorCode.PAY_REFUND_ACCOUNT_DISABLED,
            "REFUND_NOT_SUPPORTED", ErrorCode.PAY_REFUND_NOT_SUPPORTED,
            "FULL_ONLY", ErrorCode.PAY_REFUND_FULL_ONLY,
            "REFUND_WINDOW", ErrorCode.PAY_REFUND_WINDOW_PASSED,
            "REFUND_COUNT", ErrorCode.PAY_REFUND_COUNT_EXHAUSTED,
            "REFUND_INTERVAL", ErrorCode.PAY_REFUND_TOO_SOON);

    private PayRefusals() {
    }

    /** {@code PAY_ORDER_STATE[原因]} 且原因认得 → 对应错误码；否则原样 */
    public static ErrorCode of(ErrorCode code, List<?> args) {
        if (code != ErrorCode.PAY_ORDER_STATE || args == null || args.isEmpty()) return code;
        return REASONS.getOrDefault(String.valueOf(args.getFirst()), code);
    }
}

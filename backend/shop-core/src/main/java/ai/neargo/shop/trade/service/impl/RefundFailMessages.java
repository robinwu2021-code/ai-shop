package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Messages;
import java.util.Arrays;
import java.util.Map;

/**
 * 退款失败原因 → 给店员看的话（按请求语言）。认得的渠道原因码（LINE Pay，near-pay 记成 {@code REFUND:渠道码}）和本系统错误码各有说法；
 * 其余统一说退款失败，原因码另外带给前端排查用。
 */
final class RefundFailMessages {

    private static final Map<String, String> CHANNEL = Map.of(
            "REFUND:1163", "msg.refund_fail.window_passed",
            "REFUND:1164", "msg.refund_fail.exceeds",
            "REFUND:1150", "msg.refund_fail.original_not_found",
            "REFUND:1115", "msg.refund_fail.promotion_full_only",
            "REFUND:2042", "msg.refund_fail.deposit_short",
            // 错误码文案带金额参数，这里没有
            "PAY_REFUND_EXCEEDS", "msg.refund_fail.exceeds",
            ErrorCode.AFTERSALE_CASH_RETURN_REQUIRED.name(), ErrorCode.AFTERSALE_CASH_RETURN_REQUIRED.msgKey());

    private RefundFailMessages() {
    }

    static String of(String code) {
        String key = CHANNEL.get(code == null ? "" : code);
        if (key == null) {
            key = Arrays.stream(ErrorCode.values()).filter(e -> e.name().equals(code) && code.startsWith("PAY_REFUND_"))
                    .map(ErrorCode::msgKey).findFirst().orElse("msg.refund_fail.other");
        }
        return Messages.get(key);
    }
}

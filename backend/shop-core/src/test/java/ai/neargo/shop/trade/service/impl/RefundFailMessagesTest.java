package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 没有 Spring 时 {@code Messages} 回词条名，正好看映射对不对 */
class RefundFailMessagesTest {

    @Test
    void channelCodesAndOwnCodesHaveTheirOwnWordsAndTheRestIsGeneric() {
        assertThat(RefundFailMessages.of("REFUND:1163")).isEqualTo("msg.refund_fail.window_passed");
        assertThat(RefundFailMessages.of("REFUND:1115")).isEqualTo("msg.refund_fail.promotion_full_only");
        assertThat(RefundFailMessages.of("PAY_REFUND_EXCEEDS")).isEqualTo("msg.refund_fail.exceeds");
        assertThat(RefundFailMessages.of("PAY_REFUND_FULL_ONLY")).isEqualTo("err.pay.refund_full_only");
        assertThat(RefundFailMessages.of("AFTERSALE_CASH_RETURN_REQUIRED"))
                .isEqualTo("err.trade.aftersale_cash_return_required");
        assertThat(RefundFailMessages.of("REFUND:9999")).isEqualTo("msg.refund_fail.other");
        assertThat(RefundFailMessages.of(null)).isEqualTo("msg.refund_fail.other");
    }
}

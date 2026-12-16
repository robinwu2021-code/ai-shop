package ai.neargo.shop.payclient;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.ErrorCode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** AS-14（扫码篇 M6b）：near-pay 退款拒绝原因在一处翻成 ai-shop 错误码 */
class PayRefusalsTest {

    @Test
    void refusalReasonsBecomeTheirOwnCodes() {
        assertThat(PayRefusals.of(ErrorCode.PAY_ORDER_STATE, List.of("ACCOUNT_DISABLED")))
                .isEqualTo(ErrorCode.PAY_REFUND_ACCOUNT_DISABLED);
        assertThat(PayRefusals.of(ErrorCode.PAY_ORDER_STATE, List.of("REFUND_NOT_SUPPORTED")))
                .isEqualTo(ErrorCode.PAY_REFUND_NOT_SUPPORTED);
        assertThat(PayRefusals.of(ErrorCode.PAY_ORDER_STATE, List.of("FULL_ONLY"))).isEqualTo(ErrorCode.PAY_REFUND_FULL_ONLY);
        assertThat(PayRefusals.of(ErrorCode.PAY_ORDER_STATE, List.of("REFUND_WINDOW")))
                .isEqualTo(ErrorCode.PAY_REFUND_WINDOW_PASSED);
        assertThat(PayRefusals.of(ErrorCode.PAY_ORDER_STATE, List.of("REFUND_COUNT")))
                .isEqualTo(ErrorCode.PAY_REFUND_COUNT_EXHAUSTED);
        assertThat(PayRefusals.of(ErrorCode.PAY_ORDER_STATE, List.of("REFUND_INTERVAL"))).isEqualTo(ErrorCode.PAY_REFUND_TOO_SOON);
        assertThat(PayRefusals.of(ErrorCode.PAY_ORDER_STATE, List.of("PARTIAL_BEFORE_CAPTURE")))
                .isEqualTo(ErrorCode.PAY_REFUND_BEFORE_CAPTURE);
    }

    @Test
    void otherStatesAndCodesStayAsTheyAre() {
        assertThat(PayRefusals.of(ErrorCode.PAY_ORDER_STATE, List.of("CREATED"))).isEqualTo(ErrorCode.PAY_ORDER_STATE);
        assertThat(PayRefusals.of(ErrorCode.PAY_ORDER_STATE, List.of("TERMINAL_ORDER"))).isEqualTo(ErrorCode.PAY_ORDER_STATE);
        assertThat(PayRefusals.of(ErrorCode.PAY_ORDER_STATE, null)).isEqualTo(ErrorCode.PAY_ORDER_STATE);
        assertThat(PayRefusals.of(ErrorCode.PAY_REFUND_EXCEEDS, List.of("FULL_ONLY"))).isEqualTo(ErrorCode.PAY_REFUND_EXCEEDS);
    }
}

package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.trade.api.biz.BizHoldController.Claim;
import ai.neargo.shop.trade.api.biz.BizStoreOrderQuoteController.QuoteBody;
import ai.neargo.shop.trade.api.biz.BizStoreOrderQuoteController.QuoteLineBody;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 试算请求的行从哪来：端上送 {@code lines}，或给认领到的 {@code hold}，二选一。 */
class BizStoreOrderQuoteBodyTest {
    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();
    private static final List<QuoteLineBody> LINES = List.of(new QuoteLineBody("SKU", "SKU-A", 1, null, null, null, null));
    private static final Claim HOLD = new Claim("H1", "0123456789abcdef");

    private static boolean valid(List<QuoteLineBody> lines, Claim hold) {
        return VALIDATOR.validate(new QuoteBody("C-1", "TWD", lines, null, null, null, null, hold)).isEmpty();
    }

    @Test
    void takesExactlyOneOfLinesAndHold() {
        assertThat(valid(LINES, null)).isTrue();
        assertThat(valid(null, HOLD)).isTrue();
        assertThat(valid(LINES, HOLD)).isFalse();
        assertThat(valid(null, null)).isFalse();
        assertThat(valid(List.of(), null)).isFalse();
        assertThat(valid(null, new Claim("H1", "short"))).isFalse();
    }
}

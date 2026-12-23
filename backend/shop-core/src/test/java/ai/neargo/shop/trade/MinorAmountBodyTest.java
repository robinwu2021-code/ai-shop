package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.trade.api.biz.BizOfflineRecordController.CorrectBody;
import ai.neargo.shop.trade.api.biz.BizOfflineRecordController.RecordBody;
import ai.neargo.shop.trade.api.biz.BizStoreOrderController.LineBody;
import ai.neargo.shop.trade.api.biz.BizStoreOrderQuoteController.OrderLineBody;
import ai.neargo.shop.trade.api.biz.BizStoreOrderQuoteController.QuoteBody;
import ai.neargo.shop.trade.api.biz.BizStoreOrderQuoteController.QuoteLineBody;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** 金额字段从 JSON 读进来的规矩：可不送的字段不送就是空，必送的不送就拒绝，送了就只收整数。 */
class MinorAmountBodyTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    private static QuoteLineBody quoteLine(String kind, String price) {
        return JSON.readValue("""
                {"clientOrderNo":"C-1","currency":"TWD","lines":[{"kind":"%s"%s,"quantity":2%s}]}"""
                .formatted(kind, "SKU".equals(kind) ? ",\"skuNo\":\"SKU-A\"" : "", price), QuoteBody.class)
                .lines().getFirst();
    }

    @Test
    void quoteLineWithoutUnitPriceMeansStorePrice() {
        var line = quoteLine("SKU", "");
        assertThat(line.unitPriceMinor()).isNull();
        assertThat(VALIDATOR.validate(line)).isEmpty();
    }

    @Test
    void customQuoteLineStillNeedsUnitPrice() {
        assertThat(VALIDATOR.validate(quoteLine("CUSTOM", ""))).isNotEmpty();
    }

    @Test
    void quoteLineKeepsTheIntegerSent() {
        assertThat(quoteLine("SKU", ",\"unitPriceMinor\":0").unitPriceMinor()).isZero();
        assertThat(quoteLine("SKU", ",\"unitPriceMinor\":48000").unitPriceMinor()).isEqualTo(48_000L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "480.5", "480.0", "\"480\"", "\"\"", "true"})
    void quoteLineRejectsAnythingButAnInteger(String value) {
        assertThatThrownBy(() -> quoteLine("SKU", ",\"unitPriceMinor\":" + value)).isInstanceOf(RuntimeException.class);
    }

    static Stream<Arguments> requiredAmounts() {
        return Stream.of(
                Arguments.of(RecordBody.class, "amountMinor", "\"currency\":\"TWD\",\"method\":\"CASH\""),
                Arguments.of(CorrectBody.class, "amountMinor",
                        "\"currency\":\"TWD\",\"method\":\"CASH\",\"reason\":\"r\",\"expectedVersion\":1"),
                Arguments.of(LineBody.class, "unitPriceMinor", "\"kind\":\"SKU\",\"skuNo\":\"A\",\"quantity\":1"),
                Arguments.of(OrderLineBody.class, "unitPriceMinor", "\"kind\":\"SKU\",\"skuNo\":\"A\",\"quantity\":1"));
    }

    @ParameterizedTest
    @MethodSource("requiredAmounts")
    void requiredAmountCannotBeOmittedOrLoose(Class<?> type, String field, String rest) {
        assertThat((Object) JSON.readValue("{" + rest + ",\"" + field + "\":100}", type)).isNotNull();
        assertThatThrownBy(() -> JSON.readValue("{" + rest + "}", type)).isInstanceOf(RuntimeException.class);
        for (String bad : new String[] {"null", "100.5", "\"100\""}) {
            assertThatThrownBy(() -> JSON.readValue("{" + rest + ",\"" + field + "\":" + bad + "}", type))
                    .as(field + "=" + bad).isInstanceOf(RuntimeException.class);
        }
    }
}

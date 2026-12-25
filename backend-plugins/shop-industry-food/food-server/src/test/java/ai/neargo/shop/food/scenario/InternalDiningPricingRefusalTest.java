package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.InternalFailureAdvice;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.food.server.api.InternalDiningPricingController;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 独立部署时报价被拒的原因：带上错误码名，商城那边才还原得出来（{@code RemoteDiningPricingRefusalTest}） */
class InternalDiningPricingRefusalTest {
    @ParameterizedTest
    @CsvSource({"MEMBER_ACCOUNT_REQUIRED,404", "NOT_FOUND,404", "CONFLICT,409", "BAD_REQUEST,400",
            "PRICING_OWNER_UNSUPPORTED,503"})
    void refusalsCarryTheirName(ErrorCode code, int status) {
        var rule = InternalDiningPricingController.class.getAnnotation(InternalFailureStatus.class);
        assertThat(InternalFailureAdvice.status(rule, code)).isEqualTo(status);
        assertThat(rule.coded()).isTrue();
    }
}

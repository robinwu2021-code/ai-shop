package ai.neargo.shop.promotion.cost;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.promotion.cost.BrandPromotionCostModels.GenerateStatement;
import ai.neargo.shop.promotion.cost.BrandPromotionCostModels.SaveRule;
import jakarta.validation.Validation;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class BrandPromotionCostInputTest {
    @Test void fundingRatioMustBeConservedAndStatementCurrencyIsAnIsoCode() {
        try(var factory=Validation.buildDefaultValidatorFactory()) {
            var validator=factory.getValidator();
            assertThat(validator.validate(new SaveRule("rule",3300,6700))).isEmpty();
            assertThat(validator.validate(new SaveRule("rule",3300,6600))).isNotEmpty();
            var paid=Instant.now().minusSeconds(60);
            assertThat(validator.validate(new GenerateStatement(null,paid))).as("不传按主体市场").isEmpty();
            assertThat(validator.validate(new GenerateStatement("CNY",paid))).isEmpty();
            assertThat(validator.validate(new GenerateStatement("cny",paid))).isNotEmpty();
        }
    }
}

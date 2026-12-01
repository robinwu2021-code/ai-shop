package ai.neargo.shop.product.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** 量纲规格值的数量解析（从旧规格库服务搬来，行为不变）。 */
class SpecDimRulesTest {

    @Test
    void parses_within_the_unit_family_and_refuses_other_families() {
        assertThat(SpecDimRules.parseQuantity("750g", "g")).isEqualByComparingTo("750");
        assertThat(SpecDimRules.parseQuantity("1.5kg", "g")).isEqualByComparingTo("1500");
        assertThat(SpecDimRules.parseQuantity("2斤", "g")).isEqualByComparingTo("1000");
        assertThat(SpecDimRules.parseQuantity("750ml", "g")).isNull();
        assertThat(SpecDimRules.parseQuantity("5mm", "cm")).isEqualByComparingTo(new BigDecimal("0.5"));
        assertThat(SpecDimRules.parseQuantity("3人", "人")).isEqualByComparingTo("3");
        assertThat(SpecDimRules.parseQuantity("大份", "g")).isNull();
    }
}

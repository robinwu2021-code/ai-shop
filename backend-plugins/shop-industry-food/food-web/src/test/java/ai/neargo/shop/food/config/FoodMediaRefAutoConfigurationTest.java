package ai.neargo.shop.food.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 餐饮的图片引用列由餐饮声明，句柄与表实际所在库一致（菜品图随商品行，由商品模块声明）。 */
class FoodMediaRefAutoConfigurationTest {
    @Test
    void declaresRevisionImagesOnTheIndustryHandle() {
        var refs = new FoodMediaRefAutoConfiguration().foodMediaRefDeclaration().refs();
        assertThat(refs.stream().map(r -> r.module() + ":" + r.table() + "." + r.column() + "#" + r.keyColumn()))
                .containsExactly("industry:ind_config_revision.definition_snapshot#policy_version_no");
    }
}

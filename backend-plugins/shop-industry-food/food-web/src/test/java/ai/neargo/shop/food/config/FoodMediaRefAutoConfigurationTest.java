package ai.neargo.shop.food.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 餐饮的图片引用列由餐饮声明，句柄与表实际所在库一致（菜品：交易；配置发布修订：行业）。 */
class FoodMediaRefAutoConfigurationTest {
    @Test
    void declaresDishAndRevisionImagesOnTheirOwnHandles() {
        var refs = new FoodMediaRefAutoConfiguration().foodMediaRefDeclaration().refs();
        assertThat(refs.stream().map(r -> r.module() + ":" + r.table() + "." + r.column() + "#" + r.keyColumn()))
                .containsExactly("trade:fnb_dish.presentation#goods_no",
                        "industry:fnb_config_revision.definition_snapshot#revision_no");
    }
}

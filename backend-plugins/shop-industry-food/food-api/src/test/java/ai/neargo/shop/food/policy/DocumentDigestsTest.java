package ai.neargo.shop.food.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** 这些摘要已落库，用来比对快照与原料事实。期望值取自改用公共组件之前的实现，不能跟着代码改。 */
class DocumentDigestsTest {
    @Test
    void publicationHashStaysTheSame() {
        assertThat(PublicationDocuments.hash(new ObjectMapper(),
                "{\"b\":[1.50,\"加料\",\"\"],\"a\":{\"z\":null,\"y\":true},\"数量\":2}"))
                .isEqualTo("ddb282a435f2a825f5e2bab59b0a98aee119a0129fcd4c60816aba23a6f94603");
    }

    @Test
    void optionIdentityStaysTheSameAndTreatsAbsentPartsAsEmpty() {
        assertThat(RecipePublicationDocuments.optionIdentity("E1", "G1", "O1", "SPEC", "大杯", null))
                .isEqualTo("dd7ef71dc5f66808ca14d2e1ba8c3c927f5ecbe0f99db70f8a20bebe1fe386e1");
        assertThat(RecipePublicationDocuments.optionIdentity("E1", "G1", "O1", "MODIFIER", null, "MOD1"))
                .isEqualTo("cba4171124dff82d6c4606f3c0653b49edc10739272dd4f5da44eda1d7984b75");
    }

    @Test
    void materialHashStaysTheSameAndRefusesIncompleteIdentity() {
        assertThat(FoodMaterialFacts.hash("ITEM1", "E1", "牛腩（切块）", "KG", 1))
                .isEqualTo("f8d1456286fb6eaef9ed0c2d5bce64a52b9a00f7bf33d7e6e480ee4b5c92e4a9");
        assertThatThrownBy(() -> FoodMaterialFacts.hash("ITEM1", "E1", null, "KG", 1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

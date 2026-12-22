package ai.neargo.shop.food.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.CartBundleChoiceInput;
import ai.neargo.shop.food.dto.CartSelectionInput;
import ai.neargo.shop.food.dto.OrderLineInput;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.List;

class CartInputPolicyTest {
    @Test
    void strictJsonRejectsSpoofedIdentityAndNumericStringsWhilePreservingExactQuantity() {
        var json = new ObjectMapper();
        String valid =
                "{\"sourceLineRef\":\"L\",\"menuNo\":\"M\",\"menuItemNo\":\"I\","
                        + "\"menuRevisionNo\":\"R\",\"goodsNo\":\"G\",\"skuNo\":\"S\",\"qty\":2,"
                        + "\"selections\":[],\"bundleChoices\":[]}";
        assertThat(CartInputPolicy.line(json.readValue(valid, OrderLineInput.class)).qty())
                .isEqualByComparingTo("2");
        for (String input :
                List.of(
                        valid.replace("\"qty\":2", "\"qty\":\"2\""),
                        valid.replace("\"skuNo\":\"S\"", "\"skuNo\":12"),
                        valid.replace("{", "{\"entityNo\":\"OTHER\","))) {
            assertThatThrownBy(
                            () -> CartInputPolicy.line(json.readValue(input, OrderLineInput.class)))
                    .isInstanceOf(RuntimeException.class);
        }
        assertThat(
                        CartInputPolicy.line(
                                        json.readValue(
                                                valid.replace("\"qty\":2", "\"qty\":1.5"),
                                                OrderLineInput.class))
                                .qty())
                .isEqualByComparingTo("1.5");
        assertThat(new CartAccess("SESSION", "private-secret", "BUYER").toString())
                .doesNotContain("private-secret");
    }

    @Test
    void noteIsTrimmedBoundedAndAbsentFromOldPayloads() {
        var json = new ObjectMapper();
        assertThat(json.writeValueAsString(noted("  "))).doesNotContain("note");
        assertThat(CartInputPolicy.line(noted(" 少辣 ")).note()).isEqualTo("少辣");
        assertThat(CartInputPolicy.line(noted("字".repeat(100))).note()).hasSize(100);
        for (String bad : List.of("字".repeat(101), "少辣\n不要葱"))
            assertThatThrownBy(() -> CartInputPolicy.line(noted(bad))).isInstanceOf(RuntimeException.class);
    }

    private static OrderLineInput noted(String note) {
        return new OrderLineInput("L", "M", "I", "R", "G", "S", BigDecimal.ONE, null, null, List.of(), List.of(),
                note);
    }

    @Test
    void duplicateSelectionsAndChoiceIdsCannotInflateOrBypassConstraints() {
        var selection = new CartSelectionInput("GROUP", "SPEC_VALUE", "VALUE", BigDecimal.ONE, 0L);
        var choice = new CartBundleChoiceInput("CHOICE", BigDecimal.ONE);
        for (var line :
                List.of(
                        line(List.of(selection, selection), List.of()),
                        line(List.of(), List.of(choice, choice)))) {
            assertThatThrownBy(() -> CartInputPolicy.line(line))
                    .isInstanceOf(RuntimeException.class);
        }
    }

    private OrderLineInput line(
            List<CartSelectionInput> selections, List<CartBundleChoiceInput> choices) {
        return new OrderLineInput(
                "L", "M", "I", "R", "G", "S", BigDecimal.ONE, null, null, selections, choices);
    }
}

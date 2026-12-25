package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.food.dto.BundleChoiceInput;
import ai.neargo.shop.food.dto.BundleConfigVO;
import ai.neargo.shop.food.dto.CartBundleChoiceInput;
import ai.neargo.shop.food.dto.CartSelectionInput;
import ai.neargo.shop.food.dto.CatalogBundleSkuVO;
import ai.neargo.shop.food.dto.CatalogDependencyVO;
import ai.neargo.shop.food.dto.CatalogMenuVO;
import ai.neargo.shop.food.dto.CatalogModifierVO;
import ai.neargo.shop.food.dto.CatalogSpecValueVO;
import ai.neargo.shop.food.dto.OrderLineInput;
import ai.neargo.shop.food.policy.OrderLineDisplay;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** 厨房单与帐单行上的选项名称（TDD-餐饮菜单选项与备注）。 */
class OrderLineDisplayTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void optionNamesComeFromTheMenuFrozenWithTheOrder() {
        var spec = new CatalogDependencyVO("R1", "OPTION_GROUP", "GROUP", 1L, "h", null, null, null, null,
                List.of(new CatalogSpecValueVO("LESS", "DIM", "少冰", "冰度", "TEXT", "OPTION", 0L, 0L)));
        var modifier = new CatalogDependencyVO("R2", "MODIFIER", "PEARL", 1L, "h", null,
                new CatalogModifierVO("PEARL", 0L, "PUBLISHED", "加珍珠", "ADDON", "PS", null), null, null, List.of());
        var bundle = new CatalogDependencyVO("R3", "BUNDLE", "SKU", 1L, "h", null, null,
                new BundleConfigVO("SKU", 0, "PUBLISHED", new BundleConfigVO.Data(0, null, List.of(), List.of(
                        new BundleChoiceInput("C1", "BG", "COLA", BigDecimal.ONE, "INCLUDED", BigDecimal.ZERO,
                                BigDecimal.ZERO, BigDecimal.ONE, 0)))), null, List.of(),
                List.of(new CatalogBundleSkuVO("COLA", "G2", "可乐", "大杯", 300L, "CNY", true, false)));
        var line = new OrderLineInput("L", "M", "I", "R", "G", "SKU", BigDecimal.ONE, null, null,
                List.of(new CartSelectionInput("GROUP", "SPEC_VALUE", "LESS", BigDecimal.ONE, 1L),
                        new CartSelectionInput("GROUP", "MODIFIER", "PEARL", new BigDecimal("2.0"), 1L)),
                List.of(new CartBundleChoiceInput("C1", BigDecimal.ONE)), "不要吸管");
        var menu = new CatalogMenuVO("M", "R", 1L, "菜单", 0, null, List.of(spec, modifier, bundle));

        var display = OrderLineDisplay.read(JSON, OrderLineDisplay.write(JSON, line, List.of(menu), "赶时间"));

        assertThat(display.optionText()).isEqualTo("少冰、加珍珠 ×2、可乐 大杯");
        assertThat(display.note()).isEqualTo("不要吸管");
        assertThat(display.orderNote()).isEqualTo("赶时间");
        assertThat(display.tasteText()).as("口味与加料，不含套餐的菜").isEqualTo("少冰、加珍珠 ×2");
        assertThat(display.bundle()).containsExactly(
                new OrderLineDisplay.BundleDish("COLA", "可乐 大杯", BigDecimal.ONE));
    }

    /** 两处选了同一样合成一项，个数按一份几个算；有一样对不上名字就整份不存。 */
    @Test
    void bundleDishesAreFrozenBySkuWithTheirCountPerSet() {
        var bundle = new CatalogDependencyVO("R3", "BUNDLE", "SKU", 1L, "h", null, null,
                new BundleConfigVO("SKU", 0, "PUBLISHED", new BundleConfigVO.Data(0, null, List.of(), List.of(
                        choice("C1", "WING", "3"), choice("C2", "TEA", "1"), choice("C3", "TEA", "1"),
                        choice("C4", "GONE", "1")))), null, List.of(),
                List.of(new CatalogBundleSkuVO("WING", "G2", "鸡翅", null, 300L, "CNY", true, false),
                        new CatalogBundleSkuVO("TEA", "G3", "红茶", null, 300L, "CNY", true, false)));
        var menu = new CatalogMenuVO("M", "R", 1L, "菜单", 0, null, List.of(bundle));
        var display = OrderLineDisplay.read(JSON,
                OrderLineDisplay.write(JSON, bundled("C1", "C2", "C3"), List.of(menu), null));
        assertThat(display.bundle()).extracting(OrderLineDisplay.BundleDish::text).containsExactly("鸡翅 ×3", "红茶 ×2");
        assertThat(OrderLineDisplay.write(JSON, bundled("C1", "C4"), List.of(menu), null)).doesNotContain("\"bundle\"");
        assertThat(OrderLineDisplay.write(JSON, bundled(), List.of(menu), null)).doesNotContain("\"bundle\"");
    }

    private static BundleChoiceInput choice(String no, String sku, String units) {
        return new BundleChoiceInput(no, "BG", sku, new BigDecimal(units), "INCLUDED", BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ONE, 0);
    }

    private static OrderLineInput bundled(String... choices) {
        return new OrderLineInput("L", "M", "I", "R", "G", "SKU", BigDecimal.ONE, null, null, List.of(),
                java.util.Arrays.stream(choices).map(no -> new CartBundleChoiceInput(no, BigDecimal.ONE)).toList());
    }

    @Test
    void oldSnapshotsWithoutNamesReadAsEmpty() {
        var old = OrderLineDisplay.read(JSON, "{\"skuNo\":\"SKU\",\"selections\":[]}");
        assertThat(old.optionText()).isEmpty();
        assertThat(old.note()).isNull();
        assertThat(old.bundle()).isEmpty();
        assertThat(OrderLineDisplay.read(JSON, null).options()).isEmpty();
    }
}

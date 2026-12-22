package ai.neargo.shop.food.policy;

import ai.neargo.shop.food.dto.CatalogDependencyVO;
import ai.neargo.shop.food.dto.CatalogMenuVO;
import ai.neargo.shop.food.dto.OrderLineInput;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 菜品行的显示快照（{@code fnb_order_line.display_snapshot}）：下单输入，加上当时的选项名称与整单备注。
 * 名称在下单时定下来，之后改菜单不影响已下的单；旧单没有这些内容，读出来是空的。
 */
public record OrderLineDisplay(List<String> options, String note, String orderNote) {
    private static final OrderLineDisplay EMPTY = new OrderLineDisplay(List.of(), null, null);

    public static String write(ObjectMapper json, OrderLineInput line, List<CatalogMenuVO> menus, String orderNote) {
        ObjectNode node = json.valueToTree(line);
        var options = options(line, menus);
        if (!options.isEmpty()) node.set("options", json.valueToTree(options));
        if (orderNote != null) node.put("orderNote", orderNote);
        return json.writeValueAsString(node);
    }

    public static OrderLineDisplay read(ObjectMapper json, String snapshot) {
        if (snapshot == null || snapshot.isBlank()) return EMPTY;
        var node = json.readTree(snapshot);
        var options = new ArrayList<String>();
        node.path("options").forEach(option -> options.add(option.asString()));
        return new OrderLineDisplay(List.copyOf(options), node.path("note").asString(null),
                node.path("orderNote").asString(null));
    }

    /** 选项印在一行里的写法；没有选项为空串。 */
    public String optionText() {
        return String.join("、", options);
    }

    /** 口味、加料按顾客选的先后，套餐的菜在后；份数不是 1 的带上份数。 */
    private static List<String> options(OrderLineInput line, List<CatalogMenuVO> menus) {
        var dependencies = menus.stream().filter(menu -> line.menuNo().equals(menu.menuNo()))
                .flatMap(menu -> menu.dependencies().stream()).toList();
        var result = new ArrayList<String>();
        for (var picked : line.selections()) {
            String name = "SPEC_VALUE".equals(picked.sourceKind())
                    ? find(dependencies, "OPTION_GROUP", picked.groupNo(), d -> d.specValues().stream()
                            .filter(value -> picked.sourceNo().equals(value.valueNo())).map(value -> value.label()))
                    : find(dependencies, "MODIFIER", picked.sourceNo(), d -> Stream.of(d.modifier().name()));
            result.add(named(name == null ? picked.sourceNo() : name, picked.qty()));
        }
        for (var picked : line.bundleChoices()) {
            String name = find(dependencies, "BUNDLE", line.skuNo(), d -> bundleName(d, picked.choiceNo()));
            result.add(named(name == null ? picked.choiceNo() : name, picked.qty()));
        }
        return result;
    }

    private static String find(List<CatalogDependencyVO> all, String kind, String no,
            Function<CatalogDependencyVO, Stream<String>> name) {
        return all.stream().filter(d -> kind.equals(d.configKind()) && no.equals(d.configNo())).flatMap(name)
                .findFirst().orElse(null);
    }

    private static Stream<String> bundleName(CatalogDependencyVO bundle, String choiceNo) {
        if (bundle.bundleSkus() == null) return Stream.empty();
        return bundle.bundle().data().choices().stream().filter(choice -> choiceNo.equals(choice.choiceNo()))
                .flatMap(choice -> bundle.bundleSkus().stream().filter(sku -> choice.skuNo().equals(sku.skuNo())))
                .filter(sku -> sku.title() != null)
                .map(sku -> sku.spec() == null || sku.spec().isBlank() ? sku.title() : sku.title() + " " + sku.spec());
    }

    private static String named(String name, BigDecimal qty) {
        return qty.compareTo(BigDecimal.ONE) == 0 ? name : name + " ×" + qty.stripTrailingZeros().toPlainString();
    }
}

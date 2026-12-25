package ai.neargo.shop.food.policy;

import ai.neargo.shop.food.dto.CatalogDependencyVO;
import ai.neargo.shop.food.dto.CatalogMenuVO;
import ai.neargo.shop.food.dto.OrderLineInput;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 菜品行的显示快照（{@code fnb_order_line.display_snapshot}）：下单输入，加上当时的选项名称与整单备注。
 * 名称在下单时定下来，之后改菜单不影响已下的单；旧单没有这些内容，读出来是空的。
 *
 * @param tastes {@code options} 里的口味与加料，不含套餐的菜
 * @param bundle 一份套餐有哪几样；不是套餐、旧单、外卖平台单为空
 */
public record OrderLineDisplay(List<String> options, String note, String orderNote, List<String> tastes,
        List<BundleDish> bundle) {
    private static final OrderLineDisplay EMPTY = new OrderLineDisplay(List.of(), null, null, List.of(), List.of());

    /** @param qty 一份套餐里有几个 */
    public record BundleDish(String skuNo, String name, BigDecimal qty) {
        public String text() {
            return named(name, qty);
        }
    }

    public static String write(ObjectMapper json, OrderLineInput line, List<CatalogMenuVO> menus, String orderNote) {
        ObjectNode node = json.valueToTree(line);
        var options = options(line, menus);
        if (!options.isEmpty()) node.set("options", json.valueToTree(options));
        if (orderNote != null) node.put("orderNote", orderNote);
        var bundle = bundle(line, menus);
        if (!bundle.isEmpty()) node.set("bundle", json.valueToTree(bundle));
        return json.writeValueAsString(node);
    }

    public static OrderLineDisplay read(ObjectMapper json, String snapshot) {
        if (snapshot == null || snapshot.isBlank()) return EMPTY;
        var node = json.readTree(snapshot);
        var options = new ArrayList<String>();
        node.path("options").forEach(option -> options.add(option.asString()));
        var bundle = new ArrayList<BundleDish>();
        node.path("bundle").forEach(dish -> bundle.add(new BundleDish(dish.path("skuNo").asString(),
                dish.path("name").asString(), dish.path("qty").decimalValue())));
        // options 里口味、加料在前，个数与下单输入的 selections 相同
        return new OrderLineDisplay(List.copyOf(options), node.path("note").asString(null),
                node.path("orderNote").asString(null),
                options.stream().limit(node.path("selections").size()).toList(), List.copyOf(bundle));
    }

    /** 选项印在一行里的写法；没有选项为空串。 */
    public String optionText() {
        return String.join("、", options);
    }

    /** 口味与加料印在一行里的写法；没有为空串。 */
    public String tasteText() {
        return String.join("、", tastes);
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

    /** 套餐的菜按规格号存名字；有一样对不上名字就整份不存，免得少写一样。 */
    private static List<BundleDish> bundle(OrderLineInput line, List<CatalogMenuVO> menus) {
        var dependency = menus.stream().filter(menu -> line.menuNo().equals(menu.menuNo()))
                .flatMap(menu -> menu.dependencies().stream())
                .filter(d -> "BUNDLE".equals(d.configKind()) && line.skuNo().equals(d.configNo())).findFirst().orElse(null);
        if (dependency == null) return List.of();
        var result = new LinkedHashMap<String, BundleDish>();
        for (var picked : line.bundleChoices()) {
            var choice = dependency.bundle().data().choices().stream()
                    .filter(c -> picked.choiceNo().equals(c.choiceNo())).findFirst().orElse(null);
            String name = bundleName(dependency, picked.choiceNo()).findFirst().orElse(null);
            if (choice == null || name == null) return List.of();
            result.merge(choice.skuNo(), new BundleDish(choice.skuNo(), name,
                    picked.qty().multiply(choice.unitsPerPick())),
                    (x, y) -> new BundleDish(x.skuNo(), x.name(), x.qty().add(y.qty())));
        }
        return List.copyOf(result.values());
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

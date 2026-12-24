package ai.neargo.shop.food.policy;

import ai.neargo.shop.food.dto.CatalogDependencyVO;
import ai.neargo.shop.food.dto.OptionGroupConfigVO;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 先付单不收加料与套餐时（开关 {@code shop.food.prepay-composition-enabled} 关着），菜单只留能付得了的。
 * 依赖的版本与哈希不动，报价核对照旧；配置里的加料条目仍在，只是没有选项指向它。
 */
public final class PrepayCatalog {
    private PrepayCatalog() {
    }

    /** 选项组去掉加料，只留规格口味；别的依赖原样返回。 */
    public static CatalogDependencyVO withoutModifiers(CatalogDependencyVO source) {
        var group = source.optionGroup();
        if (group == null || group.data().items().stream().noneMatch(PrepayCatalog::modifier)) return source;
        var data = group.data();
        var kept = new OptionGroupConfigVO(group.configNo(), group.kind(), group.revision(), group.status(),
                new OptionGroupConfigVO.Data(data.name(), data.minQty(), data.maxQty(), data.publishedRevisionNo(),
                        data.selectionRules(), data.items().stream().filter(item -> !modifier(item)).toList()));
        return new CatalogDependencyVO(source.revisionNo(), source.configKind(), source.configNo(),
                source.revision(), source.contentHash(), kept, source.modifier(), source.bundle(), source.recipe(),
                source.specValues(), source.bundleSkus());
    }

    /** 菜上还挂着的选项组：去掉加料后变空、又不必选的不挂了；必选却凑不够份数的返回 null，整道菜不出现。 */
    public static List<String> groups(List<String> numbers, List<CatalogDependencyVO> original) {
        var groups = original.stream().filter(d -> d.optionGroup() != null)
                .collect(Collectors.toMap(CatalogDependencyVO::configNo,
                        CatalogDependencyVO::optionGroup));
        for (var number : numbers) if (!satisfiable(groups, number)) return null;
        return numbers.stream().filter(number -> groups.get(number).data().items().isEmpty()
                || groups.get(number).data().items().stream().anyMatch(item -> !modifier(item))).toList();
    }

    private static boolean satisfiable(Map<String, OptionGroupConfigVO> groups, String number) {
        var data = groups.get(number).data();
        if (data.minQty() == null || data.minQty().signum() <= 0
                || data.items().stream().noneMatch(PrepayCatalog::modifier)) return true;
        var most = BigDecimal.ZERO;
        for (var item : data.items()) {
            if (modifier(item)) continue;
            if (item.maxQty() == null) return true;
            most = most.add(item.maxQty());
        }
        return most.compareTo(data.minQty()) >= 0;
    }

    private static boolean modifier(OptionGroupConfigVO.Item item) {
        return "MODIFIER".equals(item.sourceKind());
    }
}

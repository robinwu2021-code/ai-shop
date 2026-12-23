package ai.neargo.shop.food.policy;

import ai.neargo.shop.food.dto.CatalogDependencyVO;
import ai.neargo.shop.food.dto.DiningPriceFacts.Payload;
import java.util.Collection;
import java.util.Objects;
import java.util.stream.Collectors;

/** 送厨被拒时给人看的菜名：主菜写菜名，加料写「菜名（加料名）」，不给内部编号。 */
public final class DishNames {
    private DishNames() {}

    /** 用到这些规格的菜，按点单顺序，不重复；一道都对不上时为空串 */
    public static String of(Payload payload, Collection<String> skuNos) {
        return payload.units().stream().filter(unit -> skuNos.contains(unit.skuNo()))
                .map(unit -> of(payload, unit.sourceLineNo(), unit.skuNo())).distinct()
                .collect(Collectors.joining(", "));
    }

    public static String of(Payload payload, String sourceLineNo, String skuNo) {
        var line = payload.cart().lines().stream().filter(row -> sourceLineNo.equals(row.sourceLineRef()))
                .findFirst().orElse(null);
        if (line == null) return "";
        String dish = payload.composition().items().stream()
                .filter(item -> line.menuNo().equals(item.menuNo()) && line.menuItemNo().equals(item.menuItemNo()))
                .map(item -> item.title()).filter(Objects::nonNull).findFirst().orElse("");
        if (skuNo.equals(line.skuNo()) || payload.composition().menus() == null) return dish;
        return payload.composition().menus().stream().filter(menu -> line.menuNo().equals(menu.menuNo()))
                .flatMap(menu -> menu.dependencies().stream())
                .map(part -> partName(part, skuNo)).filter(Objects::nonNull).findFirst()
                .map(part -> dish + "（" + part + "）").orElse(dish);
    }

    private static String partName(CatalogDependencyVO part, String skuNo) {
        if (part.modifier() != null && skuNo.equals(part.modifier().salesSkuNo())) return part.modifier().name();
        if (part.bundleSkus() == null) return null;
        return part.bundleSkus().stream().filter(sku -> skuNo.equals(sku.skuNo())).map(sku -> sku.title())
                .filter(Objects::nonNull).findFirst().orElse(null);
    }
}

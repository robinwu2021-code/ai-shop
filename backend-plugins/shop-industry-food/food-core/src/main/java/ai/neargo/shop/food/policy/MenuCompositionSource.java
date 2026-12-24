package ai.neargo.shop.food.policy;

import java.util.Set;
import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import ai.neargo.shop.spi.product.industry.StoreMenuPort;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.MenuCategoryInput;
import ai.neargo.shop.food.dto.MenuCompositionVO;
import ai.neargo.shop.food.dto.MenuItemInput;
import ai.neargo.shop.food.dto.MenuSkuPriceInput;
import ai.neargo.shop.food.dto.MenuSkuRecipeInput;
import ai.neargo.shop.spi.inventory.MaterialCatalogFacts;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort.GoodsFact;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Only the locked working definition is replaceable; external product facts are loaded before that
 * transaction.
 */
public final class MenuCompositionSource {
    private final StoreMenuPort menus;
    private final GoodsCatalogQueryPort goods;
    private final OptionSpecPort options;

    public MenuCompositionSource(StoreMenuPort menus, GoodsCatalogQueryPort goods, OptionSpecPort options) {
        this.menus = menus;
        this.goods = goods;
        this.options = options;
    }

    /** Old callers retain legacy identity reads; live currency-aware commands pass their own session. */
    public CatalogCurrencySession legacySession(String entity, String store) {
        return CatalogCurrencySession.legacy(goods, entity, store);
    }

    public Map<String, GoodsFact> facts(String entity, String store, MenuCompositionVO definition) {
        return facts(entity, store, definition, legacySession(entity, store));
    }

    public Map<String, GoodsFact> facts(String entity, String store, MenuCompositionVO definition,
            CatalogCurrencySession currency) {
        var result = new HashMap<String, GoodsFact>();
        for (var number :
                definition.categories().stream()
                        .flatMap(c -> c.items().stream())
                        .map(MenuItemInput::goodsNo)
                        .distinct()
                        .sorted()
                        .toList()) {
            var fact = currency.goods(number);
            if (fact == null
                    || !entity.equals(fact.entityNo())
                    || !store.equals(fact.storeNo())
                    || !number.equals(fact.goodsNo())
                    || fact.version() < 0
                    || fact.skus() == null
                    || fact.skus().isEmpty()
                    || fact.skus().size() > 1000) throw invalidAuthority();
            var seen = new HashSet<String>();
            for (var sku : fact.skus()) {
                if (sku == null
                        || !MaterialCatalogFacts.validKey(sku.skuNo(), 32)
                        || sku.version() < 0
                        || !seen.add(sku.skuNo())) throw invalidAuthority();
            }
            result.put(number, fact);
        }
        for (var category : definition.categories())
            for (var item : category.items()) {
                var prices = MenuPricePolicy.normalizeForCurrency(item.skuPrices(), currency.currency());
                if (prices != null)
                    for (var price : prices) {
                        var sku = currency.sku(price.skuNo());
                        if (sku == null
                                || !entity.equals(sku.entityNo())
                                || !store.equals(sku.storeNo())
                                || !price.skuNo().equals(sku.skuNo())) throw invalidAuthority();
                    }
            }
        return result;
    }

    /** Only structural interpretation is allowed during an owning publication transaction. */
    public MenuCompositionVO readStructure(MenuDrafts.Menu menu) {
        return read(menu, null);
    }

    public MenuCompositionVO read(MenuDrafts.Menu menu, String currency) {
        var output = menus.categories(menu.entityNo(), menu.menuNo()).stream()
                .map(category -> new MenuCategoryInput(category.categoryNo(), category.name(), category.sortNo(),
                        category.items().stream().map(item -> input(item,
                                menu.priceCurrencies().getOrDefault(item.itemNo(), Map.of()))).toList()))
                .toList();
        try {
            return currency == null ? MenuCompositionDefinitions.normalizeStructure(new MenuCompositionVO(output))
                    : MenuCompositionDefinitions.normalizeForCurrency(new MenuCompositionVO(output), currency);
        } catch (RuntimeException invalid) {
            throw new IllegalStateException("Invalid stored menu composition", invalid);
        }
    }

    private static MenuItemInput input(StoreMenuPort.Item item, Map<String, String> currencies) {
        var selected = item.skus().stream().filter(StoreMenuPort.Sku::selected).toList();
        return new MenuItemInput(item.itemNo(), item.goodsNo(), item.sortNo(), item.enabled(), item.skuScope(),
                selected.stream().map(StoreMenuPort.Sku::skuNo).toList(), item.optionMode(), item.optionGroupNos(),
                selected.stream().filter(sku -> sku.recipeNo() != null)
                        .map(sku -> new MenuSkuRecipeInput(sku.skuNo(), sku.recipeNo())).toList(),
                item.skus().stream().filter(sku -> sku.price() != null).map(sku -> new MenuSkuPriceInput(
                        sku.skuNo(), sku.price(), currencies.get(sku.skuNo()))).toList());
    }

    /** 草稿行要存的改价币别：条目号 → SKU → 币别。 */
    public static Map<String, Map<String, String>> priceCurrencies(MenuCompositionVO definition) {
        var result = new TreeMap<String, Map<String, String>>();
        for (var category : definition.categories()) {
            for (var item : category.items()) {
                if (item.skuPrices() != null) {
                    item.skuPrices().forEach(price -> result.computeIfAbsent(item.menuItemNo(),
                            number -> new TreeMap<>()).put(price.skuNo(), price.currency()));
                }
            }
        }
        return result;
    }

    public MenuCompositionVO replace(
            String entity,
            String store,
            String menu,
            MenuCompositionVO definition,
            MenuCompositionVO previous,
            Map<String, GoodsFact> facts) {
        var oldCategories = new HashSet<String>();
        var oldItems = new HashMap<String, String>();
        for (var category : previous.categories()) {
            oldCategories.add(category.categoryNo());
            category.items().forEach(item -> oldItems.put(item.menuItemNo(), item.goodsNo()));
        }
        for (var category : definition.categories()) {
            if (category.categoryNo() != null && !oldCategories.contains(category.categoryNo()))
                throw conflict();
            for (var item : category.items()) {
                if (item.menuItemNo() != null
                        && !item.goodsNo().equals(oldItems.get(item.menuItemNo()))) {
                    throw conflict();
                }
                var fact = facts.get(item.goodsNo());
                if (fact == null
                        || item.skuNos().stream()
                                .anyMatch(
                                        sku ->
                                                fact.skus().stream()
                                                        .noneMatch(s -> sku.equals(s.skuNo()))))
                    throw bad();
                for (String number : item.optionGroupNos()) {
                    var group = options.group(entity, number, false);
                    if (group == null || !Set.of("DRAFT", "ACTIVE").contains(group.status())) throw bad();
                }
            }
        }
        var numbered = new MenuCompositionVO(definition.categories().stream()
                .map(category -> new MenuCategoryInput(
                        category.categoryNo() == null ? BizKey.next("FMCA") : category.categoryNo(),
                        category.name(), category.sortNo(), category.items().stream()
                                .map(item -> new MenuItemInput(
                                        item.menuItemNo() == null ? BizKey.next("FMIT") : item.menuItemNo(),
                                        item.goodsNo(), item.sortNo(), item.enabled(), item.skuScope(),
                                        item.skuNos(), item.optionMode(), item.optionGroupNos(), item.skuRecipes(),
                                        item.skuPrices())).toList())).toList());
        menus.replaceCategories(entity, store, menu, numbered.categories().stream()
                .map(category -> new StoreMenuPort.Category(category.categoryNo(), category.name(),
                        category.sortNo(), category.items().stream().map(MenuCompositionSource::row).toList()))
                .toList());
        return numbered;
    }

    private static StoreMenuPort.Item row(MenuItemInput item) {
        var skus = new TreeMap<String, StoreMenuPort.Sku>();
        for (String sku : item.skuNos()) {
            skus.put(sku, new StoreMenuPort.Sku(sku, true, null, item.skuRecipes().stream()
                    .filter(recipe -> sku.equals(recipe.skuNo())).map(MenuSkuRecipeInput::recipeNo)
                    .findFirst().orElse(null)));
        }
        if (item.skuPrices() != null) {
            for (var price : item.skuPrices()) {
                var selected = skus.get(price.skuNo());
                skus.put(price.skuNo(), new StoreMenuPort.Sku(price.skuNo(), selected != null, price.priceMinor(),
                        selected == null ? null : selected.recipeNo()));
            }
        }
        return new StoreMenuPort.Item(item.menuItemNo(), item.goodsNo(), item.sortNo(),
                Boolean.TRUE.equals(item.enabled()), item.skuScope(), item.optionMode(), item.optionGroupNos(),
                List.copyOf(skus.values()));
    }

    private static IllegalStateException invalidAuthority() {
        return new IllegalStateException("Invalid goods facts");
    }

    private static BizException bad() {
        return BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}

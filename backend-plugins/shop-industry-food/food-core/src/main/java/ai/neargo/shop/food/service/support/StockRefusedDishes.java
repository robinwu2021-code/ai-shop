package ai.neargo.shop.food.service.support;

import ai.neargo.shop.food.dto.CatalogBundleSkuVO;
import ai.neargo.shop.food.dto.CatalogDependencyVO;
import ai.neargo.shop.food.dto.CatalogItemVO;
import ai.neargo.shop.food.dto.CatalogMenuVO;
import ai.neargo.shop.food.dto.CatalogModifierVO;
import ai.neargo.shop.food.dto.CatalogSkuVO;
import ai.neargo.shop.food.dto.CatalogVO;
import ai.neargo.shop.food.dto.GetPolicyQuery;
import ai.neargo.shop.food.dto.PublicationSnapshot;
import ai.neargo.shop.food.dto.StoreTradingOptions;
import ai.neargo.shop.food.policy.ModifierInventoryMode;
import ai.neargo.shop.food.service.ConfigRevisionService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.spi.product.InvManagedPort;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import tools.jackson.databind.ObjectMapper;

/**
 * 库存不归库存服务管时，要扣库存的菜送单一定被拒（80145）。这里在餐牌上先标出来，改成 Pocket 已认得的「不能点」。
 *
 * <p>口径要与送单一致：记不记库存只问 {@link InvManagedPort}，配方与组件同
 * {@code DiningOrderAuthorityServiceImpl#plan}，套餐外壳自己不算。
 */
public final class StockRefusedDishes {
    private final String stockAuthority;
    private final Supplier<InvManagedPort> managed;
    private final StoreOperationService operation;
    private final ConfigRevisionService revisions;
    private final ObjectMapper json;

    public StockRefusedDishes(String stockAuthority, Supplier<InvManagedPort> managed, StoreOperationService operation,
            ConfigRevisionService revisions, ObjectMapper json) {
        this.stockAuthority = stockAuthority;
        this.managed = managed;
        this.operation = operation;
        this.revisions = revisions;
        this.json = json;
    }

    /** 库存归库存服务管时不拒；独立部署拿不到商品设置，以送单结果为准。 */
    public boolean applies() {
        return !"INVENTORY".equals(stockAuthority) && managed.get() != null;
    }

    public CatalogVO mark(String entity, CatalogVO catalog) {
        var skus = skus(catalog);
        if (skus.isEmpty() || unbilled(entity, catalog)) return catalog;
        var tracked = managed.get().managedSkus(skus);
        var menus = catalog.menus().stream().map(menu -> menu(entity, catalog.storeNo(), menu, tracked)).toList();
        var items = catalog.items().stream().map(item -> bundle(item) ? item : item(item, tracked)).toList();
        return new CatalogVO(catalog.storeNo(), catalog.orderSource(), catalog.fulfillment(), catalog.asOf(),
                menus, items);
    }

    /** 后付堂食开了「不建零售单」：由餐饮自己占料，不走零售那道拒绝。 */
    private boolean unbilled(String entity, CatalogVO catalog) {
        if (!"DINE_IN".equals(catalog.fulfillment())) return false;
        var policy = operation.getPolicy(entity, catalog.storeNo(), new GetPolicyQuery(catalog.asOf()));
        return "POSTPAY".equals(policy.payPolicy())
                && policy.capabilities().contains(StoreTradingOptions.POSTPAY_DEFER_RETAIL_ORDER);
    }

    private static Set<String> skus(CatalogVO catalog) {
        var result = new HashSet<String>();
        for (var item : catalog.items())
            if (!bundle(item)) item.skus().forEach(sku -> result.add(sku.skuNo()));
        for (var menu : catalog.menus())
            for (var dependency : menu.dependencies()) {
                if (dependency.modifier() != null && dependency.modifier().salesOffer() != null)
                    result.add(dependency.modifier().salesSkuNo());
                if (dependency.bundleSkus() != null)
                    dependency.bundleSkus().forEach(sku -> result.add(sku.skuNo()));
            }
        return result;
    }

    private static boolean bundle(CatalogItemVO item) {
        return "BUNDLE".equals(item.dish().dishKind());
    }

    /** 主菜看它自己挂的配方。已经下架、沽清的留着原来的原因。 */
    private static CatalogItemVO item(CatalogItemVO item, Set<String> tracked) {
        var skus = item.skus().stream()
                .map(sku -> (sku.recipeNo() != null || tracked.contains(sku.skuNo())) && sku.onSale()
                        && !sku.restricted() ? unsellable(sku) : sku)
                .toList();
        return new CatalogItemVO(item.menuNo(), item.menuItemNo(), item.categoryNo(), item.categoryName(),
                item.goodsNo(), item.title(), item.cover(), item.dish(), item.optionGroupNos(), skus,
                item.skuPrices());
    }

    /** {@code available=0} 说的是现在能卖 0 份，不是实际库存。 */
    private static CatalogSkuVO unsellable(CatalogSkuVO sku) {
        return new CatalogSkuVO(sku.skuNo(), sku.spec(), sku.recipeNo(), sku.priceMinor(), sku.currency(),
                sku.pricingStatus(), 0, "KNOWN", sku.onSale(), sku.restricted(), sku.remainingQuota(), false,
                sku.requiresSelectionQuote(), "STOCK_UNAVAILABLE");
    }

    /** 加料与套餐里的菜看这份餐牌带的配方。 */
    private CatalogMenuVO menu(String entity, String store, CatalogMenuVO menu, Set<String> tracked) {
        var recipes = menu.dependencies().stream().map(CatalogDependencyVO::recipe).filter(Objects::nonNull)
                .map(recipe -> recipe.skuNo()).collect(Collectors.toSet());
        Predicate<String> deducts = sku -> tracked.contains(sku) || recipes.contains(sku);
        var dependencies = menu.dependencies().stream().map(dependency -> {
            var modifier = dependency.modifier();
            boolean closed = modifier != null && modifier.salesOffer() != null && modifier.salesOffer().onSale()
                    && !modifier.salesOffer().restricted()
                    && (deducts.test(modifier.salesSkuNo()) || components(entity, store, dependency));
            var choices = dependency.bundleSkus();
            if (!closed && choices == null) return dependency;
            return new CatalogDependencyVO(dependency.revisionNo(), dependency.configKind(), dependency.configNo(),
                    dependency.revision(), dependency.contentHash(), dependency.optionGroup(),
                    closed ? closed(modifier) : modifier, dependency.bundle(), dependency.recipe(),
                    dependency.specValues(), choices == null ? null : choices.stream()
                            .map(sku -> deducts.test(sku.skuNo()) ? closed(sku) : sku).toList());
        }).toList();
        return new CatalogMenuVO(menu.menuNo(), menu.revisionNo(), menu.revision(), menu.name(), menu.priority(),
                menu.exclusiveGroup(), dependencies);
    }

    /** 餐牌不带加料的组件，要读它发布的内容；只有组合类的加料可能扣组件。 */
    private boolean components(String entity, String store, CatalogDependencyVO dependency) {
        if (!"COMBO".equals(dependency.modifier().kind())) return false;
        var frozen = json.readValue(revisions.getRevision(entity, store, dependency.revisionNo()).definitionSnapshot(),
                PublicationSnapshot.class).modifier();
        return "COMPONENTS".equals(ModifierInventoryMode.resolve(frozen.kind(), frozen.data().salesSkuNo(),
                frozen.data().inventoryMode()));
    }

    private static CatalogModifierVO closed(CatalogModifierVO modifier) {
        var offer = modifier.salesOffer();
        return new CatalogModifierVO(modifier.configNo(), modifier.version(), modifier.status(), modifier.name(),
                modifier.kind(), modifier.salesSkuNo(), new CatalogSkuVO(offer.skuNo(), offer.spec(), offer.recipeNo(),
                        offer.priceMinor(), offer.currency(), offer.pricingStatus(), offer.available(),
                        offer.stockStatus(), offer.onSale(), true, offer.remainingQuota(), false,
                        offer.requiresSelectionQuote(), "RESTRICTED"));
    }

    private static CatalogBundleSkuVO closed(CatalogBundleSkuVO sku) {
        return new CatalogBundleSkuVO(sku.skuNo(), sku.goodsNo(), sku.title(), sku.spec(), sku.priceMinor(),
                sku.currency(), sku.onSale(), true);
    }
}

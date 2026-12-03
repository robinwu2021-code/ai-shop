package ai.neargo.commerce.core.foundation;

import static org.junit.jupiter.api.Assertions.*;

import ai.neargo.commerce.api.catalog.*;
import ai.neargo.commerce.api.common.*;
import ai.neargo.commerce.core.catalog.CatalogState;

import org.junit.jupiter.api.Test;

import java.util.*;

class MerchantCatalogTest {
    @Test
    void onlyCurrentExactVersionsAndOnSaleSinglePlanPricesAreDisplayable() {
        var state = new CatalogState();
        state.types.put(
                "R",
                new CatalogState.Type(
                        new BusinessTypeDraft("R", "Retail", 1, true, 4, "private"), 3, 4));
        for (var tier : PlanTier.legacyCatalogTiers()) {
            var key = tier.name();
            state.plans.put(key, new CatalogState.Plan(key, "R", tier, key + "2", "ON_SALE", 8));
            for (var version : List.of("1", "2", "3")) {
                var draft =
                        new PlanDraft(
                                key,
                                key + version,
                                "R",
                                tier,
                                key + version,
                                "summary",
                                List.of("BASE"),
                                "private policy",
                                9,
                                "private");
                state.planVersions.put(
                        key + version,
                        new CatalogState.PlanVersion(
                                draft,
                                1,
                                "3".equals(version) ? "DRAFT" : "PUBLISHED",
                                9,
                                42L,
                                "operator"));
            }
        }
        sku(state, "annual", ProductKind.PLAN, "PRO2", "ON_SALE", "R");
        sku(state, "obsolete", ProductKind.PLAN, "PRO1", "ON_SALE", "R");
        sku(state, "draft", ProductKind.PLAN, "PRO3", "ON_SALE", "R");
        sku(state, "off", ProductKind.PLAN, "PRO2", "OFF_SALE", "R");
        sku(state, "bundle", ProductKind.BUNDLE, "PRO2", "ON_SALE", "R");
        sku(state, "foreign", ProductKind.PLAN, "PRO2", "ON_SALE", "F");
        var result = MerchantCatalog.plans(state, "R");
        assertEquals(
                List.of("FREE2", "PRO2", "CHAIN2"),
                result.plans().stream().map(p -> p.planVersionNo()).toList());
        var pro = result.plans().get(1);
        assertFalse(pro.purchaseAvailable());
        var ready=MerchantCatalog.withAvailability(result,Set.of("annualv"));
        assertTrue(ready.plans().get(1).purchaseAvailable());
        assertFalse(ready.plans().getFirst().purchaseAvailable());
        assertFalse(MerchantCatalog.withAvailability(result,Set.of("obsoletev")).plans().get(1).purchaseAvailable());
        var ambiguous=new ai.neargo.commerce.api.foundation.FoundationQueryFacade.PlanCatalog("R",4L,"PUBLISHED",
                List.of(new ai.neargo.commerce.api.foundation.FoundationQueryFacade.PlanCard(pro.planNo(),pro.planVersionNo(),pro.tier(),
                        pro.displayName(),pro.summary(),pro.entitlementCodes(),pro.saleStatus(),List.of(pro.priceOptions().getFirst(),pro.priceOptions().getFirst()),"DISPLAY_ONLY",false)));
        assertFalse(MerchantCatalog.withAvailability(ambiguous,Set.of("annualv")).plans().getFirst().purchaseAvailable());
        sku(state, "monthly", ProductKind.PLAN, "PRO2", "ON_SALE", "R");
        var multiple = MerchantCatalog.plans(state, "R");
        assertTrue(MerchantCatalog.withAvailability(multiple,Set.of("annualv","monthlyv")).plans().get(1).purchaseAvailable());
        var partlyAvailable = MerchantCatalog.withAvailability(multiple, Set.of("annualv")).plans().get(1);
        assertFalse(partlyAvailable.purchaseAvailable());
        assertTrue(partlyAvailable.priceOptions().getFirst().purchaseAvailable());
        assertFalse(partlyAvailable.priceOptions().getLast().purchaseAvailable());
        assertEquals(List.of("annual"), pro.priceOptions().stream().map(p -> p.skuNo()).toList());
        assertEquals(new Money("CNY", 1234), pro.priceOptions().getFirst().price());
        assertEquals("UNAVAILABLE", MerchantCatalog.plans(state, "F").status());
        state.plans.put(
                "PRO", new CatalogState.Plan("PRO", "R", PlanTier.PRO, "PRO2", "OFF_SALE", 9));
        assertEquals(3, MerchantCatalog.plans(state, "R").plans().size());
        assertTrue(MerchantCatalog.plans(state, "R").plans().get(1).priceOptions().isEmpty());
        state.plans.remove("CHAIN");
        assertTrue(MerchantCatalog.types(state).isEmpty());
        assertTrue(MerchantCatalog.plans(state, "R").plans().isEmpty());
    }

    @Test
    void modernCatalogShowsFourIndustryTiersAndOnePaymentTierWhenOnSale() {
        var state = new CatalogState();
        for (var type : List.of("RETAIL", PlanTier.PAYMENT_TYPE)) {
            state.types.put(type, new CatalogState.Type(
                    new BusinessTypeDraft(type, type, 1, true, 2, "test"), 1, 2));
            for (var tier : PlanTier.catalogTiers(type)) {
                var plan = type + ":" + tier;
                var version = plan + ":1";
                var codes = tier == PlanTier.GROWTH ? List.of("BIZ", "MEMBERS") : List.of("BIZ");
                state.plans.put(plan, new CatalogState.Plan(plan, type, tier, version, "ON_SALE", 2));
                var draft = new PlanDraft(plan, version, type, tier, tier.name(), "", codes, "P", 1, "test");
                state.planVersions.put(version, new CatalogState.PlanVersion(draft, 1, "PUBLISHED", 2, 42L, "ops"));
            }
        }
        assertEquals(List.of(PlanTier.BASE, PlanTier.PRO, PlanTier.GROWTH, PlanTier.CHAIN),
                MerchantCatalog.plans(state, "RETAIL").plans().stream().map(p -> p.tier()).toList());
        assertEquals(List.of(PlanTier.BASE),
                MerchantCatalog.plans(state, PlanTier.PAYMENT_TYPE).plans().stream().map(p -> p.tier()).toList());

        var growth = state.plans.get("RETAIL:GROWTH");
        state.plans.put(growth.planNo(), new CatalogState.Plan(growth.planNo(), growth.typeCode(), growth.tier(),
                growth.currentVersionNo(), "OFF_SALE", 3));
        assertEquals(List.of(PlanTier.BASE, PlanTier.PRO, PlanTier.CHAIN),
                MerchantCatalog.plans(state, "RETAIL").plans().stream().map(p -> p.tier()).toList());
        assertTrue(MerchantCatalog.publishedEntitlements(state, "RETAIL").contains("MEMBERS"));
    }

    static void sku(
            CatalogState state,
            String no,
            ProductKind kind,
            String version,
            String sale,
            String scope) {
        state.products.put(
                no,
                new CatalogState.Product(
                        new ProductDraft(no, "P", kind, no, "", List.of(scope), 0, 1, "private"),
                        "ON_SALE",
                        1));
        state.skus.put(no, new CatalogState.Sku(no, no, no, 1, no + "v", sale, 1));
        var component =
                new SkuComponent(
                        no,
                        ComponentKind.PLAN,
                        version,
                        null,
                        null,
                        365,
                        1,
                        1,
                        false,
                        "ON_FULFILLMENT");
        var draft =
                new SkuDraft(
                        no,
                        no,
                        no + "v",
                        no,
                        new Money("CNY", 2000),
                        new Money("CNY", 1234),
                        List.of(scope),
                        "private",
                        List.of(component),
                        1,
                        8,
                        "private");
        state.skuVersions.put(no + "v", new CatalogState.SkuVersion(draft, 1, "PUBLISHED", 8, 4L));
    }
}

package ai.neargo.commerce.core.foundation;

import ai.neargo.commerce.api.catalog.*;
import ai.neargo.commerce.api.common.*;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade.*;
import ai.neargo.commerce.core.catalog.CatalogState;

import java.util.*;
import java.util.stream.Collectors;

final class MerchantCatalog {
    private MerchantCatalog() {}

    static List<BusinessType> types(CatalogState state) {
        return state.types.values().stream()
                .filter(t -> !current(state, t).isEmpty())
                .sorted(
                        Comparator.comparingInt((CatalogState.Type t) -> t.draft().sortOrder())
                                .thenComparing(t -> t.draft().typeCode()))
                .map(
                        t ->
                                new BusinessType(
                                        t.draft().typeCode(), t.draft().name(), t.catalogVersion()))
                .toList();
    }

    private static Map<PlanTier, PlanDraft> current(CatalogState state, CatalogState.Type type) {
        var rows = new EnumMap<PlanTier, PlanDraft>(PlanTier.class);
        if (type == null || !type.draft().enabled() || type.catalogVersion() <= 0) return rows;
        for (var p : state.plans.values()) {
            if (!p.typeCode().equals(type.draft().typeCode())
                    || !Set.of("ON_SALE", "OFF_SALE").contains(p.saleStatus())
                    || p.tier() == PlanTier.FREE && !"ON_SALE".equals(p.saleStatus())) continue;
            var v = state.planVersions.get(p.currentVersionNo());
            if (v == null || !"PUBLISHED".equals(v.status())) continue;
            var d = v.draft();
            if (!d.planNo().equals(p.planNo())
                    || d.tier() != p.tier()
                    || !d.typeCode().equals(p.typeCode())
                    || rows.put(p.tier(), d) != null) return Map.of();
        }
        if (rows.keySet().equals(Set.copyOf(PlanTier.catalogTiers(type.draft().typeCode())))) return rows;
        if (!PlanTier.PAYMENT_TYPE.equals(type.draft().typeCode())
                && rows.keySet().equals(Set.copyOf(PlanTier.legacyCatalogTiers()))) return rows;
        return Map.of();
    }

    static Set<String> publishedEntitlements(CatalogState state, String typeCode) {
        var codes = new HashSet<String>();
        current(state, state.types.get(typeCode))
                .values()
                .forEach(plan -> codes.addAll(plan.entitlementCodes()));
        return codes;
    }

    static PlanCatalog plans(CatalogState state, String code) {
        var type = state.types.get(code);
        var current = current(state, type);
        if (current.isEmpty()) return new PlanCatalog(code, null, "UNAVAILABLE", List.of());
        var cards = new ArrayList<PlanCard>();
        for (var d : current.values()) {
            String sale = state.plans.get(d.planNo()).saleStatus();
            if (current.containsKey(PlanTier.BASE)
                    && (d.tier() == PlanTier.FREE || !"ON_SALE".equals(sale))) continue;
            var prices = "ON_SALE".equals(sale) ? prices(state, d) : List.<PriceOption>of();
            String status =
                    d.tier() == PlanTier.FREE
                            ? "INCLUDED"
                            : "OFF_SALE".equals(sale)
                                    ? "OFF_SALE"
                                    : prices.isEmpty() ? "UNCONFIGURED" : "DISPLAY_ONLY";
            cards.add(
                    new PlanCard(
                            d.planNo(),
                            d.planVersionNo(),
                            d.tier(),
                            d.displayName(),
                            d.summary(),
                            d.entitlementCodes(),
                            sale,
                            prices,
                            status,
                            false));
        }
        return new PlanCatalog(code, type.catalogVersion(), "PUBLISHED", List.copyOf(cards));
    }

    static PlanCatalog withAvailability(PlanCatalog catalog, Set<String> skuVersions) {
        var cards = catalog.plans().stream().map(plan -> {
            boolean onSale = plan.tier() != PlanTier.FREE && "ON_SALE".equals(plan.saleStatus());
            var counts = plan.priceOptions().stream().collect(Collectors.groupingBy(
                    PriceOption::skuVersionNo, Collectors.counting()));
            var options = plan.priceOptions().stream().map(option -> new PriceOption(
                    option.skuNo(), option.skuVersionNo(), option.title(), option.price(), option.listPrice(),
                    option.periodDays(), option.unitCount(), option.gift(), onSale
                            && counts.get(option.skuVersionNo()) == 1 && skuVersions.contains(option.skuVersionNo())))
                    .toList();
            // Older clients apply the card flag to every option they render.
            boolean allAvailable = !options.isEmpty() && options.stream().allMatch(PriceOption::purchaseAvailable);
            return new PlanCard(plan.planNo(), plan.planVersionNo(), plan.tier(), plan.displayName(),
                    plan.summary(), plan.entitlementCodes(), plan.saleStatus(), options, plan.priceStatus(), allAvailable);
        }).toList();
        return new PlanCatalog(catalog.businessTypeCode(), catalog.catalogVersion(), catalog.status(), cards);
    }

    private static List<PriceOption> prices(CatalogState state, PlanDraft plan) {
        if (plan.tier() == PlanTier.FREE) return List.of();
        var result = new ArrayList<PriceOption>();
        for (var sku : state.skus.values()) {
            var p = state.products.get(sku.productNo());
            var v = state.skuVersions.get(sku.currentVersionNo());
            if (!"ON_SALE".equals(sku.saleStatus())
                    || p == null
                    || !"ON_SALE".equals(p.saleStatus())
                    || p.draft().kind() != ProductKind.PLAN
                    || !p.draft().allowedBusinessTypes().contains(plan.typeCode())
                    || v == null
                    || !"PUBLISHED".equals(v.status())) continue;
            var d = v.draft();
            if (!sku.skuNo().equals(d.skuNo())
                    || !sku.productNo().equals(d.productNo())
                    || !d.allowedBusinessTypes().contains(plan.typeCode())
                    || d.components().size() != 1) continue;
            var c = d.components().getFirst();
            if (c.kind() == ComponentKind.PLAN && plan.planVersionNo().equals(c.planVersionNo())) {
                result.add(
                        new PriceOption(
                                d.skuNo(),
                                d.skuVersionNo(),
                                d.title(),
                                d.price(),
                                d.listPrice(),
                                c.periodDays(),
                                c.unitCount(),
                                c.gift()));
            }
        }
        result.sort(Comparator.comparing(PriceOption::skuNo));
        return List.copyOf(result);
    }
}

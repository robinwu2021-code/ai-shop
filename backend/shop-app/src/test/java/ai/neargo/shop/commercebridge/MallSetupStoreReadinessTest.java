package ai.neargo.shop.commercebridge;

import static org.junit.jupiter.api.Assertions.*;

import ai.neargo.commerce.api.catalog.*;
import ai.neargo.commerce.api.common.*;

import org.junit.jupiter.api.Test;

import java.util.List;

/** TW P0 S1c (R5): a store still in SETUP may buy plan SKUs only — online and offline agree. */
class MallSetupStoreReadinessTest {
    static StoreSnapshot store(StoreStatus status, CommerceModel model) {
        return new StoreSnapshot(new StoreRef("MAIN", "S"), "merchant", "RETAIL", status, model);
    }

    static SkuDraft sku(ComponentKind... kinds) {
        var components = java.util.Arrays.stream(kinds)
                .map(k -> new SkuComponent(null, k, k == ComponentKind.PLAN ? "PLAN_BASE:V1" : null, null,
                        k == ComponentKind.HARDWARE ? "HW-1" : null, k == ComponentKind.PLAN ? 365 : null, 1, 1, false, null))
                .toList();
        var zero = new Money("TWD", 0);
        return new SkuDraft("P", "PLAN_BASE_0_1Y_TW", "PLAN_BASE_0_1Y_TW:V1", "0 元方案", zero, zero,
                List.of("RETAIL"), "none", components, 1, 0, "test");
    }

    @Test
    void setupStoreMayBuyOnlyPlans() {
        var setup = store(StoreStatus.SETUP, CommerceModel.STORE_V1);
        assertTrue(ShopMallCheckoutReadiness.open(setup, List.of(sku(ComponentKind.PLAN))));
        assertFalse(ShopMallCheckoutReadiness.open(setup, List.of(sku(ComponentKind.HARDWARE))));
        assertFalse(ShopMallCheckoutReadiness.open(setup, List.of(sku(ComponentKind.PLAN), sku(ComponentKind.HARDWARE))));
        assertFalse(ShopMallCheckoutReadiness.open(setup, List.of(sku(ComponentKind.PLAN, ComponentKind.HARDWARE))));
        assertFalse(ShopMallCheckoutReadiness.open(setup, List.of()));
        assertFalse(ShopMallCheckoutReadiness.open(setup, List.of(sku())));
    }

    @Test
    void activeStoresBuyAnythingAndOtherStatesNothing() {
        assertTrue(ShopMallCheckoutReadiness.open(store(StoreStatus.ACTIVE, CommerceModel.STORE_V1),
                List.of(sku(ComponentKind.HARDWARE))));
        assertFalse(ShopMallCheckoutReadiness.open(store(StoreStatus.DISABLED, CommerceModel.STORE_V1),
                List.of(sku(ComponentKind.PLAN))));
        assertFalse(ShopMallCheckoutReadiness.open(store(StoreStatus.SETUP, CommerceModel.LEGACY),
                List.of(sku(ComponentKind.PLAN))));
    }

    @Test
    void evaluateReportsStoreUnavailableForHardwareOnASetupStore() {
        var readiness = new ShopMallCheckoutReadiness(true, new ShopMallHardwareInventoryAdapter(null, java.util.Map.of()), List::of);
        var setup = store(StoreStatus.SETUP, CommerceModel.STORE_V1);
        var zero = new Money("TWD", 0);
        assertTrue(readiness.evaluate(setup, zero, List.of(sku(ComponentKind.PLAN))).available());
        assertTrue(readiness.evaluate(setup, zero, List.of(sku(ComponentKind.HARDWARE))).reasons().contains("STORE_UNAVAILABLE"));
    }
}

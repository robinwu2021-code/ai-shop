package ai.neargo.shop.promotion.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.promotion.config.PromotionFeatureProperties;
import ai.neargo.shop.promotion.dto.ActivityActor;
import ai.neargo.shop.promotion.dto.ActivityPresetViews.PresetView;
import ai.neargo.shop.promotion.policy.ActivityPresetCatalog;
import ai.neargo.shop.promotion.policy.PromotionFeatureGate;
import ai.neargo.shop.promotion.service.ActivityCapabilityEvidence;
import ai.neargo.shop.spi.promotion.ActivityCapability;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

class ActivityPresetServiceImplTest {
    @Test void catalogUsesTrustedOwnerEvidenceAndExplicitDisableDiagnostic() throws Exception {
        var props = new PromotionFeatureProperties(); props.getPresets().setEnabled(true);
        @SuppressWarnings("unchecked") ObjectProvider<ActivityCapabilityEvidence> providers = mock(ObjectProvider.class);
        ActivityCapabilityEvidence owner = actor -> EnumSet.allOf(ActivityCapability.class);
        when(providers.orderedStream()).thenAnswer(call -> Stream.of(owner));
        var service = new ActivityPresetServiceImpl(new ActivityPresetCatalog(new ObjectMapper()), new PromotionFeatureGate(props), providers);
        var actor = new ActivityActor("MAIN", "M1", "U1", null);
        var disabled = preset(service.list(actor, "ACTIVITY", null, null, null, 1, 100), "AP009");
        assertFalse(disabled.available());
        assertEquals(List.of("PRESET_DISABLED"), disabled.missingCapabilities());
        var beauty = service.list(actor, "ACTIVITY", null, null, "美业", 1, 100).records().stream().map(PresetView::templateCode).toList();
        assertTrue(beauty.contains("AP001") && !beauty.contains("AP009"), "按业态筛：通用的留下，零售专用的不出");
        props.getPresets().setEnabledCodes(Set.of("AP009", "AP001"));
        assertTrue(preset(service.list(actor, "ACTIVITY", null, null, null, 1, 100), "AP009").available());
        // A fully enabled generic CUT capability cannot prove first-order semantics.
        var firstOrder = preset(service.list(actor, "ACTIVITY", null, null, null, 1, 100), "AP001");
        assertFalse(firstOrder.available());
        assertTrue(firstOrder.missingCapabilities().contains("PRESET_EXECUTOR"));
    }

    @Test void catalogShipsFortyActivitiesAndSixPaidProducts() throws Exception {
        var catalog = new ActivityPresetCatalog(new ObjectMapper());
        assertEquals(40, catalog.list(ActivityPresetCatalog.ACTIVITY).size());
        var paid = catalog.list(ActivityPresetCatalog.PAID_PRODUCT);
        assertEquals(6, paid.size());
        assertTrue(paid.stream().allMatch(row -> "付费权益产品".equals(row.category())));
        assertEquals(List.of(), catalog.list("OTHER"));
    }

    private static PresetView preset(PageData<PresetView> page, String code) {
        return page.records().stream().filter(row -> code.equals(row.templateCode())).findFirst().orElseThrow();
    }
}

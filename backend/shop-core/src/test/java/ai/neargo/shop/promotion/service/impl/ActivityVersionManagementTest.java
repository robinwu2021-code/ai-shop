package ai.neargo.shop.promotion.service.impl;

import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import org.springframework.test.util.ReflectionTestUtils;
import ai.neargo.shop.promotion.config.PromotionFeatureProperties;
import ai.neargo.shop.promotion.dto.*;
import ai.neargo.shop.promotion.dto.UnifiedActivityViews.*;
import ai.neargo.shop.promotion.entity.*;
import ai.neargo.shop.promotion.mapper.*;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.promotion.policy.*;
import ai.neargo.shop.promotion.service.*;
import ai.neargo.shop.spi.entitlement.EntitlementCatalogPort;
import ai.neargo.shop.spi.entitlement.EntitlementDefinition.RedemptionScope;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.product.ProductScopeFactsPort;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

class ActivityVersionManagementTest {
    private final ActivityMapper heads = mock(ActivityMapper.class);
    private final ActivityPresetCatalog presets = mock(ActivityPresetCatalog.class);
    private final ActivityCommandDeduplicator commands = mock(ActivityCommandDeduplicator.class);
    private final PlatformTransactionManager memberTx = mock(PlatformTransactionManager.class);
    private final BrandActivityOwnershipService brandOwners = mock(BrandActivityOwnershipService.class);
    private final ActivityActor actor = new ActivityActor("MAIN", "M1", "U1", null);

    @SuppressWarnings("unchecked") private ActivityVersionServiceImpl service() {
        var props = new PromotionFeatureProperties(); props.getActivity().setEnabled(true);
        ObjectProvider<EntitlementCatalogPort> catalog = mock(ObjectProvider.class);
        ObjectProvider<ActivityCapabilityEvidence> evidence = mock(ObjectProvider.class);
        when(evidence.orderedStream()).thenAnswer(call -> Stream.empty());
        when(commands.replay(any(), anyString(), anyString(), any(), any())).thenReturn(Optional.empty());
        when(commands.execute(any(), anyString(), anyString(), any(), anyString(), any(), any()))
                .thenAnswer(call -> ((Supplier<?>) call.getArgument(6)).get());
        when(heads.insert(any(PmtActivity.class))).thenReturn(1);
        var service = new ActivityVersionServiceImpl(heads, mock(UnifiedActivityManagementMapper.class),
                mock(PmtActivityVersionMapper.class), mock(PmtActivityBudgetMapper.class),
                mock(PmtActivityScopeMapper.class), mock(EntTemplateMapper.class), presets, commands,
                new ActivityRuleValidator(), mock(EntitlementScopeValidationService.class), catalog,
                mock(ProductScopeFactsPort.class), mock(MemberQueryPort.class), new PromotionFeatureGate(props),
                evidence, new ObjectMapper(), mock(MarketingCurrency.class), memberTx);
        var coordinator = mock(ai.neargo.shop.numbering.store.DocumentNumberCoordinator.class);
        when(coordinator.transaction(anyMap(), any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(1)).get());
        when(coordinator.findAll(any(), anyCollection())).thenReturn(Map.of());
        when(coordinator.bind(any(), any())).thenReturn("PT20300101000001");
        service.setDocumentNumbers(new CoreMarketingDocumentNumbers(coordinator));
        ObjectProvider<BrandActivityOwnershipService> owners = mock(ObjectProvider.class);
        when(owners.getIfAvailable()).thenReturn(brandOwners);
        ReflectionTestUtils.setField(service, "brandOwners", owners);
        return service;
    }
    private UnifiedActivityDefinition definition(String name, String scene) {
        return new UnifiedActivityDefinition(name, scene, "AP001", 0, new RedemptionScope("ALL", List.of()),
                null, new UnifiedActivityDefinition.Schedule("ONE_OFF", Instant.parse("2030-01-01T00:00:00Z"),
                Instant.parse("2030-02-01T00:00:00Z"), "Asia/Shanghai", List.of(), null, null),
                new UnifiedActivityDefinition.Rule(1, new UnifiedActivityDefinition.Trigger("AMOUNT", 1000L, null),
                List.of(new UnifiedActivityDefinition.Benefit("CUT", 100L, null, null, null)), List.of()),
                100L, 10000L, 1, "CNY");
    }
    private void preset(String effect) {
        var row = new ActivityPreset("AP001", 2, "ACTIVITY", "成交优惠", "预置优惠", List.of(), List.of(),
                new ObjectMapper().createObjectNode().put("scene", "ORDER").put("effect", effect));
        when(presets.list("ACTIVITY")).thenReturn(List.of(row));
    }
    @Test void scopedDraftAllowsOnlyTheConfiguredMerchantStoreAndLeavesPublicationClosed() {
        var props = new PromotionFeatureProperties();
        var gate = new PromotionFeatureGate(props);
        var original = definition("TW draft", "ORDER");
        var draft = new UnifiedActivityDefinition(original.name(), original.scene(), "AP023", 1,
                new RedemptionScope("STORES", List.of("S1")), null, original.schedule(), original.rule(),
                original.quotaLimit(), original.budgetLimitMinor(), original.perUserLimit(), "TWD");

        assertThrows(BizException.class, () -> gate.requireDraft(actor, draft));

        props.getDraftScope().setTenantNo("MAIN");
        props.getDraftScope().setEntityNo("M1");
        props.getDraftScope().setStoreNo("S1");
        props.getDraftScope().setTemplateCode("AP023");
        props.getDraftScope().setCurrency("TWD");
        assertDoesNotThrow(() -> gate.requireDraft(actor, draft));
        assertThrows(BizException.class, () -> gate.requireDraft(new ActivityActor("MAIN", "M2", "U2", null), draft));
        assertThrows(BizException.class, () -> gate.requireDraft(
                new ActivityActor("MAIN", "M1", "U1", null, "MGS1", "BR1"), draft));
        props.getDraftScope().setStoreNo("S2");
        assertThrows(BizException.class, () -> gate.requireDraft(actor, draft));
        assertThrows(BizException.class, gate::requireActivity);
    }

    @Test void instantiateUsesPresetMetadataWithoutInventingCommercialValues() {
        var service = service(); preset("CUT");
        var saved = service.saveDraft(actor, new SaveDraft(null, null, definition(null, null)), "KEY1");
        assertEquals("预置优惠", saved.definition().name()); assertEquals("ORDER", saved.definition().scene());
        assertEquals(2, saved.definition().templateVersion()); assertEquals(100L, saved.definition().rule().benefits().getFirst().amountMinor());
        assertEquals("DRAFT", saved.status()); assertNull(saved.currentVersionNo());
    }
    @Test void memberTransactionOpensInsideTheReceiptSoAFailureReleasesTheKey() {
        var service = service(); preset("CUT");
        service.saveDraft(actor, new SaveDraft(null, null, definition(null, null)), "KEY1");
        var order = inOrder(commands, memberTx);
        order.verify(commands).execute(any(), anyString(), anyString(), any(), anyString(), any(), any());
        order.verify(memberTx).getTransaction(any());
        order.verify(memberTx).commit(any());
        order.verifyNoMoreInteractions();
    }
    @Test void presetEffectCannotBeReplacedWithCheaperCapabilityRequirements() {
        var service = service(); preset("GIFT");
        assertThrows(BizException.class, () -> service.saveDraft(actor, new SaveDraft(null, null, definition("优惠", "ORDER")), "KEY1"));
        verify(heads, never()).insert(any(PmtActivity.class));
    }
    @Test void committedReplySurvivesUnavailablePresetAndMutableSchedule() {
        var service = service();
        var original = new ActivityView("ACT1", 0, "DRAFT", null, definition("原始活动", "ORDER"));
        when(commands.replay(any(), anyString(), anyString(), any(), any())).thenReturn(Optional.of(original));
        var changed = definition("后来编辑的活动", "ORDER");
        var expired = new UnifiedActivityDefinition(changed.name(), changed.scene(), changed.templateCode(),
                changed.templateVersion(), changed.storeParticipationScope(), changed.audienceRef(),
                new UnifiedActivityDefinition.Schedule("ONE_OFF", Instant.parse("2000-01-01T00:00:00Z"),
                        Instant.parse("2000-02-01T00:00:00Z"), "Asia/Shanghai", List.of(), null, null),
                changed.rule(), changed.quotaLimit(), changed.budgetLimitMinor(), changed.perUserLimit(), changed.currency());
        when(heads.selectOne(any())).thenReturn(persistedActivity("MERCHANT", expired));
        assertSame(original, service.saveDraft(actor, new SaveDraft(null, null, definition(null, null)), "KEY1"));
        verifyNoInteractions(presets, brandOwners);
        verify(heads).selectOne(any());
        verifyNoMoreInteractions(heads);
    }
    @Test void committedReplyStillRequiresTheActivityToExist() {
        var service = service();
        var original = new ActivityView("ACT1", 0, "DRAFT", null, definition("原始活动", "ORDER"));
        when(commands.replay(any(), anyString(), anyString(), any(), any())).thenReturn(Optional.of(original));
        var failure = assertThrows(BizException.class,
                () -> service.saveDraft(actor, new SaveDraft(null, null, definition(null, null)), "KEY1"));
        assertEquals(ErrorCode.NOT_FOUND, failure.errorCode());
        verifyNoInteractions(presets);
        verify(commands, never()).execute(any(), anyString(), anyString(), any(), anyString(), any(), any());
    }
    @Test void merchantCannotReplayAReplyWhoseCurrentActivityIsBrandOwned() {
        var service = service();
        var original = new ActivityView("ACT1", 0, "DRAFT", null, definition("原始活动", "ORDER"));
        when(commands.replay(any(), anyString(), anyString(), any(), any())).thenReturn(Optional.of(original));
        var row = persistedActivity("BRAND", original.definition());
        when(heads.selectOne(any())).thenReturn(row);
        // The actor has no matching management/brand relationship; the source owner denies visibility.
        when(brandOwners.visible(actor, row)).thenReturn(false);
        var failure = assertThrows(BizException.class,
                () -> service.saveDraft(actor, new SaveDraft(null, null, definition(null, null)), "KEY1"));
        assertEquals(ErrorCode.NOT_FOUND, failure.errorCode());
        verify(brandOwners).visible(actor, row);
        verifyNoInteractions(presets);
        verify(commands, never()).execute(any(), anyString(), anyString(), any(), anyString(), any(), any());
    }
    private PmtActivity persistedActivity(String owner, UnifiedActivityDefinition definition) {
        var row = new PmtActivity();
        row.setTenantNo(actor.tenantNo()); row.setEntityNo(actor.entityNo()); row.setActivityNo("ACT1");
        row.setOwner(owner); row.setStatus("DRAFT"); row.setVersion(7L);
        row.setDraftSnapshot(new ObjectMapper().writeValueAsString(definition));
        return row;
    }
    @Test void storeRestrictedActorCannotCreateAllStoreActivity() {
        var service = service(); preset("CUT");
        var restricted = new ActivityActor("MAIN", "M1", "U1", Set.of("ST1"));
        assertThrows(BizException.class, () -> service.saveDraft(restricted, new SaveDraft(null, null, definition("优惠", "ORDER")), "KEY1"));
        verify(heads, never()).insert(any(PmtActivity.class));
    }
}

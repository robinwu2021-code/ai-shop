package ai.neargo.shop.promotion.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.promotion.config.PromotionFeatureProperties;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition;
import ai.neargo.shop.promotion.entity.EntUsage;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtActivityBudget;
import ai.neargo.shop.promotion.entity.PmtActivityVersion;
import ai.neargo.shop.promotion.mapper.PmtActivityBudgetMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityParticipantMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityVersionMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.spi.entitlement.EntitlementDefinition.RedemptionScope;
import ai.neargo.shop.spi.marketing.ActivityOrderFactsPort;
import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.spi.member.MemberQueryPort;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UnifiedOrderActivityAccountingTest {
    private final ActivityMapper heads=mock(ActivityMapper.class);
    private final PmtActivityVersionMapper versions=mock(PmtActivityVersionMapper.class);
    private final PmtActivityBudgetMapper budgets=mock(PmtActivityBudgetMapper.class);
    private final PmtActivityParticipantMapper people=mock(PmtActivityParticipantMapper.class);
    private final ActivityOrderQuota quota=mock(ActivityOrderQuota.class);
    private final ActivityOrderFactsPort orders=mock(ActivityOrderFactsPort.class);
    private final ObjectMapper json=mock(ObjectMapper.class);
    private final PromotionFeatureProperties flags=new PromotionFeatureProperties();
    private final UnifiedOrderActivityPricingServiceImpl service=new UnifiedOrderActivityPricingServiceImpl(heads,versions,
            budgets,people,quota,orders,mock(MemberQueryPort.class),flags,json);
    private final CampaignPort.AppliedActivity selected=new CampaignPort.AppliedActivity("A1","M1",100L,1,0L,null,"优惠").atStore("S1");

    private void fixture() { fixture(100L); }
    private void fixture(long cut) {
        flags.getActivity().setEnabled(true);
        var head=new PmtActivity(); head.setTenantNo("MAIN"); head.setActivityNo("A1"); head.setScene("ORDER");
        head.setDraftSnapshot("draft"); head.setCurrentVersionNo("V1"); head.setStatus("RUNNING"); head.setEntityNo("M1");
        when(heads.selectOne(any())).thenReturn(head);
        var version=new PmtActivityVersion(); version.setRuleSnapshot("snapshot");
        when(versions.selectOne(any())).thenReturn(version);
        var d=new UnifiedActivityDefinition("优惠","ORDER","AP002",1,new RedemptionScope("ALL",List.of()),null,
                new UnifiedActivityDefinition.Schedule("ONE_OFF",Instant.now().minusSeconds(60),Instant.now().plusSeconds(3600),"UTC",List.of(),null,null),
                new UnifiedActivityDefinition.Rule(1,new UnifiedActivityDefinition.Trigger("AMOUNT",1000L,null),
                        List.of(new UnifiedActivityDefinition.Benefit("CUT",cut,null,null,null)),List.of()),10L,1000L,1,"CNY");
        when(json.readValue("snapshot",ActivityVersionServiceImpl.PublishedSnapshot.class))
                .thenReturn(new ActivityVersionServiceImpl.PublishedSnapshot(d,null));
        when(orders.find("MAIN","O1","M1","S1")).thenReturn(new ActivityOrderFactsPort.Fact("SUB1","U1","WAIT_PAY",1000L,1));
        var budget=new PmtActivityBudget(); budget.setCurrency("CNY"); budget.setPerUserLimit(1);
        when(budgets.selectOne(any())).thenReturn(budget);
        when(quota.reserve(any())).thenReturn(new ActivityOrderQuota.Taken("USE1",true,false));
    }
    @Test void commitsOnlyTheRecomputedDiscount() {
        fixture(); assertTrue(service.commit("U1","O1",selected));
        var taken=ArgumentCaptor.forClass(ActivityOrderQuota.Request.class); verify(quota).reserve(taken.capture());
        var r=taken.getValue();
        assertEquals(List.of("A1","V1","U1","O1","SUB1","M1","S1","CNY"),List.of(r.activityNo(),r.versionNo(),r.userNo(),
                r.orderNo(),r.subOrderNo(),r.entityNo(),r.storeNo(),r.currency()));
        assertEquals(100L,r.amountMinor()); assertEquals(100L,r.budgetMinor()); assertTrue(r.mustHold());
    }
    @Test void exhaustedCapacityFailsTheOrder() {
        fixture(); when(quota.reserve(any())).thenThrow(BizException.of(ai.neargo.shop.common.ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE));
        assertThrows(BizException.class,()->service.commit("U1","O1",selected));
    }
    @Test void capacityReturnsOnlyAfterTheOrderIsCancelledOrFullyRefunded() {
        fixture(); var use=new EntUsage(); use.setTenantNo("MAIN"); use.setActivityNo("A1"); use.setSourceOrderNo("O1");
        use.setSubOrderNo("SUB1"); use.setEntityNo("M1"); use.setStoreNo("S1");
        assertThrows(BizException.class,()->service.checkReturnable(use));
        for (String closed:List.of("CANCELLED","REFUNDED")) {
            when(orders.find("MAIN","O1","M1","S1"))
                    .thenReturn(new ActivityOrderFactsPort.Fact("SUB1","U1",closed,1000L,1));
            service.checkReturnable(use);
        }
    }
    @Test void forgedAmountOrWrongBuyerFailsBeforeCapacityChanges() {
        fixture(); when(orders.find("MAIN","O1","M1","S1"))
                .thenReturn(new ActivityOrderFactsPort.Fact("SUB1","OTHER","WAIT_PAY",1000L,1));
        assertThrows(BizException.class,()->service.commit("U1","O1",selected));
        verify(quota,never()).reserve(any());
    }
    /** 线上换到统一入口后：减额取到币种的步长；活动的币种标签照旧不核对，核对的是减额与买家 */
    @Test void onlineOrdersTakeTheDiscountAtTheCashStep() {
        fixture(150L);
        org.springframework.test.util.ReflectionTestUtils.setField(service,"cashSteps",ai.neargo.shop.CashStepsFixture.taiwan());
        assertEquals("USE1",service.commitOnline("U1","O1",selected,"TWD"));
        var taken=ArgumentCaptor.forClass(ActivityOrderQuota.Request.class); verify(quota).reserve(taken.capture());
        assertEquals(100L,taken.getValue().amountMinor()); assertTrue(taken.getValue().mustHold());
        assertThrows(BizException.class,()->service.commitOnline("U1","O1",selected,"CNY"));
        assertThrows(BizException.class,()->service.commitOnline("OTHER","O1",selected,"TWD"));
    }
}

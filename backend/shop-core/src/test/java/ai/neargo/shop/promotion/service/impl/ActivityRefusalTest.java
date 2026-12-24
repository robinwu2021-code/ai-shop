package ai.neargo.shop.promotion.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.promotion.config.PromotionFeatureProperties;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtActivityAudience;
import ai.neargo.shop.promotion.entity.PmtActivityBudget;
import ai.neargo.shop.promotion.entity.PmtActivityGoods;
import ai.neargo.shop.promotion.entity.PmtActivityParticipant;
import ai.neargo.shop.promotion.entity.PmtActivityRule;
import ai.neargo.shop.promotion.entity.PmtActivityVersion;
import ai.neargo.shop.promotion.mapper.PmtActivityBudgetMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityParticipantMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityVersionMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.spi.entitlement.EntitlementDefinition.RedemptionScope;
import ai.neargo.shop.spi.marketing.ActivityOrderFactsPort;
import ai.neargo.shop.spi.marketing.ActivityRefusal;
import ai.neargo.shop.spi.marketing.ActivityRefusal.Reason;
import ai.neargo.shop.promotion.service.OrderActivityService.Line;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.member.MemberQueryPort.MemberSnapshot;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** 一个活动为什么用不上（TDD-收银读端补字段与小修 §2.11）。每一条都同时核对：给原因时求值一定是空，用得上时没有原因。 */
class ActivityRefusalTest {
    private static final long HOUR = 3_600_000L;
    private static final Line TWO_G1 = new Line("G1", "C1", 2, 5000);

    private final ActivityMapper heads = mock(ActivityMapper.class);
    private final MerchantActivityScopes scopes = mock(MerchantActivityScopes.class);
    private final MemberQueryPort members = mock(MemberQueryPort.class);
    private final ActivityOrderQuota quota = mock(ActivityOrderQuota.class);
    private final PmtActivityBudgetMapper budgets = mock(PmtActivityBudgetMapper.class);
    private final PmtActivityParticipantMapper people = mock(PmtActivityParticipantMapper.class);
    private final ObjectMapper snapshots = mock(ObjectMapper.class);
    private final ActivityPricingServiceImpl service = new ActivityPricingServiceImpl(heads, scopes, members, quota,
            mock(MarketingCurrency.class));
    private final PmtActivity head = new PmtActivity();

    @BeforeEach
    void wire() {
        var markets = mock(MarketPort.class);
        var merchants = mock(MerchantQueryPort.class);
        when(merchants.marketOf("E1")).thenReturn("TW");
        when(markets.find("TW")).thenReturn(Optional.of(
                new MarketPort.MarketBrief("TW", "中国台湾", "TWD", 2, "Asia/Taipei", 1, true)));
        ReflectionTestUtils.setField(service, "posMarkets", markets);
        ReflectionTestUtils.setField(service, "posMerchants", merchants);
        ReflectionTestUtils.setField(service, "snapshotJson", JsonMapper.builder().build());
        when(members.judge(any(), any())).thenReturn(MemberSnapshot.notMember());

        var versions = mock(PmtActivityVersionMapper.class);
        var version = new PmtActivityVersion();
        version.setRuleSnapshot("snapshot");
        when(versions.selectOne(any())).thenReturn(version);
        var flags = new PromotionFeatureProperties();
        flags.getActivity().setEnabled(true);
        var unified = new UnifiedOrderActivityPricingServiceImpl(heads, versions, budgets, people, quota,
                mock(ActivityOrderFactsPort.class), members, flags, snapshots);
        ReflectionTestUtils.setField(unified, "cashSteps", CashStepsFixture.taiwan());
        ReflectionTestUtils.setField(service, "unifiedOrders", unified);

        head.setTenantNo("MAIN");
        head.setActivityNo("A1");
        head.setName("活动");
        head.setEntityNo("E1");
        head.setOwner(PmtActivity.OWNER_MERCHANT);
        head.setStatus(PmtActivity.RUNNING);
        head.setTriggerType(PmtActivity.TRIGGER_AMOUNT);
        head.setTriggerAmount(10000L);
        head.setBenefitType(PmtActivity.BENEFIT_CUT);
        head.setBenefitAmount(1000L);
        when(heads.selectOne(any())).thenReturn(head);
    }

    private ActivityRefusal why(String userNo, Line... cart) {
        var refusal = service.refusal("MAIN", "E1", "S1", userNo, "TWD", "A1", List.of(cart));
        assertThat(service.evaluate("MAIN", "E1", "S1", userNo, "TWD", "A1", List.of(cart)) == null)
                .isEqualTo(refusal != null);
        return refusal;
    }

    private Reason reason() {
        return why("U1", TWO_G1).reason();
    }

    @Test
    void anActivityThatAppliesHasNoReason() {
        assertThat(why("U1", TWO_G1)).isNull();
    }

    @Test
    void theStateOfTheActivity() {
        head.setStatus(PmtActivity.PAUSED);
        assertThat(reason()).isEqualTo(Reason.NOT_RUNNING);
        head.setStatus(PmtActivity.ENDED);
        assertThat(reason()).isEqualTo(Reason.ENDED);
        head.setStatus(PmtActivity.RUNNING);
        head.setEndAt(UtcTime.of(System.currentTimeMillis() - HOUR));
        assertThat(reason()).isEqualTo(Reason.ENDED);
        head.setEndAt(null);
        head.setStartAt(UtcTime.of(System.currentTimeMillis() + HOUR));
        assertThat(reason()).isEqualTo(Reason.NOT_IN_PERIOD);
        head.setStartAt(null);
        head.setStoreNo("S2");
        assertThat(reason()).isEqualTo(Reason.STORE_NOT_INCLUDED);
    }

    /** 名额、预算用完的活动随后会自动结束：说用完，不说「已结束」 */
    @Test
    void usedUpIsSaidBeforeEnded() {
        head.setQuota(5);
        head.setQuotaUsed(5);
        assertThat(reason()).isEqualTo(Reason.QUOTA_USED_UP);
        head.setStatus(PmtActivity.ENDED);
        assertThat(reason()).isEqualTo(Reason.QUOTA_USED_UP);
        head.setStatus(PmtActivity.RUNNING);
        head.setQuota(null);
        head.setBudgetAmount(5000L);
        head.setBudgetUsedAmount(4500L);
        assertThat(reason()).isEqualTo(Reason.BUDGET_SHORT);
    }

    @Test
    void whoTheCustomerIs() {
        var level = new PmtActivityAudience();
        level.setAudienceType(PmtActivityAudience.LEVEL);
        level.setAudienceValue("GOLD");
        when(scopes.audience(any())).thenReturn(List.of(level));
        assertThat(reason()).isEqualTo(Reason.CUSTOMER_NOT_ELIGIBLE);
        assertThat(why(null, TWO_G1).reason()).isEqualTo(Reason.MEMBER_REQUIRED);
    }

    @Test
    void howFarFromTheThreshold() {
        head.setTriggerAmount(12500L);
        assertThat(why("U1", TWO_G1)).isEqualTo(ActivityRefusal.amountShort(2500));
        head.setTriggerType(PmtActivity.TRIGGER_QTY);
        head.setTriggerQty(5);
        assertThat(why("U1", TWO_G1)).isEqualTo(ActivityRefusal.quantityShort(3));

        head.setTriggerType(PmtActivity.TRIGGER_COMBO);
        head.setBenefitType(PmtActivity.BENEFIT_COMBO);
        var threshold = rule("CONDITION", "AMOUNT", "{\"amountMinor\":11000}");
        var cut = rule("BENEFIT", "CUT", "{\"amountMinor\":500}");
        when(scopes.rules("A1")).thenReturn(List.of(threshold, cut));
        assertThat(why("U1", TWO_G1)).isEqualTo(ActivityRefusal.amountShort(1000));
        // 送积分的组合柜台不支持，说不清
        when(scopes.rules("A1")).thenReturn(List.of(rule("BENEFIT", "POINTS", "{\"n\":5}")));
        assertThat(reason()).isEqualTo(Reason.UNKNOWN);
    }

    @Test
    void theGoods() {
        when(scopes.goods(any())).thenReturn(List.of(goods("G9")));
        assertThat(reason()).isEqualTo(Reason.GOODS_NOT_ELIGIBLE);

        when(scopes.goods(any())).thenReturn(List.of(goods("G1")));
        head.setTriggerType(PmtActivity.TRIGGER_GOODS);
        head.setBenefitType(PmtActivity.BENEFIT_PRICE);
        head.setBenefitAmount(5000L);
        assertThat(reason()).isEqualTo(Reason.NO_REDUCTION);

        // 买 2 送 1：一行两件，差一件；同样多件分在两行不凑
        head.setTriggerType(PmtActivity.TRIGGER_QTY);
        head.setTriggerQty(2);
        head.setBenefitType(PmtActivity.BENEFIT_GIFT);
        head.setBenefitQty(1);
        assertThat(why("U1", TWO_G1)).isEqualTo(ActivityRefusal.quantityShort(1));
        assertThat(why("U1", TWO_G1, TWO_G1)).isEqualTo(ActivityRefusal.quantityShort(1));
        head.setBenefitRef("G9");
        assertThat(reason()).isEqualTo(Reason.GOODS_NOT_ELIGIBLE);
    }

    /** 新模型的整单活动 */
    @Test
    void publishedOrderActivities() {
        head.setScene("ORDER");
        head.setDraftSnapshot("draft");
        head.setCurrentVersionNo("V1");
        var budget = new PmtActivityBudget();
        budget.setCurrency("TWD");
        budget.setQuotaHeld(0L);
        budget.setQuotaUsed(0L);
        budget.setBudgetHeldAmount(0L);
        budget.setBudgetUsedAmount(0L);
        budget.setPerUserLimit(1);
        when(budgets.selectOne(any())).thenReturn(budget);
        published(10000L, "ALL");
        assertThat(why("U1", TWO_G1)).isNull();

        assertThat(why(null, TWO_G1).reason()).isEqualTo(Reason.MEMBER_REQUIRED);
        assertThat(why("U1", TWO_G1, new Line("", null, 0, 0)).reason()).isEqualTo(Reason.LINES_HAVE_ITEM_OFFER);
        published(13000L, "ALL");
        assertThat(why("U1", TWO_G1)).isEqualTo(ActivityRefusal.amountShort(3000));
        published(10000L, "STORES");
        assertThat(reason()).isEqualTo(Reason.STORE_NOT_INCLUDED);
        published(10000L, "ALL");

        budget.setQuotaLimit(3L);
        budget.setQuotaUsed(3L);
        assertThat(reason()).isEqualTo(Reason.QUOTA_USED_UP);
        budget.setQuotaLimit(null);
        budget.setBudgetLimitAmount(900L);
        assertThat(reason()).isEqualTo(Reason.BUDGET_SHORT);
        budget.setBudgetLimitAmount(null);
        var person = new PmtActivityParticipant();
        person.setQuotaHeld(0L);
        person.setQuotaUsed(1L);
        when(people.selectOne(any())).thenReturn(person);
        assertThat(reason()).isEqualTo(Reason.CUSTOMER_LIMIT_REACHED);
        head.setStatus(PmtActivity.PAUSED);
        assertThat(reason()).isEqualTo(Reason.NOT_RUNNING);
    }

    private void published(long threshold, String storeMode) {
        when(snapshots.readValue(eq("snapshot"), eq(ActivityVersionServiceImpl.PublishedSnapshot.class))).thenReturn(
                new ActivityVersionServiceImpl.PublishedSnapshot(new UnifiedActivityDefinition("滿額折", "ORDER", "AP002", 1,
                        new RedemptionScope(storeMode, List.of()), null,
                        new UnifiedActivityDefinition.Schedule("ONE_OFF", Instant.now().minusSeconds(60),
                                Instant.now().plusSeconds(3600), "UTC", List.of(), null, null),
                        new UnifiedActivityDefinition.Rule(1, new UnifiedActivityDefinition.Trigger("AMOUNT", threshold, null),
                                List.of(new UnifiedActivityDefinition.Benefit("CUT", 1000L, null, null, null)), List.of()),
                        10L, null, 1, "TWD"), null));
    }

    private static PmtActivityRule rule(String kind, String type, String params) {
        var rule = new PmtActivityRule();
        rule.setKind(kind);
        rule.setRuleType(type);
        rule.setParams(params);
        return rule;
    }

    private static PmtActivityGoods goods(String goodsNo) {
        var goods = new PmtActivityGoods();
        goods.setScopeType(PmtActivityGoods.GOODS);
        goods.setRefNo(goodsNo);
        return goods;
    }
}

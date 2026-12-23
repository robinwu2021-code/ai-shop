package ai.neargo.shop.promotion.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.promotion.config.PromotionFeatureProperties;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtActivityBudget;
import ai.neargo.shop.promotion.entity.PmtActivityGoods;
import ai.neargo.shop.promotion.entity.PmtActivityRule;
import ai.neargo.shop.promotion.entity.PmtActivityVersion;
import ai.neargo.shop.promotion.mapper.PmtActivityBudgetMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityParticipantMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityVersionMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.spi.entitlement.EntitlementDefinition.RedemptionScope;
import ai.neargo.shop.spi.marketing.ActivityOrderFactsPort;
import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.promotion.service.OrderActivityService.Line;
import ai.neargo.shop.promotion.service.OrderActivityService.Offer;
import ai.neargo.shop.spi.member.MemberQueryPort;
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

/**
 * 柜台活动的减额向下取到币种的步长（TDD-试算与报价统一 §3.1）：台币整元，有角分的币种照旧到分。
 * 建单扣量用同一个数，所以求值给多少、占用就收多少。
 */
class PosActivityCashStepTest {
    private final ActivityMapper heads = mock(ActivityMapper.class);
    private final MerchantActivityScopes scopes = mock(MerchantActivityScopes.class);
    private final ActivityOrderQuota quota = mock(ActivityOrderQuota.class);
    private final ActivityPricingServiceImpl service = new ActivityPricingServiceImpl(heads, scopes,
            mock(MemberQueryPort.class), quota, mock(MarketingCurrency.class));

    @BeforeEach
    void wire() {
        var markets = mock(MarketPort.class);
        var merchants = mock(MerchantQueryPort.class);
        when(merchants.marketOf("TWD")).thenReturn("TW");
        when(merchants.marketOf("CNY")).thenReturn("CN");
        when(markets.find("TW")).thenReturn(Optional.of(
                new MarketPort.MarketBrief("TW", "中国台湾", "TWD", 2, "Asia/Taipei", 1, true)));
        when(markets.find("CN")).thenReturn(Optional.of(
                new MarketPort.MarketBrief("CN", "中国大陆", "CNY", 2, "Asia/Shanghai", 1, true)));
        ReflectionTestUtils.setField(service, "posMarkets", markets);
        ReflectionTestUtils.setField(service, "posMerchants", merchants);
        ReflectionTestUtils.setField(service, "snapshotJson", JsonMapper.builder().build());
        when(quota.reserve(any())).thenReturn(new ActivityOrderQuota.Taken("USE1", true, false));
    }

    private PmtActivity activity(String trigger, String benefit, Long amountMinor) {
        var a = new PmtActivity();
        a.setActivityNo("A1");
        a.setName("活动");
        a.setOwner(PmtActivity.OWNER_MERCHANT);
        a.setStatus(PmtActivity.RUNNING);
        a.setTriggerType(trigger);
        a.setBenefitType(benefit);
        a.setBenefitAmountMinor(amountMinor);
        when(heads.selectOne(any())).thenReturn(a);
        return a;
    }

    /** 求值，并确认占用收下同一个数；主体号就用币种，好认是哪个市场 */
    private Offer offer(PmtActivity activity, String currency, Line... cart) {
        activity.setEntityNo(currency);
        var offer = service.evaluate("MAIN", currency, "S1", null, currency, "A1", List.of(cart));
        if (offer != null) {
            assertThat(service.apply("MAIN", currency, "S1", "O1", "O1", null, currency, "A1", offer.amountMinor(),
                    List.of(cart)).weights()).containsExactly(offer.weights());
        }
        return offer;
    }

    @Test
    void aFixedCutIsWholeDollars() {
        var cut = activity(PmtActivity.TRIGGER_NONE, PmtActivity.BENEFIT_CUT, 1050L);
        assertThat(offer(cut, "CNY", new Line("G1", "C1", 1, 9900)).amountMinor()).isEqualTo(1050);
        assertThat(offer(cut, "TWD", new Line("G1", "C1", 1, 9900)).amountMinor()).isEqualTo(1000);
    }

    @Test
    void aPercentOffIsWholeDollarsAndDisappearsBelowOne() {
        var percent = new PmtActivityRule();
        percent.setKind("BENEFIT");
        percent.setRuleType("PERCENT");
        percent.setParams("{\"bp\":9500,\"capMinor\":99999}");
        when(scopes.rules("A1")).thenReturn(List.of(percent));
        var combo = activity(null, PmtActivity.BENEFIT_COMBO, null);
        assertThat(offer(combo, "CNY", new Line("G1", "C1", 1, 9900)).amountMinor()).isEqualTo(495);
        assertThat(offer(combo, "TWD", new Line("G1", "C1", 1, 9900)).amountMinor()).isEqualTo(400);
        assertThat(offer(combo, "CNY", new Line("G1", "C1", 1, 1900)).amountMinor()).isEqualTo(95);
        assertThat(offer(combo, "TWD", new Line("G1", "C1", 1, 1900))).isNull();
    }

    /** 单品类逐件取：每件便宜 1.25 元，三件减 3 元，不是 3.75 取成的 3 元加零头 */
    @Test
    void itemOffersAreWholeDollarsPerPiece() {
        var price = activity(PmtActivity.TRIGGER_GOODS, PmtActivity.BENEFIT_PRICE, 8875L);
        when(scopes.goods(any())).thenReturn(List.of(named("G1"), named("G2")));
        assertThat(offer(price, "CNY", new Line("G1", "C1", 3, 9000), new Line("G2", "C1", 1, 9075)).weights())
                .containsExactly(375, 200);
        var taiwan = offer(price, "TWD", new Line("G1", "C1", 3, 9000), new Line("G2", "C1", 1, 9075));
        assertThat(taiwan.weights()).containsExactly(300, 200);
        assertThat(taiwan.amountMinor()).isEqualTo(500);

        var gift = activity(PmtActivity.TRIGGER_QTY, PmtActivity.BENEFIT_GIFT, null);
        gift.setTriggerQty(2);
        gift.setBenefitQty(1);
        assertThat(offer(gift, "CNY", new Line("G1", "C1", 3, 3333)).amountMinor()).isEqualTo(3333);
        assertThat(offer(gift, "TWD", new Line("G1", "C1", 3, 3333)).amountMinor()).isEqualTo(3300);
    }

    /** 新模型的整单活动：柜台试算与占用取同一个整元数；线上下单这一步没换，仍到分 */
    @Test
    void aPublishedOrderOfferIsWholeDollarsAtTheCounterOnly() {
        var versions = mock(PmtActivityVersionMapper.class);
        var budgets = mock(PmtActivityBudgetMapper.class);
        var orders = mock(ActivityOrderFactsPort.class);
        var json = mock(ObjectMapper.class);
        var flags = new PromotionFeatureProperties();
        flags.getActivity().setEnabled(true);
        var unified = new UnifiedOrderActivityPricingServiceImpl(heads, versions, budgets,
                mock(PmtActivityParticipantMapper.class), quota, orders, mock(MemberQueryPort.class), flags, json);
        ReflectionTestUtils.setField(unified, "cashSteps", CashStepsFixture.taiwan());
        var head = activity(null, null, null);
        head.setTenantNo("MAIN");
        head.setEntityNo("M1");
        head.setScene("ORDER");
        head.setDraftSnapshot("draft");
        head.setCurrentVersionNo("V1");
        var version = new PmtActivityVersion();
        version.setRuleSnapshot("snapshot");
        when(versions.selectOne(any())).thenReturn(version);
        when(json.readValue("snapshot", ActivityVersionServiceImpl.PublishedSnapshot.class))
                .thenReturn(new ActivityVersionServiceImpl.PublishedSnapshot(cut(1050), null));
        var budget = new PmtActivityBudget();
        budget.setCurrency("TWD");
        when(budgets.selectOne(any())).thenReturn(budget);
        when(orders.find(eq("MAIN"), any(), eq("M1"), eq("S1")))
                .thenReturn(new ActivityOrderFactsPort.Fact("SO1", "U1", "WAIT_PAY", 9900L, 1));

        long off = unified.quotePos("U1", "A1", new CampaignPort.MerchantAmount("M1", 9900, 1, "S1"), "TWD").off();
        assertThat(off).isEqualTo(1000);
        assertThat(unified.commitPos("U1", "SO1", applied(off), "TWD")).isEqualTo("USE1");
        assertThat(unified.commit("U1", "O1", applied(1050))).isTrue();
    }

    private static PmtActivityGoods named(String goodsNo) {
        var goods = new PmtActivityGoods();
        goods.setScopeType(PmtActivityGoods.GOODS);
        goods.setRefNo(goodsNo);
        return goods;
    }

    private static CampaignPort.AppliedActivity applied(long off) {
        return new CampaignPort.AppliedActivity("A1", "M1", off, 1, 0L, null, "滿額折").atStore("S1");
    }

    private static UnifiedActivityDefinition cut(long amountMinor) {
        return new UnifiedActivityDefinition("滿額折", "ORDER", "AP002", 1, new RedemptionScope("ALL", List.of()), null,
                new UnifiedActivityDefinition.Schedule("ONE_OFF", Instant.now().minusSeconds(60),
                        Instant.now().plusSeconds(3600), "UTC", List.of(), null, null),
                new UnifiedActivityDefinition.Rule(1, new UnifiedActivityDefinition.Trigger("NONE", null, null),
                        List.of(new UnifiedActivityDefinition.Benefit("CUT", amountMinor, null, null, null)), List.of()),
                10L, null, 1, "TWD");
    }
}

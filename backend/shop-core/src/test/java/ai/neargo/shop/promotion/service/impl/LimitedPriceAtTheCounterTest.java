package ai.neargo.shop.promotion.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtActivityAudience;
import ai.neargo.shop.promotion.entity.PmtActivityGoods;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.promotion.service.OrderActivityService.Line;
import ai.neargo.shop.promotion.service.OrderActivityService.Offer;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.member.MemberQueryPort.MemberSnapshot;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/** 限时特价作为柜台的单品优惠（TDD-试算与报价统一 §6.5）：给谁、给哪些货，与线上取价同一口径。 */
class LimitedPriceAtTheCounterTest {
    private final ActivityMapper heads = mock(ActivityMapper.class);
    private final MerchantActivityScopes scopes = mock(MerchantActivityScopes.class);
    private final MemberQueryPort members = mock(MemberQueryPort.class);
    private final ActivityOrderQuota quota = mock(ActivityOrderQuota.class);
    private final GoodsQueryPort products = mock(GoodsQueryPort.class);
    private final ActivityPricingServiceImpl service = new ActivityPricingServiceImpl(heads, scopes, members, quota,
            mock(MarketingCurrency.class));
    private final PmtActivity flash = new PmtActivity();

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
        var beans = new StaticListableBeanFactory(Map.of("products", products));
        service.setProducts(beans.getBeanProvider(GoodsQueryPort.class));
        when(products.skuCounts(anyCollection())).thenReturn(Map.of("G1", 1, "G2", 1));
        when(quota.reserve(any())).thenReturn(new ActivityOrderQuota.Taken("USE1", true, false));
        when(members.judge("E1", null)).thenReturn(MemberSnapshot.notMember());
        when(members.judge("E1", "STRANGER")).thenReturn(MemberSnapshot.notMember());
        var regular = mock(MemberSnapshot.class);
        when(regular.member()).thenReturn(true);
        when(regular.level()).thenReturn("GOLD");
        when(members.judge("E1", "GOLD-MEMBER")).thenReturn(regular);

        flash.setActivityNo("FLASH-1");
        flash.setName("限時特價");
        flash.setEntityNo("E1");
        flash.setOwner(PmtActivity.OWNER_MERCHANT);
        flash.setStatus(PmtActivity.RUNNING);
        flash.setTriggerType(PmtActivity.TRIGGER_GOODS);
        flash.setBenefitType(PmtActivity.BENEFIT_PRICE);
        flash.setBenefitAmountMinor(8000L);
        flash.setQuota(10);
        when(heads.selectOne(any())).thenReturn(flash);
        when(heads.selectList(any())).thenReturn(List.of(flash));
        scope(PmtActivityGoods.GOODS, "G1");
    }

    private void scope(String type, String ref) {
        var goods = new PmtActivityGoods();
        goods.setActivityNo("FLASH-1");
        goods.setScopeType(type);
        goods.setRefNo(ref);
        when(scopes.goods(any())).thenReturn(List.of(goods));
        when(scopes.goodsReferencing(any(), any(), anyCollection())).thenReturn(List.of(goods));
    }

    private void only(String type, String value) {
        var row = new PmtActivityAudience();
        row.setAudienceType(type);
        row.setAudienceValue(value);
        when(scopes.audience(any())).thenReturn(List.of(row));
    }

    private Offer offer(String userNo) {
        return service.evaluate("MAIN", "E1", "S1", userNo, "TWD", "FLASH-1", List.of(new Line("G1", "C1", 2, 9000)));
    }

    private Set<String> online(String userNo) {
        return service.flashOffers(userNo, List.of("G1")).keySet();
    }

    @Test
    void takesTheDifferenceToTheListPriceOffEveryPiece() {
        var offer = offer(null);
        assertThat(offer.amountMinor()).isEqualTo(2000);
        assertThat(offer.limitedPrice()).isTrue();
        assertThat(offer.orderOffer()).isFalse();
        // 特价 88.75 元、标价 90 元：每件减 1.25 元，取到整元减 1 元，两件减 2 元
        flash.setBenefitAmountMinor(8875L);
        assertThat(offer(null).amountMinor()).isEqualTo(200);
        // 特价不比标价低：没有减的
        flash.setBenefitAmountMinor(9000L);
        assertThat(offer(null)).isNull();
    }

    /** 判的是这一单的顾客；散客就是「不是会员的人」，与没登录的线上顾客一样 */
    @Test
    void theAudienceIsJudgedOnTheCustomerOfTheOrder() {
        assertThat(offer(null)).isNotNull();

        only(PmtActivityAudience.LEVEL, "GOLD");
        assertThat(offer("GOLD-MEMBER")).isNotNull();
        assertThat(offer("STRANGER")).isNull();
        assertThat(offer(null)).isNull();
        assertThat(online("GOLD-MEMBER")).containsExactly("G1");
        assertThat(online(null)).isEmpty();
        assertThatThrownBy(() -> service.apply("MAIN", "E1", "S1", "O1", "O1", "STRANGER", "TWD", "FLASH-1", 2000,
                List.of(new Line("G1", "C1", 2, 9000)))).isInstanceOf(BizException.class);

        only(PmtActivityAudience.NON_MEMBER, "");
        assertThat(offer("GOLD-MEMBER")).isNull();
        assertThat(offer("STRANGER")).isNotNull();
        assertThat(offer(null)).isNotNull();
        assertThat(online(null)).containsExactly("G1");
    }

    @Test
    void stopsWhenTheQuotaOrTheBudgetIsUsedUp() {
        flash.setQuotaUsed(10);
        assertThat(offer(null)).isNull();
        flash.setQuotaUsed(9);
        assertThat(offer(null)).isNotNull();
        flash.setBudgetMinor(1999L);
        assertThat(offer(null)).isNull();
    }

    /** 多规格商品一个价会拉平大小规格；没有点名商品的特价线上也不给 */
    @Test
    void onlyNamedGoodsWithOneSpecAreSoldAtTheLimitedPrice() {
        when(products.skuCounts(anyCollection())).thenReturn(Map.of("G1", 2));
        assertThat(offer(null)).isNull();
        when(products.skuCounts(anyCollection())).thenReturn(Map.of("G1", 1));
        assertThat(offer(null)).isNotNull();
        scope(PmtActivityGoods.ALL, "");
        assertThat(offer(null)).isNull();
        scope(PmtActivityGoods.CATEGORY, "C1");
        assertThat(offer(null)).isNull();
    }

    /** 成团价只在团里算；集单价线上按特价卖，柜台也是 */
    @Test
    void groupPricesAreNotLimitedPricesButCollectionPricesAre() {
        for (var trigger : Map.of(PmtActivity.TRIGGER_GOODS, true, "CUTOFF", true, PmtActivity.TRIGGER_GROUP, false).entrySet()) {
            flash.setTriggerType(trigger.getKey());
            assertThat(offer(null) != null).as(trigger.getKey()).isEqualTo(trigger.getValue());
            assertThat(online(null).contains("G1")).as(trigger.getKey()).isEqualTo(trigger.getValue());
            assertThat(service.limitedPrices("MAIN", "E1", "S1").contains("FLASH-1")).as(trigger.getKey())
                    .isEqualTo(trigger.getValue());
        }
        flash.setTriggerType(PmtActivity.TRIGGER_GOODS);
        flash.setBenefitType(PmtActivity.BENEFIT_CUT);
        assertThat(service.limitedPrices("MAIN", "E1", "S1")).isEmpty();
        assertThat(service.running("MAIN", "E1", "S1")).containsExactly("FLASH-1");
    }
}

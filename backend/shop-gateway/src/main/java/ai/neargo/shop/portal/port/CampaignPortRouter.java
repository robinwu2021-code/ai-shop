package ai.neargo.shop.portal.port;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.service.ActivityPricingService;
import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.spi.marketing.CounterCampaignContract;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.CustomerParty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 活动算价只走新模型（{@code pmt_activity}）。
 *
 * <p>老模型（{@code mkt_campaign}）按《TDD-活动与营销活动的合并》第②步下线（2026-12-03 用户确认）：
 * 新库按设计不建 {@code mkt_campaign}，原库也是 0 行；此前这里两套都查、同类取最优，新库上一查老表整笔就失败。
 * 老代码 {@code marketing.port.CampaignPortImpl} 先留着，第④步连同表一起删。
 *
 * <p><b>柜台</b>：柜台优惠原先只由老模型提供，新模型还不支持柜台活动（用户决定一起切，柜台活动迁移另写 TDD）。
 * 所以柜台求值是「没有活动」：照常规范化门店组与选择并封存（选中规则为空），显式选择任何活动都不可用，
 * 复核与提交只接受零优惠。新模型的柜台拒绝规则（不支持的选择、强制价格效果）照旧先跑。
 */
@Primary
@Component
public class CampaignPortRouter implements CampaignPort {

    private final ActivityPricingService promo;
    private final ObjectMapper json;

    public CampaignPortRouter(ActivityPricingService promo, ObjectMapper json) {
        this.promo = promo;
        this.json = json;
    }

    private MemberBookingCampaigns bookingCampaigns;

    @Autowired(required = false)
    public void setBookingCampaigns(MemberBookingCampaigns bookingCampaigns) {
        this.bookingCampaigns = bookingCampaigns;
    }

    @Override
    public Map<String, PriceOffer> bookingFlashOffers(String entity, String store, Collection<String> goodsNos) {
        if (bookingCampaigns == null) {
            return flashOffers(goodsNos);
        }
        if (!goodsNos.isEmpty()) {
            bookingCampaigns.requireNoApplicablePrices(entity, store);
        }
        return Map.of();
    }

    // ---- 柜台 ----

    @Override
    public List<AppliedActivity> counterCandidates(CustomerParty party, List<MerchantAmount> groups) {
        return counterCandidates(party, groups, Map.of()).candidates();
    }

    @Override
    public CounterCandidates counterCandidates(CustomerParty party, List<MerchantAmount> groups,
            Map<String, String> choices) {
        promo.rejectUnsupportedCounterChoices(groups, choices, System.currentTimeMillis());
        var canonical = CounterCampaignContract.canonicalGroups(groups);
        var normalized = CounterCampaignContract.normalizeChoices(canonical, choices);
        var choice = CounterCampaignContract.resolveChoices(canonical, normalized).getFirst();
        if ("EXPLICIT".equals(choice.mode())) {
            throw BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
        }
        CounterActivitySeal seal;
        try {
            seal = CounterCampaignContract.seal(json, party, canonical, normalized, List.of());
        } catch (RuntimeException failure) {
            throw BizException.of(ErrorCode.CHECKOUT_DEPENDENCY_UNAVAILABLE);
        }
        return new CounterCandidates(List.of(), Discount.none(), seal);
    }

    @Override
    public void requireCounterSelection(CustomerParty party, List<MerchantAmount> groups,
            Map<String, String> choices, CounterActivitySeal seal, Discount selected) {
        try {
            CounterCampaignContract.requireSelection(json, seal, party, groups, choices, selected);
        } catch (RuntimeException invalid) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        CounterCandidates current;
        try {
            current = counterCandidates(party, groups, choices);
        } catch (BizException failure) {
            if (failure.errorCode() == ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION
                    || failure.errorCode() == ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE) {
                throw BizException.of(ErrorCode.CHECKOUT_QUOTE_STALE);
            }
            throw failure;
        }
        if (!seal.equals(current.seal())) {
            throw BizException.of(ErrorCode.CHECKOUT_QUOTE_STALE);
        }
    }

    @Override
    public void requireCounterSelection(CustomerParty party, Discount selected) {
        if (party == null || !isNone(selected)) {
            throw BizException.of(ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION);
        }
    }

    @Override
    public Map<String, Long> counterFlashPrices(CustomerParty party, Collection<String> goodsNos) {
        if (party == null || goodsNos == null) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        promo.rejectUnsupportedCounterPriceEffects(goodsNos);
        return Map.of();
    }

    @Override
    public Map<String, GiftRule> counterGiftRules(CustomerParty party, Collection<String> goodsNos) {
        if (party == null || goodsNos == null) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        promo.rejectUnsupportedCounterPriceEffects(goodsNos);
        return Map.of();
    }

    /** 柜台没有活动可提交：只接受零优惠，带金额或活动行就是封存之外的东西。 */
    @Override
    public void commitCounter(CustomerParty party, String orderNo, Discount discount) {
        if (party == null || orderNo == null || !isNone(discount)) {
            throw BizException.of(ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION);
        }
    }

    private static boolean isNone(Discount discount) {
        return discount != null && discount.total() == 0
                && discount.shares().isEmpty() && discount.applied().isEmpty();
    }

    // ---- 普通单（C 端、商品展示） ----

    @Override
    public List<AppliedDiscount> appliedOf(String orderNo) {
        return promo.appliedOf(orderNo);
    }

    @Override
    public void release(String orderNo) {
        promo.release(orderNo);
    }

    @Override
    public Discount autoDiscount(List<MerchantAmount> groups) {
        return autoDiscount(groups, Map.of());
    }

    @Override
    public Discount autoDiscount(List<MerchantAmount> groups, Map<String, String> choices) {
        return CampaignPort.pick(candidates(groups), choices == null ? Map.of() : choices);
    }

    @Override
    public List<AppliedActivity> candidates(List<MerchantAmount> groups) {
        return promo.candidates(SecurityUtils.currentUserNoOrNull(), groups);
    }

    @Override
    public List<AppliedActivity> candidatesFor(String buyerNo, List<MerchantAmount> groups) {
        // Preserve promised effects long enough for the owner to reject unsupported rewards.
        // The ordinary retail API above retains its original capability filtering.
        var complete = groups.stream()
                .map(g -> new MerchantAmount(g.merchantNo(), g.goodsAmount(), g.goodsQty(), g.storeNo(),
                        g.lines(), true))
                .toList();
        return promo.candidates(buyerNo, complete);
    }

    @Override
    public List<ActivityTag> activityTags(String merchantNo) {
        return promo.activityTags(merchantNo);
    }

    /** 选中行必须都是新模型的活动；老模型已下线，别的活动号一律不认。 */
    @Override
    public void requireOrdinarySelection(String buyerNo, Discount selected) {
        if (selected.applied().stream().anyMatch(row -> !promo.ownsActivity(row.activityNo()))) {
            throw BizException.of(ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION);
        }
        promo.requireOrdinarySelection(buyerNo, selected);
    }

    @Override
    public void commit(String userNo, String orderNo, Discount discount) {
        promo.commit(userNo, orderNo, discount);
    }

    /** 一单一个活动扣一份，按活动号排序加锁。 */
    @Override
    public void commitItemBenefits(String userNo, String orderNo, List<ItemBenefitUse> uses) {
        if (uses == null || uses.isEmpty()) {
            return;
        }
        java.util.TreeMap<String, ItemBenefitUse> byActivity = new java.util.TreeMap<>();
        for (ItemBenefitUse use : uses) {
            if (use.activityNo() == null) continue;
            byActivity.merge(use.activityNo(), use, (first, next) -> new ItemBenefitUse(
                    first.goodsNo(), first.merchantNo(), first.gift(), first.activityNo(),
                    Math.addExact(first.amountMinor(), next.amountMinor())));
        }
        byActivity.forEach((act, use) -> promo.commitItemUsage(
                userNo, orderNo, act, use.merchantNo(), 1, use.amountMinor()));
    }

    @Override
    public long bonusPoints(String orderNo, String merchantNo) {
        return promo.bonusPoints(orderNo, merchantNo);
    }

    @Override
    public Map<String, Long> flashPrices(Collection<String> goodsNos) {
        Map<String, Long> out = new HashMap<>();
        flashOffers(goodsNos).forEach((goods, offer) -> out.put(goods, offer.priceMinor()));
        return out;
    }

    @Override
    public Map<String, Long> catalogFlashPrices(Collection<String> goodsNos, Collection<String> entityNos) {
        if (bookingCampaigns == null) {
            return flashPrices(goodsNos);
        }
        if (!goodsNos.isEmpty()) {
            bookingCampaigns.requireNoCatalogPrices(entityNos);
        }
        return Map.of();
    }

    @Override
    public Map<String, Long> flashPricesFor(String buyerNo, Collection<String> goodsNos) {
        Map<String, Long> out = new HashMap<>();
        flashOffersFor(buyerNo, goodsNos).forEach((goods, offer) -> out.put(goods, offer.priceMinor()));
        return out;
    }

    @Override
    public Map<String, PriceOffer> flashOffers(Collection<String> goodsNos) {
        return promo.flashOffers(SecurityUtils.currentUserNoOrNull(), goodsNos, Map.of(), false);
    }

    @Override
    public Map<String, PriceOffer> flashOffersFor(String buyerNo, Collection<String> goodsNos) {
        return promo.flashOffers(buyerNo, goodsNos, Map.of(), true);
    }

    @Override
    public Map<String, GiftRule> giftRules(Collection<String> goodsNos) {
        return giftRulesFor(SecurityUtils.currentUserNoOrNull(), goodsNos);
    }

    @Override
    public Map<String, GiftRule> giftRulesFor(String buyerNo, Collection<String> goodsNos) {
        return promo.giftRules(buyerNo, goodsNos);
    }
}

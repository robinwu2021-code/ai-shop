package ai.neargo.shop.portal.port;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.promotion.service.ActivityPricingService;
import ai.neargo.shop.spi.marketing.CampaignPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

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
 */
@Primary
@Component
public class CampaignPortRouter implements CampaignPort {

    private final ActivityPricingService promo;

    public CampaignPortRouter(ActivityPricingService promo) {
        this.promo = promo;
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
    public List<ActivityTag> activityTags(String merchantNo) {
        return promo.activityTags(merchantNo);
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
    public Map<String, PriceOffer> flashOffers(Collection<String> goodsNos) {
        return promo.flashOffers(SecurityUtils.currentUserNoOrNull(), goodsNos);
    }

    @Override
    public Map<String, GiftRule> giftRules(Collection<String> goodsNos) {
        return promo.giftRules(SecurityUtils.currentUserNoOrNull(), goodsNos);
    }
}

package ai.neargo.shop.promotion.service;

import ai.neargo.shop.spi.marketing.CampaignPort;

import ai.neargo.shop.spi.marketing.PosActivityPort.Line;
import ai.neargo.shop.spi.marketing.PosActivityPort.Use;
import java.util.Set;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 新模型活动在下单时的算价与扣量（P5）。
 *
 * <p><b>不直接实现 {@link CampaignPort}</b>，理由与券那边一样：老实现还在，
 * 两个 Bean 同时实现同一个 Port 会让注入点看运气。谁来接由 app 层的路由决定。
 *
 * <p><b>但与券的路由方式不同</b>：券按「这张券在哪张表」分流，活动不行 ——
 * 活动是按商家查出来的，新旧两套表里可能各有一个满减，各减一次就是**减两次**。
 * 所以路由那边按<b>同类取最优</b>合并（既有口径），而不是相加。
 */
public interface ActivityPricingService {
    Set<String> itemOffers(String tenant, List<String> activityNos);
    /** 柜台试算的只读求值，见 {@link ai.neargo.shop.spi.marketing.PosActivityPort#evaluate} */
    ai.neargo.shop.spi.marketing.PosActivityPort.Offer evaluate(String tenant, String entity, String store,
            String userNo, String currency, String activityNo,
            List<ai.neargo.shop.spi.marketing.PosActivityPort.Line> lines);
    /** 本店进行中的活动号，见 {@link ai.neargo.shop.spi.marketing.PosActivityPort#running} */
    List<String> running(String tenant, String entity, String store);
    Use apply(String tenant, String entity, String store, String orderNo, String subOrderNo,
            String userNo, String currency, String activityNo, long expectedMinor, List<Line> lines);

    /**
     * Reject unsupported scoped offers without evaluating cashier or fabricated guest audiences.
     */
    void rejectUnsupportedCounterChoices(
            List<CampaignPort.MerchantAmount> groups, Map<String, String> choices);

    void rejectUnsupportedCounterPriceEffects(Collection<String> goodsNos);

    /** A combined-owner evaluation supplies one captured wall clock after acquiring its durable fence. */
    void rejectUnsupportedCounterChoices(List<CampaignPort.MerchantAmount> groups,
            Map<String, String> choices, long ownerNowMillis);

    /** Mandatory purchased-goods effects remain forbidden for AUTO, NONE and explicit selections. */
    void rejectUnsupportedCounterPriceEffects(List<CampaignPort.MerchantAmount> groups, long ownerNowMillis);

    /** The same minimum-price algorithm checks only winning ordinary checkout price sources. */
    Map<String, Long> ordinaryFlashPrices(
            String buyerNo, Collection<String> goodsNos, Map<String, Long> competingPrices);

    /** Validate selected local activity rules and hold their roots when called by checkout. */
    void requireOrdinarySelection(String buyerNo, CampaignPort.Discount selected);

    /**
     * 按商家算自动优惠。
     *
     * @param userNo 买家。<b>受众判断要用它</b>：会员专享的活动对非会员不生效。
     *               为空（游客下单不存在，但接口要能答）时按「不是会员」处理
     */
    CampaignPort.Discount autoDiscount(String userNo, List<CampaignPort.MerchantAmount> groups);

    /** 商品页的活动标签（批 3）：这家店全主体、减钱类的进行中活动 */
    List<ai.neargo.shop.spi.marketing.CampaignPort.ActivityTag> activityTags(String merchantNo);

    /** 这个活动号是不是新模型的（路由把老模型的活动交给新模型记配额之前要先筛掉） */
    boolean ownsActivity(String activityNo);

    /** 每家店命中的全部活动（候选）。见实现上的注释 */
    List<ai.neargo.shop.spi.marketing.CampaignPort.AppliedActivity> candidates(
            String userNo, List<ai.neargo.shop.spi.marketing.CampaignPort.MerchantAmount> groups);

    /** 关单：把这一单占掉的配额与预算退回去（执行计划 B6）。幂等 */
    void release(String orderNo);

    /**
     * 这一单当时用上了哪些优惠（订单详情要显示依据）。
     * **读 `pmt_apply` 那几行，不按现在的规则重算** —— 规则可能早就改了。
     */
    java.util.List<CampaignPort.AppliedDiscount> appliedOf(String orderNo);

    /** 限时特价：这些商品此刻的活动价。只含命中的 */
    Map<String, Long> flashPrices(String userNo, Collection<String> goodsNos);

    /** Selected local price sources with the same ordinary-checkout trigger checks as the price engine. */
    Map<String, CampaignPort.PriceOffer> flashOffers(String userNo, Collection<String> goodsNos,
            Map<String, Long> competingPrices, boolean ordinary);

    /** 买赠：这些商品此刻的「买 N 送 M」。只含命中的 */
    Map<String, CampaignPort.GiftRule> giftRules(String userNo, Collection<String> goodsNos);

    /**
     * 限时特价：这些商品此刻<b>是哪个活动</b>给的价（与 {@link #flashPrices} 同一取法：取最低价那个）。
     * 下单扣特价的限量要知道扣哪个活动的。只含命中的。
     */
    Map<String, String> flashActivityOf(String userNo, Collection<String> goodsNos);

    /** 买赠：这些商品此刻是哪个活动在送（与 {@link #giftRules} 同一取法：送得最多那个）。只含命中的 */
    Map<String, String> giftActivityOf(String userNo, Collection<String> goodsNos);

    /**
     * 限时特价 / 买赠这一单用掉的份数。
     *
     * <p>这两种的优惠不在 {@code discounts.auto()} 里（特价改的是商品价、赠品是加行），于是从不走 {@link #commit}：
     * 保存时强制要求的限量（{@code ACTIVITY_QUOTA_REQUIRED}）此前从没被扣过，算价那边的
     * {@code hasQuotaLeft} 也就永远为真 —— 「限量 100 份」等于不限。
     *
     * <p>与 {@link #commit} 同一口径：<b>带条件的累加</b>（{@code quota_used + qty <= quota}），抢不到不抛、
     * 照样记一行标 {@code QUOTA_OVERRUN}；扣中的每一份记一行 {@code pmt_apply}（金额 0 —— 优惠在价里，
     * 不进订单优惠额），取消订单时 {@link #release} 按行退。同一单同一活动重复调用不重复扣。
     *
     * @param qty 份数。份 = 单（「份数」的界面口径），调用方一单一个活动传 1
     * @param amountMinor 冻结的实际让利，只占活动预算，不再进入订单抵扣金额
     * @return 扣中了没有（false = 超发）
     */
    boolean commitItemUsage(String userNo, String orderNo, String activityNo, String merchantNo,
            int qty, long amountMinor);

    /**
     * 下单之后扣限量。<b>带条件的 UPDATE</b>：
     * {@code quota_used + qty <= quota} 不成立时影响 0 行 —— 这一单没抢到最后一份。
     *
     * <p>扣不动<b>不抛异常</b>：订单已经按算价时的金额落库了，这时候翻脸会让用户
     * 付了钱却下不成单。记一条 WARN，让运营看到「超发了几份」——
     * 那是限量与并发之间必然存在的一点点重叠，而不是错误。
     */
    void commit(String userNo, String orderNo, CampaignPort.Discount discount);

    /**
     * 这一单在这家店用上的「自己组合」要额外送多少积分（原型 s11「送积分」）。
     * 读的是下单时落的优惠发生记录，已回退的不算。付款成功时随常规积分一起发（同一次发放、同一笔费用金）。
     */
    long bonusPoints(String orderNo, String merchantNo);
}

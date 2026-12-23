package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.marketing.PosActivityPort;
import ai.neargo.shop.trade.entity.OrdPriceQuote;
import ai.neargo.shop.trade.order.refund.policy.LineShares;
import ai.neargo.shop.trade.order.service.create.CheckoutDigests;
import ai.neargo.shop.trade.policy.PriceQuoteStatus;
import ai.neargo.shop.trade.service.CounterQuoteService;
import ai.neargo.shop.trade.service.CounterQuoteService.DiscountView;
import ai.neargo.shop.trade.service.CounterQuoteService.LineView;
import ai.neargo.shop.trade.service.CounterQuoteService.UnavailableView;
import ai.neargo.shop.trade.service.PosHoldService;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderService.AdjustmentCmd;
import ai.neargo.shop.trade.service.StoreOrderService.Quoted;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 门店订单的优惠怎么算（TDD-零售柜台服务端算价 §2、TDD-行业结账用活动和券 §2.2）：活动 → 券 → 整单优惠，再摊到行。
 * 零售柜台与行业结账（餐饮、美业）共用这一份，不在行业里另写算价。
 *
 * <p>只读：活动走 {@link PosActivityPort#evaluate}（与建单扣量同一段算法），券走 {@link CouponPort#allocate}；
 * 占用都在建单那一个事务里。
 */
final class StoreOrderBenefitPricing {
    /** 建单时记的活动事实版本：按报价建的单一律留事实，付清、取消时才认得出活动 */
    static final int FACTS_VERSION = 1;

    /**
     * 存在 {@code result_snapshot} 里的报价正文
     *
     * @param hold 来自哪张挂单的哪次认领；不是挂单来的为空
     */
    record Body(String memberNo, List<LineView> lines, List<DiscountView> discounts,
            List<UnavailableView> unavailable, PosHoldService.Claim hold) {
        Body(String memberNo, List<LineView> lines, List<DiscountView> discounts, List<UnavailableView> unavailable) {
            this(memberNo, lines, discounts, unavailable, null);
        }
    }

    /** @param activityMode 空 = 自动带出 */
    record Choice(String activityMode, List<String> activityNos, String couponNo) {}

    /** 整单优惠：在活动与券之后的金额上算，返回减多少，并把这一项记进 {@code discounts} */
    interface Manual {
        long off(long base, List<DiscountView> discounts);
    }

    /** @param payable 每行应付：先扣这一行的活动优惠，剩下的按比例摊券与整单优惠 —— 建单主干同一摊法 */
    record Priced(long goodsMinor, long activityMinor, long couponMinor, long manualMinor, long receivableMinor,
            long[] payable, List<DiscountView> discounts, List<UnavailableView> unavailable) {}

    private final PosActivityPort activities;
    private final CouponPort coupons;

    StoreOrderBenefitPricing(PosActivityPort activities, CouponPort coupons) {
        this.activities = activities;
        this.coupons = coupons;
    }

    Priced price(Scope scope, String userNo, String currency, BenefitCart cart, Choice choice, Manual manual) {
        if (choice.couponNo() != null && userNo == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        long[] amounts = cart.items().stream().mapToLong(BenefitCart.Item::amountMinor).toArray();
        var discounts = new ArrayList<DiscountView>();
        var unavailable = new ArrayList<UnavailableView>();
        long[] activityOff = activities(scope, userNo, currency, choice, cart, amounts, discounts, unavailable);
        long goodsMinor = Arrays.stream(amounts).reduce(0, Math::addExact);
        long activityMinor = Arrays.stream(activityOff).sum();
        long couponMinor = coupon(scope, choice.couponNo(), userNo, goodsMinor - activityMinor, discounts);
        long manualMinor = manual.off(goodsMinor - activityMinor - couponMinor, discounts);
        long receivable = goodsMinor - activityMinor - couponMinor - manualMinor;
        long[] remaining = new long[amounts.length];
        for (int i = 0; i < remaining.length; i++) remaining[i] = amounts[i] - activityOff[i];
        return new Priced(goodsMinor, activityMinor, couponMinor, manualMinor, receivable,
                LineShares.allocate(receivable, remaining), discounts, unavailable);
    }

    /**
     * 活动：单品类先（一行至多一个），整单类只在没被单品活动减过的行上算、至多一个（取减得最多的）。
     * 与建单主干执行活动的顺序和「让出已减的行」同一规矩，所以这里给的金额建单时原样重算得出来。
     *
     * @return 每行的活动优惠
     */
    private long[] activities(Scope scope, String userNo, String currency, Choice choice, BenefitCart cart,
            long[] amounts, List<DiscountView> discounts, List<UnavailableView> unavailable) {
        long[] off = new long[amounts.length];
        String mode = choice.activityMode() == null ? CounterQuoteService.ACTIVITY_AUTO : choice.activityMode();
        if (CounterQuoteService.ACTIVITY_NONE.equals(mode)) return off;
        boolean explicit = CounterQuoteService.ACTIVITY_EXPLICIT.equals(mode);
        List<String> candidates = explicit
                ? (choice.activityNos() == null ? List.<String>of()
                        : choice.activityNos().stream().distinct().sorted().toList())
                : activities.running(StoreOrderServiceImpl.TENANT, scope.entityNo(), scope.storeNo());
        var orderOffers = new ArrayList<String>();
        for (String no : candidates) {
            var offer = evaluate(scope, userNo, currency, no, cart, new long[off.length]);
            if (offer == null) {
                // 店员点名的活动用不上：整笔报错，不悄悄算一个没有它的价
                if (explicit) throw BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
            } else if (offer.orderOffer()) {
                orderOffers.add(no);
            } else if (!take(offer, off, amounts, discounts)) {
                skipped(explicit, no, unavailable);
            }
        }
        long[] taken = off.clone();
        PosActivityPort.Offer best = null;
        for (String no : orderOffers) {
            var offer = evaluate(scope, userNo, currency, no, cart, taken);
            if (offer != null && (best == null || offer.amountMinor() > best.amountMinor())) best = offer;
        }
        if (best != null && !take(best, off, amounts, discounts)) best = null;
        for (String no : orderOffers) {
            if (best == null || !no.equals(best.activityNo())) skipped(explicit, no, unavailable);
        }
        return off;
    }

    /** 能用但这一单没用上（与已生效的活动不同用）：点名的报错，自动带出的列给收银员看 */
    private static void skipped(boolean explicit, String activityNo, List<UnavailableView> unavailable) {
        if (explicit) throw BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
        unavailable.add(new UnavailableView(CounterQuoteService.DISCOUNT_ACTIVITY, activityNo,
                CounterQuoteService.REASON_EXCLUSIVE));
    }

    /** 求值结果的权重已合回订单行 */
    private PosActivityPort.Offer evaluate(Scope scope, String userNo, String currency, String activityNo,
            BenefitCart cart, long[] taken) {
        try {
            var offer = activities.evaluate(StoreOrderServiceImpl.TENANT, scope.entityNo(), scope.storeNo(), userNo,
                    currency, activityNo, cart.lines(taken));
            return offer == null ? null : new PosActivityPort.Offer(offer.activityNo(), offer.name(),
                    offer.amountMinor(), cart.weights(offer.weights()), offer.orderOffer());
        } catch (BizException unavailable) {
            if (unavailable.errorCode() != ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE) throw unavailable;
            return null;
        }
    }

    /** 把一个活动的优惠摊到行上；碰到已经被别的活动减过的行、或减得比行金额还多，就不用它 */
    private static boolean take(PosActivityPort.Offer offer, long[] off, long[] amounts, List<DiscountView> discounts) {
        long[] shares = LineShares.allocate(offer.amountMinor(), offer.weights());
        for (int i = 0; i < shares.length; i++) {
            if (shares[i] != 0 && (off[i] != 0 || shares[i] > amounts[i])) return false;
        }
        if (Arrays.stream(shares).sum() != offer.amountMinor()) return false;
        for (int i = 0; i < shares.length; i++) off[i] += shares[i];
        discounts.add(new DiscountView(CounterQuoteService.DISCOUNT_ACTIVITY, offer.activityNo(), offer.name(),
                offer.amountMinor()));
        return true;
    }

    /**
     * 券：按活动之后的金额算；只收商家自己出资的券（平台出资的要平台补差，门店订单没有这条结算）。
     * 券是店员点名的，用不上就整笔报错（券的主人回的也是 {@code COUPON_NOT_APPLICABLE}）。
     * 求值走 {@link CouponPort#allocate}，与商城下单是同一个只读求值：只算不占，占用在建单时的 {@code markUsed}。
     */
    private long coupon(Scope scope, String couponNo, String userNo, long base, List<DiscountView> discounts) {
        if (couponNo == null) return 0;
        var allocation = coupons.allocate(userNo, couponNo,
                List.of(new CouponPort.MerchantAmount(scope.entityNo(), base, scope.storeNo())));
        if (!allocation.byMerchant() || allocation.totalDiscount() <= 0 || allocation.totalDiscount() > base)
            throw BizException.of(ErrorCode.COUPON_NOT_APPLICABLE);
        discounts.add(new DiscountView(CounterQuoteService.DISCOUNT_COUPON, couponNo, allocation.title(),
                allocation.totalDiscount()));
        return allocation.totalDiscount();
    }

    // ------------------------------------------------------------------ 报价 → 库里那一行、建单命令

    /** 一张可用的报价行（{@link CounterQuoteService#SOURCE_TYPE}）；{@code caller} 记是哪个行业的单 */
    static OrdPriceQuote row(Scope scope, String caller, String userNo, String clientOrderNo, String currency,
            Priced priced, String snapshot, long ttlSeconds) {
        var row = new OrdPriceQuote();
        row.setTenantNo(StoreOrderServiceImpl.TENANT);
        row.setQuoteNo(BizKey.next("PQ"));
        row.setEntityNo(scope.entityNo());
        row.setStoreNo(scope.storeNo());
        row.setSubjectNo(userNo);
        row.setIndustryCode(caller);
        row.setSourceSystem(CounterQuoteService.SOURCE_SYSTEM);
        row.setSourceType(CounterQuoteService.SOURCE_TYPE);
        row.setSourceNo(clientOrderNo);
        row.setChannel(CounterQuoteService.CHANNEL);
        row.setQuotePhase(CounterQuoteService.PHASE);
        row.setCurrency(currency);
        row.setEngineSpecVersion(CounterQuoteService.ENGINE);
        row.setSchemaVersion(FACTS_VERSION);
        row.setResultSnapshot(snapshot);
        row.setEconomicsHash(CheckoutDigests.hash(String.join("|", clientOrderNo, currency, snapshot)));
        row.setGoodsMinor(priced.goodsMinor());
        row.setActivityDiscountMinor(priced.activityMinor());
        row.setCouponDiscountMinor(priced.couponMinor());
        row.setManualDiscountMinor(priced.manualMinor());
        row.setReceivableMinor(priced.receivableMinor());
        row.setRemainingDueMinor(priced.receivableMinor());
        row.setStatus(PriceQuoteStatus.ACTIVE);
        row.setExpiresAt(now().plusSeconds(ttlSeconds));
        return row;
    }

    static List<AdjustmentCmd> adjustments(List<DiscountView> discounts) {
        return discounts.stream().map(discount -> switch (discount.kind()) {
            case CounterQuoteService.DISCOUNT_ACTIVITY -> new AdjustmentCmd(StoreOrderService.ADJUSTMENT_ACTIVITY,
                    discount.name(), -discount.amountMinor(), discount.refNo());
            case CounterQuoteService.DISCOUNT_COUPON -> new AdjustmentCmd(StoreOrderService.ADJUSTMENT_COUPON,
                    discount.name(), -discount.amountMinor());
            default -> new AdjustmentCmd(StoreOrderService.ADJUSTMENT_DISCOUNT, discount.name(),
                    -discount.amountMinor());
        }).toList();
    }

    static Quoted quoted(String quoteNo, List<DiscountView> discounts) {
        return new Quoted(quoteNo, discounts.stream()
                .filter(d -> CounterQuoteService.DISCOUNT_COUPON.equals(d.kind()))
                .map(DiscountView::refNo).findFirst().orElse(null));
    }

    static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }
}

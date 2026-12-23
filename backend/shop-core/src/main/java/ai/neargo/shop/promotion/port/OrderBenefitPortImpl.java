package ai.neargo.shop.promotion.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashStepPolicy;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.ProportionalShares;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.marketing.PosActivityPort;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;
import org.springframework.stereotype.Component;

/**
 * 一张门店订单的优惠怎么排（TDD-试算与报价统一 §3.3）：单品活动一行至多一个；整单活动至多一个，只在没被单品活动减过的行上算；
 * 券按活动之后的金额算，至多一张。
 *
 * <p>一个活动、一张券各减多少，还是 {@link PosActivityPort}、{@link CouponPort} 那两段算法；这里只管先后、取舍与摊到行。
 * 试算与占用走同一段摊法，建单后每行减多少就是试算时给的。
 */
@Component
public class OrderBenefitPortImpl implements OrderBenefitPort {
    private final PosActivityPort activities;
    private final CouponPort coupons;
    private final CashSteps cashSteps;

    public OrderBenefitPortImpl(PosActivityPort activities, CouponPort coupons, CashSteps cashSteps) {
        this.activities = activities;
        this.coupons = coupons;
        this.cashSteps = cashSteps;
    }

    // ------------------------------------------------------------------ 试算

    @Override
    public Result evaluate(Cart cart, Choice choice) {
        if (choice.couponNo() != null && cart.userNo() == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        long step = cashSteps.of(cart.currency());
        var goods = new BenefitCart(cart.lines());
        long[] left = goods.amounts();
        var applied = new ArrayList<Applied>();
        var unused = new ArrayList<String>();
        if (choice.activityMode() != ActivityMode.NONE) activities(cart, choice, goods, step, left, applied, unused);
        if (choice.couponNo() != null) applied.add(coupon(cart, choice.couponNo(), step, left));
        return new Result(applied, unused);
    }

    /** @param left 每行还剩多少，用上一个就减掉 */
    private void activities(Cart cart, Choice choice, BenefitCart goods, long step, long[] left, List<Applied> applied,
            List<String> unused) {
        boolean explicit = choice.activityMode() == ActivityMode.EXPLICIT;
        List<String> candidates = !explicit ? activities.running(cart.tenantNo(), cart.entityNo(), cart.storeNo())
                : choice.activityNos() == null ? List.of() : choice.activityNos().stream().distinct().sorted().toList();
        long[] off = new long[left.length];
        var orderOffers = new ArrayList<String>();
        for (String no : candidates) {
            var offer = evaluate(cart, no, goods.lines());
            if (offer == null) {
                // 店员点名的活动用不上：整笔报错，不悄悄算一个没有它的价
                if (explicit) throw unavailable();
            } else if (offer.orderOffer()) {
                orderOffers.add(no);
            } else if (!take(offer, goods, step, off, left, applied)) {
                skipped(explicit, no, unused);
            }
        }
        // 整单活动取减得最多的；一样多留先遇到的
        var yielded = goods.lines(off);
        PosActivityPort.Offer best = null;
        for (String no : orderOffers) {
            var offer = evaluate(cart, no, yielded);
            if (offer != null && (best == null || offer.amountMinor() > best.amountMinor())) best = offer;
        }
        if (best != null && !take(best, goods, step, off, left, applied)) best = null;
        for (String no : orderOffers) {
            if (best == null || !no.equals(best.activityNo())) skipped(explicit, no, unused);
        }
    }

    private PosActivityPort.Offer evaluate(Cart cart, String activityNo, List<PosActivityPort.Line> lines) {
        try {
            return activities.evaluate(cart.tenantNo(), cart.entityNo(), cart.storeNo(), cart.userNo(), cart.currency(),
                    activityNo, lines);
        } catch (BizException refused) {
            if (refused.errorCode() != ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE) throw refused;
            return null;
        }
    }

    /** 把一个活动摊到行上；碰到已经被别的活动减过的行、或减得比行金额还多，就不用它 */
    private static boolean take(PosActivityPort.Offer offer, BenefitCart goods, long step, long[] off, long[] left,
            List<Applied> applied) {
        long[] shares = ProportionalShares.allocate(offer.amountMinor(), goods.weights(offer.weights()), step);
        if (!fits(shares, off, left) || Arrays.stream(shares).sum() != offer.amountMinor()) return false;
        subtract(shares, off, left);
        applied.add(new Applied(offer.orderOffer() ? Kind.ORDER_ACTIVITY : Kind.ITEM_ACTIVITY, offer.activityNo(),
                offer.name(), Funder.MERCHANT, offer.versionNo(), offer.amountMinor(), boxed(shares)));
        return true;
    }

    /** 能用但这一单没用上（与已生效的活动不同用）：点名的报错，自动带出的列给收银员看 */
    private static void skipped(boolean explicit, String activityNo, List<String> unused) {
        if (explicit) throw unavailable();
        unused.add(activityNo);
    }

    /**
     * 券：按活动之后的金额算；只收商家自己出资的（平台出资的要平台补差，门店订单没有这条结算）。
     * 券是店员点名的，用不上就整笔报错。求值与商城下单同一个，那边不带币种，所以落到步长在这里取。
     */
    private Applied coupon(Cart cart, String couponNo, long step, long[] left) {
        long base = Arrays.stream(left).sum();
        var allocation = coupons.allocate(cart.userNo(), couponNo,
                List.of(new CouponPort.MerchantAmount(cart.entityNo(), base, cart.storeNo())));
        long off = CashStepPolicy.floor(allocation.totalDiscount(), step);
        if (!allocation.byMerchant() || off <= 0 || off > base) throw BizException.of(ErrorCode.COUPON_NOT_APPLICABLE);
        return new Applied(Kind.COUPON, couponNo, allocation.title(), Funder.MERCHANT, null, off,
                boxed(couponShares(off, base, left, step)));
    }

    /**
     * 券摊到行：先摊剩下要付的，行金额减它就是券的份额。只用券的单因此与零售摊的行实付一分不差；
     * 直接摊券的话，两次各自补余数，会差一个步长。
     */
    private static long[] couponShares(long off, long base, long[] left, long step) {
        long[] due = ProportionalShares.allocate(base - off, left, step);
        long[] shares = new long[left.length];
        for (int i = 0; i < shares.length; i++) shares[i] = left[i] - due[i];
        return shares;
    }

    // ------------------------------------------------------------------ 占用、放回

    @Override
    public List<Occupied> occupy(String storeOrderNo, Cart cart, List<Pick> picks) {
        long step = cashSteps.of(cart.currency());
        var goods = new BenefitCart(cart.lines());
        long[] left = goods.amounts();
        var out = new ArrayList<>(occupyActivities(storeOrderNo, cart, goods,
                picks.stream().filter(p -> !p.coupon()).toList(), step, left));
        var chosen = picks.stream().filter(Pick::coupon).toList();
        if (chosen.isEmpty()) return out;
        if (chosen.size() > 1 || cart.userNo() == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        var coupon = chosen.getFirst();
        long[] shares = couponShares(coupon.amountMinor(), Arrays.stream(left).sum(), left, step);
        // 锁着券行再判一次可用：同一张券已被另一张未取消的单占着，这里回 COUPON_NOT_APPLICABLE，整单回滚
        coupons.markUsed(cart.userNo(), coupon.benefitNo(), storeOrderNo, new CouponPort.Allocation(coupon.amountMinor(),
                true, List.of(new CouponPort.MerchantDiscount(cart.entityNo(), coupon.amountMinor(), cart.storeNo()))));
        out.add(new Occupied(Kind.COUPON, coupon.benefitNo(), coupon.benefitNo(), null, boxed(left), boxed(shares)));
        return out;
    }

    private List<Occupied> occupyActivities(String storeOrderNo, Cart cart, BenefitCart goods, List<Pick> picks,
            long step, long[] left) {
        // 按活动号排：几张单同时占时加锁次序一致。单品类先占，与试算的先后相同
        var sorted = picks.stream().sorted(Comparator.comparing(Pick::benefitNo)).toList();
        Set<String> itemOffers = sorted.size() < 2 ? Set.of()
                : activities.itemOffers(cart.tenantNo(), sorted.stream().map(Pick::benefitNo).toList());
        long[] off = new long[left.length];
        boolean orderOffer = false;
        var out = new ArrayList<Occupied>();
        for (var pick : sorted.stream().sorted(Comparator.comparing(p -> !itemOffers.contains(p.benefitNo()))).toList()) {
            var use = activities.apply(cart.tenantNo(), cart.entityNo(), cart.storeNo(), storeOrderNo, storeOrderNo,
                    cart.userNo(), cart.currency(), pick.benefitNo(), pick.amountMinor(),
                    itemOffers.contains(pick.benefitNo()) ? goods.lines() : goods.lines(off));
            if (use.orderOffer() && orderOffer) throw unavailable();
            orderOffer |= use.orderOffer();
            long[] weights = goods.weights(use.weights());
            long[] shares = ProportionalShares.allocate(pick.amountMinor(), weights, step);
            if (!fits(shares, off, left)) throw unavailable();
            subtract(shares, off, left);
            out.add(new Occupied(use.orderOffer() ? Kind.ORDER_ACTIVITY : Kind.ITEM_ACTIVITY, pick.benefitNo(),
                    use.applyNo(), use.versionNo(), boxed(weights), boxed(shares)));
        }
        return out;
    }

    @Override
    public void releaseActivities(String storeOrderNo) {
        activities.cancel(storeOrderNo);
    }

    @Override
    public void releaseCoupon(String storeOrderNo) {
        coupons.release(storeOrderNo);
    }

    // ------------------------------------------------------------------ helpers

    /** 一行至多一个活动，减额不超过行金额 */
    private static boolean fits(long[] shares, long[] off, long[] left) {
        for (int i = 0; i < shares.length; i++) {
            if (shares[i] != 0 && (off[i] != 0 || shares[i] > left[i])) return false;
        }
        return true;
    }

    private static void subtract(long[] shares, long[] off, long[] left) {
        for (int i = 0; i < shares.length; i++) {
            off[i] += shares[i];
            left[i] -= shares[i];
        }
    }

    private static List<Long> boxed(long[] values) {
        return LongStream.of(values).boxed().toList();
    }

    private static BizException unavailable() {
        return BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
    }
}

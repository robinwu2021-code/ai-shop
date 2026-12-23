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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.springframework.stereotype.Component;

/**
 * 一张门店订单的优惠怎么排（TDD-试算与报价统一 §3.3、§6.5）：单品活动（限时特价、买赠）一行至多一个；整单活动至多一个，只在没被单品活动减过的行上算；
 * 券按活动之后的金额算，至多一张。店员改过价的行不参加单品活动，按改后的价参加整单活动与券（§9 Q10）。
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
        activities(cart, choice, goods, step, left, applied, unused);
        if (choice.couponNo() != null) applied.add(coupon(cart, choice.couponNo(), step, left));
        return new Result(applied, unused);
    }

    /** @param left 每行还剩多少，用上一个就减掉 */
    private void activities(Cart cart, Choice choice, BenefitCart goods, long step, long[] left, List<Applied> applied,
            List<String> unused) {
        boolean explicit = choice.activityMode() == ActivityMode.EXPLICIT;
        List<String> candidates = switch (choice.activityMode()) {
            case AUTO -> activities.running(cart.tenantNo(), cart.entityNo(), cart.storeNo());
            case EXPLICIT -> choice.activityNos() == null ? List.of()
                    : choice.activityNos().stream().distinct().sorted().toList();
            case NONE -> List.of();
        };
        long[] off = new long[left.length];
        var itemOffers = new ArrayList<PosActivityPort.Offer>();
        var orderOffers = new ArrayList<String>();
        for (String no : candidates) {
            var offer = offered(cart, no, goods);
            if (offer == null) {
                // 店员点名的活动用不上：整笔报错，不悄悄算一个没有它的价
                if (explicit) throw unavailable();
            } else if (offer.orderOffer()) {
                orderOffers.add(no);
            } else {
                itemOffers.add(offer);
            }
        }
        for (String no : items(cart, itemOffers, goods, step, off, left, applied)) skipped(explicit, no, unused);
        if (choice.activityMode() != ActivityMode.AUTO) taggedPrices(cart, candidates, goods, step, off, left, applied);
        // 整单活动取减得最多的；一样多留先遇到的
        var yielded = goods.lines(off);
        PosActivityPort.Offer best = null;
        for (String no : orderOffers) {
            var offer = evaluate(cart, no, yielded);
            if (offer != null && (best == null || offer.amountMinor() > best.amountMinor())) best = offer;
        }
        var used = best == null ? null : take(best, goods, step, off, left);
        if (used != null) applied.add(used);
        for (String no : orderOffers) {
            if (used == null || !no.equals(used.benefitNo())) skipped(explicit, no, unused);
        }
    }

    /**
     * 一个活动在这一车上能减多少。店员改过价的行不给单品活动看，免得它在改后的价上再减、或凑进买赠的件数；
     * 整单活动看整车。是哪一类要求过值才知道，所以先藏起改过价的行问一次。
     */
    private PosActivityPort.Offer offered(Cart cart, String activityNo, BenefitCart goods) {
        if (cart.lines().stream().noneMatch(Line::repriced)) return evaluate(cart, activityNo, goods.lines());
        var item = evaluate(cart, activityNo, goods.only(i -> !cart.lines().get(i).repriced()));
        if (item != null && !item.orderOffer()) return item;
        var whole = evaluate(cart, activityNo, goods.lines());
        return whole != null && whole.orderOffer() ? whole : null;
    }

    /**
     * 单品优惠分到行，一行至多一项：同一行有几个限时特价取减得最多的（一样多留先遇到的）；特价碰上买赠，这一行也取减得多的
     * （一样多给特价）；买赠之间先到先得，后面的整个不用。
     *
     * @return 能减、但没有分到行的活动号
     */
    private List<String> items(Cart cart, List<PosActivityPort.Offer> offers, BenefitCart goods, long step, long[] off,
            long[] left, List<Applied> applied) {
        var priced = new PosActivityPort.Offer[left.length];
        long[] cut = new long[left.length];
        for (var offer : offers) {
            if (!offer.limitedPrice()) continue;
            long[] weights = goods.weights(offer.weights());
            for (int i = 0; i < cut.length; i++) {
                if (off[i] != 0 || weights[i] <= cut[i]) continue;
                cut[i] = weights[i];
                priced[i] = offer;
            }
        }
        var used = new HashMap<String, Applied>();
        for (var offer : offers) {
            if (offer.limitedPrice()) continue;
            long[] weights = goods.weights(offer.weights());
            assign(cart, offer, i -> weights[i] > cut[i], goods, step, off, left, used);
        }
        for (var offer : offers) {
            if (offer.limitedPrice()) {
                assign(cart, offer, i -> priced[i] == offer && off[i] == 0, goods, step, off, left, used);
            }
        }
        var skipped = new ArrayList<String>();
        for (var offer : offers) {
            var item = used.get(offer.activityNo());
            if (item == null) skipped.add(offer.activityNo());
            else applied.add(item);
        }
        return skipped;
    }

    /** 这个活动只减分给它的行；比原来能减的少了，就只拿这几行重新求值 */
    private void assign(Cart cart, PosActivityPort.Offer offer, IntPredicate given, BenefitCart goods, long step,
            long[] off, long[] left, Map<String, Applied> used) {
        long[] weights = goods.weights(offer.weights());
        var reached = IntStream.range(0, weights.length).filter(i -> weights[i] > 0).boxed().toList();
        var lines = reached.stream().filter(given::test).toList();
        if (lines.isEmpty()) return;
        var mine = lines.size() == reached.size() ? offer
                : evaluate(cart, offer.activityNo(), goods.only(lines::contains));
        var item = mine == null ? null : take(mine, goods, step, off, left);
        if (item != null) used.put(offer.activityNo(), item);
    }

    /**
     * 限时特价是价签上的价：店员点名活动、不用活动时，按标价卖的行照样给（TDD-试算与报价统一 §6.5）。
     * 点名的先给，已经减过的行不再给；{@code asked} 里的已经算过，一单一个活动只占一次。
     */
    private void taggedPrices(Cart cart, List<String> asked, BenefitCart goods, long step, long[] off, long[] left,
            List<Applied> applied) {
        var lines = IntStream.range(0, off.length).filter(i -> cart.lines().get(i).listPriced() && off[i] == 0).boxed()
                .toList();
        if (lines.isEmpty()) return;
        var offers = activities.limitedPrices(cart.tenantNo(), cart.entityNo(), cart.storeNo()).stream()
                .filter(no -> !asked.contains(no)).map(no -> evaluate(cart, no, goods.only(lines::contains)))
                .filter(Objects::nonNull).toList();
        items(cart, offers, goods, step, off, left, applied);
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

    /** 把一个活动摊到行上；碰到已经被别的活动减过的行、或减得比行金额还多，就不用它，回空 */
    private static Applied take(PosActivityPort.Offer offer, BenefitCart goods, long step, long[] off, long[] left) {
        long[] shares = ProportionalShares.allocate(offer.amountMinor(), goods.weights(offer.weights()), step);
        if (!fits(shares, off, left) || Arrays.stream(shares).sum() != offer.amountMinor()) return null;
        subtract(shares, off, left);
        return new Applied(offer.orderOffer() ? Kind.ORDER_ACTIVITY : Kind.ITEM_ACTIVITY, offer.activityNo(),
                offer.name(), Funder.MERCHANT, offer.versionNo(), offer.amountMinor(), boxed(shares));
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
                    pick.lines() != null ? goods.only(pick.lines()::contains)
                            : itemOffers.contains(pick.benefitNo()) ? goods.lines() : goods.lines(off));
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

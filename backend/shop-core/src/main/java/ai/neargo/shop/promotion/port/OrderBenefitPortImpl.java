package ai.neargo.shop.promotion.port;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashStepPolicy;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.ProportionalShares;
import ai.neargo.shop.promotion.service.OrderActivityService;
import ai.neargo.shop.spi.marketing.ActivityRefusal;
import ai.neargo.shop.spi.marketing.ActivityRefusal.Reason;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.member.MemberQueryPort;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.springframework.stereotype.Component;

/**
 * 一张门店订单的优惠怎么排（TDD-试算与报价统一 §3.3、§6.5）：单品活动（限时特价、买赠）一行至多一个；整单活动至多一个，只在没被单品活动减过的行上算；
 * 券按活动之后的金额算，至多一张。店员改过价的行不参加单品活动，按改后的价参加整单活动与券（§9 Q10）。
 * 会员价是单品优惠里的一项（{@link MemberPriceOffer}）；会员带、不带它各算一遍，取应收低的，一样就不带（§6.10）。
 *
 * <p>一个活动、一张券各减多少，还是 {@link OrderActivityService}、{@link CouponPort} 那两段算法；这里只管先后、取舍与摊到行。
 * 试算与占用走同一段摊法，建单后每行减多少就是试算时给的。
 */
@Component
public class OrderBenefitPortImpl implements OrderBenefitPort {
    private final OrderActivityService activities;
    private final CouponPort coupons;
    private final CashSteps cashSteps;
    private final MemberQueryPort members;
    private final CheckoutBenefits online;

    public OrderBenefitPortImpl(OrderActivityService activities, CouponPort coupons, CashSteps cashSteps,
            MemberQueryPort members) {
        this.activities = activities;
        this.coupons = coupons;
        this.cashSteps = cashSteps;
        this.members = members;
        this.online = new CheckoutBenefits(activities, coupons, cashSteps, members);
    }

    // ------------------------------------------------------------------ 试算

    @Override
    public Result evaluate(Cart cart, Choice choice) {
        if (choice.couponNo() != null && cart.userNo() == null) {
            throw cart.memberWithoutAccount() ? new BizDetailedException(ErrorCode.COUPON_NOT_APPLICABLE,
                    Map.of("reason", Reason.MEMBER_ACCOUNT_REQUIRED.name())) : BizException.of(ErrorCode.BAD_REQUEST);
        }
        long step = cashSteps.of(cart.currency());
        var plain = price(cart, choice, null, step);
        var member = MemberPriceOffer.of(members, cart, i -> true, step);
        if (member == null) return plain;
        var discounted = unlessUnusable(() -> price(cart, choice, member, step));
        return discounted != null && off(discounted) > off(plain) ? discounted : plain;
    }

    private static long off(Result result) {
        return result.applied().stream().mapToLong(Applied::amountMinor).sum();
    }

    /** 带上会员价以后点名的活动、券用不上了：这一种算法不成立，不算整笔报错 */
    static <T> T unlessUnusable(Supplier<T> priced) {
        try {
            return priced.get();
        } catch (BizException refused) {
            if (refused.errorCode() != ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE
                    && refused.errorCode() != ErrorCode.COUPON_NOT_APPLICABLE) throw refused;
            return null;
        }
    }

    /** @param member 不带会员价为空 */
    private Result price(Cart cart, Choice choice, MemberPriceOffer member, long step) {
        var goods = new BenefitCart(cart.lines());
        long[] left = goods.amounts();
        var applied = new ArrayList<Applied>();
        var unused = new ArrayList<String>();
        activities(cart, choice, member, goods, step, left, applied, unused);
        if (choice.couponNo() != null) applied.add(coupon(cart, choice.couponNo(), step, goods.couponable(left)));
        return new Result(applied, unused);
    }

    /** @param left 每行还剩多少，用上一个就减掉 */
    private void activities(Cart cart, Choice choice, MemberPriceOffer member, BenefitCart goods, long step, long[] left,
            List<Applied> applied, List<String> unused) {
        boolean explicit = choice.activityMode() == ActivityMode.EXPLICIT;
        List<String> candidates = switch (choice.activityMode()) {
            case AUTO -> activities.running(cart.tenantNo(), cart.entityNo(), cart.storeNo());
            case EXPLICIT -> choice.activityNos() == null ? List.of()
                    : choice.activityNos().stream().distinct().sorted().toList();
            case NONE -> List.of();
        };
        long[] off = new long[left.length];
        var itemOffers = new ArrayList<OrderActivityService.Offer>();
        var orderOffers = new ArrayList<String>();
        // 店员点名的活动用不上：整笔报错并说清每一个为什么，不悄悄算一个没有它的价
        var refused = new LinkedHashMap<String, ActivityRefusal>();
        for (String no : candidates) {
            var offer = offered(cart, no, goods);
            if (offer == null) {
                if (explicit) refused.put(no, whyNotOffered(cart, no, goods));
            } else if (offer.orderOffer()) {
                orderOffers.add(no);
            } else {
                itemOffers.add(offer);
            }
        }
        // 能用但这一单没用上：点名的报错，自动带出的列给收银员看
        boolean auto = choice.activityMode() == ActivityMode.AUTO;
        for (String no : items(cart, itemOffers, auto ? member : null, goods, step, off, left, applied)) {
            if (explicit) refused.put(no, taken(off));
            else unused.add(no);
        }
        if (!auto) taggedPrices(cart, candidates, member, goods, step, off, left, applied);
        // 整单活动取减得最多的；一样多留先遇到的
        var yielded = goods.lines(off);
        OrderActivityService.Offer best = null;
        var outOfReach = new HashSet<String>();
        for (String no : orderOffers) {
            var offer = evaluate(cart, no, yielded);
            if (offer == null) outOfReach.add(no);
            if (offer != null && (best == null || offer.amountMinor() > best.amountMinor())) best = offer;
        }
        var used = best == null ? null : take(best, goods, step, off, left);
        if (used != null) applied.add(used);
        for (String no : orderOffers) {
            if (used != null && no.equals(used.benefitNo())) continue;
            if (!explicit) unused.add(no);
            else if (!outOfReach.contains(no)) refused.put(no, ActivityRefusal.of(used == null ? Reason.UNKNOWN : Reason.EXCLUSIVE));
            // 整车够得上、让出单品优惠的行之后够不上；没到门槛的把差多少带上
            else refused.put(no, known(refusal(cart, no, yielded)).because(taken(off).reason()));
        }
        if (!refused.isEmpty()) throw unavailable(refused);
    }

    /** 单品优惠把行占走了；一行都没占，就不是这个原因 */
    private static ActivityRefusal taken(long[] off) {
        return ActivityRefusal.of(Arrays.stream(off).anyMatch(o -> o > 0) ? Reason.LINES_HAVE_ITEM_OFFER : Reason.UNKNOWN);
    }

    /** {@link #offered} 给空时为什么：没有改价这回事就用得上的，是被改价挡的 */
    private ActivityRefusal whyNotOffered(Cart cart, String activityNo, BenefitCart goods) {
        boolean onlyRepriced = cart.lines().stream().anyMatch(Line::repriced)
                && evaluate(cart, activityNo, goods.lines()) != null;
        return onlyRepriced ? ActivityRefusal.of(Reason.LINES_REPRICED) : known(refusal(cart, activityNo, goods.lines()));
    }

    private static ActivityRefusal known(ActivityRefusal why) {
        return why == null ? ActivityRefusal.of(Reason.UNKNOWN) : why;
    }

    /**
     * 一个活动在这一车上能减多少。店员改过价的行不给单品活动看，免得它在改后的价上再减、或凑进买赠的件数；
     * 整单活动看整车。是哪一类要求过值才知道，所以先藏起改过价的行问一次。
     */
    private OrderActivityService.Offer offered(Cart cart, String activityNo, BenefitCart goods) {
        if (cart.lines().stream().noneMatch(Line::repriced)) return evaluate(cart, activityNo, goods.lines());
        var item = evaluate(cart, activityNo, goods.only(i -> !cart.lines().get(i).repriced()));
        if (item != null && !item.orderOffer()) return item;
        var whole = evaluate(cart, activityNo, goods.lines());
        return whole != null && whole.orderOffer() ? whole : null;
    }

    /**
     * 单品优惠分到行，一行至多一项：同一行有几个限时特价取减得最多的（一样多留先遇到的）；特价碰上买赠，这一行也取减得多的
     * （一样多给特价）；买赠之间先到先得，后面的整个不用。会员价也取减得多的，一样多时排在特价、买赠之后。
     *
     * @param member 不给会员价为空
     * @return 能减、但没有分到行的活动号
     */
    private List<String> items(Cart cart, List<OrderActivityService.Offer> offers, MemberPriceOffer member, BenefitCart goods,
            long step, long[] off, long[] left, List<Applied> applied) {
        long[] mine = member == null ? new long[left.length] : member.off();
        var priced = new OrderActivityService.Offer[left.length];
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
            assign(cart, offer, i -> weights[i] > cut[i] && weights[i] >= mine[i], goods, step, off, left, used);
        }
        for (var offer : offers) {
            if (offer.limitedPrice()) {
                assign(cart, offer, i -> priced[i] == offer && off[i] == 0 && cut[i] >= mine[i], goods, step,
                        off, left, used);
            }
        }
        var skipped = new ArrayList<String>();
        for (var offer : offers) {
            var item = used.get(offer.activityNo());
            if (item == null) skipped.add(offer.activityNo());
            else applied.add(item);
        }
        var discounted = member == null ? null : member.applied(i -> off[i] == 0);
        if (discounted != null) {
            subtract(unboxed(discounted.lineMinor()), off, left);
            applied.add(discounted);
        }
        return skipped;
    }

    /** 这个活动只减分给它的行；比原来能减的少了，就只拿这几行重新求值 */
    private void assign(Cart cart, OrderActivityService.Offer offer, IntPredicate given, BenefitCart goods, long step,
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
     * 限时特价是价签上的价、会员价是对这个人的价：店员点名活动、不用活动时，按标价卖的行照样给（TDD-试算与报价统一 §6.5、§6.10）。
     * 点名的先给，已经减过的行不再给；{@code asked} 里的已经算过，一单一个活动只占一次。
     */
    private void taggedPrices(Cart cart, List<String> asked, MemberPriceOffer member, BenefitCart goods, long step,
            long[] off, long[] left, List<Applied> applied) {
        var lines = IntStream.range(0, off.length).filter(i -> cart.lines().get(i).listPriced() && off[i] == 0).boxed()
                .toList();
        if (lines.isEmpty()) return;
        var offers = activities.limitedPrices(cart.tenantNo(), cart.entityNo(), cart.storeNo()).stream()
                .filter(no -> !asked.contains(no)).map(no -> evaluate(cart, no, goods.only(lines::contains)))
                .filter(Objects::nonNull).toList();
        items(cart, offers, member, goods, step, off, left, applied);
    }

    @Override
    public List<String> accountOnly(String tenantNo, List<String> activityNos) {
        return activityNos == null || activityNos.isEmpty() ? List.of() : activities.accountOnly(tenantNo, activityNos);
    }

    /**
     * 没有账号的会员用不了要认账号的活动。不能当散客去问：受众那边按账号认人，会把他当成「不是会员」，新客价就给了老会员。
     */
    private boolean accountMissing(Cart cart, String activityNo) {
        return cart.memberWithoutAccount() && !accountOnly(cart.tenantNo(), List.of(activityNo)).isEmpty();
    }

    private OrderActivityService.Offer evaluate(Cart cart, String activityNo, List<OrderActivityService.Line> lines) {
        if (accountMissing(cart, activityNo)) return null;
        return unlessUnavailable(() -> activities.evaluate(cart.tenantNo(), cart.entityNo(), cart.storeNo(), cart.userNo(),
                cart.currency(), activityNo, lines));
    }

    private ActivityRefusal refusal(Cart cart, String activityNo, List<OrderActivityService.Line> lines) {
        if (accountMissing(cart, activityNo)) return ActivityRefusal.of(Reason.MEMBER_ACCOUNT_REQUIRED);
        return unlessUnavailable(() -> activities.refusal(cart.tenantNo(), cart.entityNo(), cart.storeNo(), cart.userNo(),
                cart.currency(), activityNo, lines));
    }

    private static <T> T unlessUnavailable(Supplier<T> asked) {
        try {
            return asked.get();
        } catch (BizException refused) {
            if (refused.errorCode() != ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE) throw refused;
            return null;
        }
    }

    /** 把一个活动摊到行上；碰到已经被别的活动减过的行、或减得比行金额还多，就不用它，回空 */
    private static Applied take(OrderActivityService.Offer offer, BenefitCart goods, long step, long[] off, long[] left) {
        long[] shares = ProportionalShares.allocate(offer.amountMinor(), goods.weights(offer.weights()), step);
        if (!fits(shares, off, left) || Arrays.stream(shares).sum() != offer.amountMinor()) return null;
        subtract(shares, off, left);
        return new Applied(offer.orderOffer() ? Kind.ORDER_ACTIVITY : Kind.ITEM_ACTIVITY, offer.activityNo(),
                offer.name(), Funder.MERCHANT, offer.versionNo(), offer.amountMinor(), boxed(shares));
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
    static long[] couponShares(long off, long base, long[] left, long step) {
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
        left = goods.couponable(left);
        long[] shares = couponShares(coupon.amountMinor(), Arrays.stream(left).sum(), left, step);
        // 锁着券行再判一次可用：同一张券已被另一张未取消的单占着，这里回 COUPON_NOT_APPLICABLE，整单回滚
        coupons.markUsed(cart.userNo(), coupon.benefitNo(), storeOrderNo, new CouponPort.Allocation(coupon.amountMinor(),
                true, List.of(new CouponPort.MerchantDiscount(cart.entityNo(), coupon.amountMinor(), cart.storeNo()))));
        out.add(new Occupied(Kind.COUPON, coupon.benefitNo(), coupon.benefitNo(), null, boxed(left), boxed(shares)));
        return out;
    }

    private List<Occupied> occupyActivities(String storeOrderNo, Cart cart, BenefitCart goods, List<Pick> picks,
            long step, long[] left) {
        long[] off = new long[left.length];
        var prices = new ArrayList<Occupied>();
        // 会员价没有东西可占，照试算的记；先让出它减过的行，整单活动才与试算时看到同样的行
        for (var pick : picks) {
            if (pick.memberPrice() == null) continue;
            long[] shares = unboxed(pick.memberPrice().lineMinor());
            prices.add(new Occupied(Kind.MEMBER_PRICE, pick.benefitNo(), null, pick.memberPrice().versionNo(),
                    boxed(goods.amounts()), pick.memberPrice().lineMinor()));
            subtract(shares, off, left);
        }
        // 按活动号排：几张单同时占时加锁次序一致。单品类先占，与试算的先后相同
        var sorted = picks.stream().filter(p -> p.memberPrice() == null).sorted(Comparator.comparing(Pick::benefitNo)).toList();
        Set<String> itemOffers = sorted.size() < 2 ? Set.of()
                : activities.itemOffers(cart.tenantNo(), sorted.stream().map(Pick::benefitNo).toList());
        boolean orderOffer = false;
        var out = new ArrayList<Occupied>();
        for (var pick : sorted.stream().sorted(Comparator.comparing(p -> !itemOffers.contains(p.benefitNo()))).toList()) {
            var use = apply(storeOrderNo, cart, pick, pick.lines() != null ? goods.only(pick.lines()::contains)
                    : itemOffers.contains(pick.benefitNo()) ? goods.lines() : goods.lines(off));
            if (use.orderOffer() && orderOffer) throw unavailable(pick, Reason.EXCLUSIVE);
            orderOffer |= use.orderOffer();
            long[] weights = goods.weights(use.weights());
            long[] shares = ProportionalShares.allocate(pick.amountMinor(), weights, step);
            if (!fits(shares, off, left)) throw unavailable(pick, Reason.UNKNOWN);
            subtract(shares, off, left);
            out.add(new Occupied(use.orderOffer() ? Kind.ORDER_ACTIVITY : Kind.ITEM_ACTIVITY, pick.benefitNo(),
                    use.applyNo(), use.versionNo(), boxed(weights), boxed(shares)));
        }
        out.addAll((int) out.stream().filter(o -> o.kind() == Kind.ITEM_ACTIVITY).count(), prices);
        return out;
    }

    private OrderActivityService.Use apply(String storeOrderNo, Cart cart, Pick pick, List<OrderActivityService.Line> lines) {
        if (accountMissing(cart, pick.benefitNo())) throw unavailable(pick, Reason.MEMBER_ACCOUNT_REQUIRED);
        try {
            return activities.apply(cart.tenantNo(), cart.entityNo(), cart.storeNo(), storeOrderNo, storeOrderNo,
                    cart.userNo(), cart.currency(), pick.benefitNo(), pick.amountMinor(), lines);
        } catch (BizException refused) {
            if (refused.errorCode() != ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE) throw refused;
            var why = refusal(cart, pick.benefitNo(), lines);
            if (why != null) throw unavailable(Map.of(pick.benefitNo(), why));
            // 此刻还用得上：金额变了是规则改过；一样就是刚被别人抢走，这里看不出是名额还是预算
            var now = evaluate(cart, pick.benefitNo(), lines);
            throw unavailable(pick, now != null && now.amountMinor() != pick.amountMinor() ? Reason.AMOUNT_CHANGED
                    : Reason.UNKNOWN);
        }
    }

    @Override
    public void releaseActivities(String storeOrderNo) {
        activities.release(storeOrderNo);
    }

    @Override
    public void releaseActivities(String payGroupNo, String storeOrderNo) {
        activities.releaseStoreOrder(payGroupNo, storeOrderNo);
    }

    @Override
    public void releaseCoupon(String storeOrderNo) {
        coupons.release(storeOrderNo);
    }

    // ------------------------------------------------------------------ 线上下单

    @Override
    public CheckoutResult evaluateCheckout(Checkout checkout) {
        return online.evaluate(checkout);
    }

    @Override
    public List<List<Occupied>> occupyCheckout(String payGroupNo, List<String> storeOrderNos, Checkout checkout,
            CheckoutResult result) {
        return online.occupy(payGroupNo, storeOrderNos, checkout, result);
    }

    // ------------------------------------------------------------------ helpers

    /** 一行至多一个活动，减额不超过行金额 */
    static boolean fits(long[] shares, long[] off, long[] left) {
        for (int i = 0; i < shares.length; i++) {
            if (shares[i] != 0 && (off[i] != 0 || shares[i] > left[i])) return false;
        }
        return true;
    }

    static void subtract(long[] shares, long[] off, long[] left) {
        for (int i = 0; i < shares.length; i++) {
            off[i] += shares[i];
            left[i] -= shares[i];
        }
    }

    static List<Long> boxed(long[] values) {
        return LongStream.of(values).boxed().toList();
    }

    static long[] unboxed(List<Long> values) {
        return values.stream().mapToLong(Long::longValue).toArray();
    }

    /** 线上用：只有错误码，不带原因（TDD-试算与报价统一 §6.8） */
    static BizException unavailable() {
        return BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
    }

    private static BizException unavailable(Pick pick, Reason reason) {
        return unavailable(Map.of(pick.benefitNo(), ActivityRefusal.of(reason)));
    }

    /** 顶层是第一个，{@code unusable} 列全，与停售、限量被拒时同一个写法（TDD-收银读端补字段与小修 §2.9、§2.11） */
    private static BizException unavailable(Map<String, ActivityRefusal> refused) {
        var all = refused.entrySet().stream().map(e -> e.getValue().details(e.getKey())).toList();
        var data = new LinkedHashMap<>(all.getFirst());
        data.put("unusable", all);
        return new BizDetailedException(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE, data);
    }
}

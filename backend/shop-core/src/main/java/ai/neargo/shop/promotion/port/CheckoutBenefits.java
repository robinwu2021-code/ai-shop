package ai.neargo.shop.promotion.port;

import static ai.neargo.shop.promotion.port.OrderBenefitPortImpl.boxed;
import static ai.neargo.shop.promotion.port.OrderBenefitPortImpl.couponShares;
import static ai.neargo.shop.promotion.port.OrderBenefitPortImpl.fits;
import static ai.neargo.shop.promotion.port.OrderBenefitPortImpl.subtract;
import static ai.neargo.shop.promotion.port.OrderBenefitPortImpl.unavailable;
import static ai.neargo.shop.promotion.port.OrderBenefitPortImpl.unboxed;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashStepPolicy;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.ProportionalShares;
import ai.neargo.shop.promotion.service.OrderActivityService;
import ai.neargo.shop.promotion.service.OrderActivityService.OnlineOffer;
import ai.neargo.shop.promotion.service.OrderActivityService.Shopper;
import ai.neargo.shop.spi.marketing.CampaignPort;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Applied;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Cart;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Checkout;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.CheckoutResult;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.CouponResult;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Funder;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Gift;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Granted;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Kind;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Occupied;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Option;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.StoreCart;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.StoreResult;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Suggestion;
import ai.neargo.shop.spi.member.MemberQueryPort;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * 线上一次提交的优惠怎么排（TDD-试算与报价统一 §6.8）。先后与取舍同 {@link OrderBenefitPortImpl}；不同的是渠道的几个参数：
 * 几家店一起用一张券、收平台出资、赠品另加、顾客可以换整单活动。
 */
final class CheckoutBenefits {
    /** 组合超过这么多就只看「每家店都取减得最多的」：预览要快 */
    private static final int MAX_COMBINATIONS = 200;

    private final OrderActivityService activities;
    private final CouponPort coupons;
    private final CashSteps cashSteps;
    private final MemberQueryPort members;

    CheckoutBenefits(OrderActivityService activities, CouponPort coupons, CashSteps cashSteps, MemberQueryPort members) {
        this.activities = activities;
        this.coupons = coupons;
        this.cashSteps = cashSteps;
        this.members = members;
    }

    // ------------------------------------------------------------------ 试算

    CheckoutResult evaluate(Checkout checkout) {
        var plain = checkout.stores().stream().map(s -> new Store(s, checkout.platformFunded(), null)).toList();
        plain.forEach(Store::evaluate);
        var ways = withMemberPrice(checkout, plain);
        Priced best = null;
        for (var stores : ways) {
            var priced = stores == plain ? price(checkout, stores)
                    : OrderBenefitPortImpl.unlessUnusable(() -> price(checkout, stores));
            if (priced != null && (best == null || priced.due() < best.due())) best = priced;
        }
        // 可选的整单活动按不带会员价列：选了哪个，都会再比一次带不带
        var used = best;
        return new CheckoutResult(IntStream.range(0, plain.size()).mapToObj(i -> used.stores().get(i).result(
                used.couponMinor()[i], plain.get(i).options)).toList(), used.coupon(),
                checkout.listOptions() ? suggest(checkout, ways) : null);
    }

    /**
     * 会员价怎么用（§6.10）：都不用、每家店各取便宜的、每家店都用。第一种在最前，一样便宜就不带会员价。
     * 只有一家店有会员价时就是带与不带两种；几家店一起用券时，券的门槛可能让另外两种更省。
     */
    private List<List<Store>> withMemberPrice(Checkout checkout, List<Store> plain) {
        var all = plain.stream().map(p -> {
            var offer = MemberPriceOffer.of(members, p.cart, i -> !p.asked.settled().contains(i), p.step);
            if (offer == null) return p;
            var store = new Store(p.asked, checkout.platformFunded(), offer);
            return OrderBenefitPortImpl.unlessUnusable(() -> {
                store.evaluate();
                return store;
            }) == null ? p : store;
        }).toList();
        if (all.equals(plain)) return List.of(plain);
        var cheapest = IntStream.range(0, plain.size())
                .mapToObj(i -> all.get(i).due() < plain.get(i).due() ? all.get(i) : plain.get(i)).toList();
        return Stream.of(plain, cheapest, all).distinct().toList();
    }

    /** 一种算法的结果 @param couponMinor 券减在每家店的每一行 */
    private record Priced(List<Store> stores, CouponResult coupon, long[][] couponMinor, long due) {}

    private Priced price(Checkout checkout, List<Store> stores) {
        long[][] couponMinor = stores.stream().map(s -> new long[s.left.length]).toArray(long[][]::new);
        var coupon = checkout.couponNo() == null || checkout.couponNo().isBlank() ? null
                : coupon(checkout, stores, couponMinor);
        return new Priced(stores, coupon, couponMinor, stores.stream().mapToLong(Store::due).sum()
                - (coupon == null ? 0 : coupon.amountMinor()));
    }

    /** 一家店：先按行挑单品优惠，再在没减过的行上挑整单活动 */
    private final class Store {
        final Cart cart;
        final StoreCart asked;
        final boolean platformFunded;
        /** 不带会员价为空 */
        final MemberPriceOffer member;
        final long step;
        final long[] left;
        final long[] off;
        final List<Granted> granted = new ArrayList<>();
        List<OnlineOffer> options = List.of();
        /** 单品优惠减了多少，换哪个整单活动都有 */
        long itemMinor;
        long orderMinor;

        Store(StoreCart asked, boolean platformFunded, MemberPriceOffer member) {
            this.member = member;
            this.asked = asked;
            this.cart = asked.cart();
            this.platformFunded = platformFunded;
            step = cashSteps.of(cart.currency());
            left = cart.lines().stream().mapToLong(l -> l.amountMinor()).toArray();
            off = new long[left.length];
        }

        void evaluate() {
            boolean[] taken = new boolean[left.length];
            asked.settled().forEach(i -> taken[i] = true);
            var all = offers(shown(i -> !taken[i]));
            boolean yielded = items(all, taken);
            itemMinor = Arrays.stream(off).sum();
            var rest = shown(i -> !taken[i]);
            options = (yielded ? offers(rest) : all).stream().filter(o -> o.offer().orderOffer())
                    .sorted(Comparator.comparingLong((OnlineOffer o) -> o.offer().amountMinor()).reversed()).toList();
            var chosen = chosen();
            if (chosen == null) return;
            grant(chosen, rest, chosen.offer().amountMinor());
            orderMinor = chosen.offer().amountMinor();
        }

        /**
         * 一行至多一项：几个限时特价、几个买赠里取这一行上最值的那个；一样值，特价先于买赠、先遇到的先，会员价在最后。
         *
         * @return 有行被单品优惠用掉了
         */
        private boolean items(List<OnlineOffer> all, boolean[] taken) {
            var items = all.stream().filter(o -> !o.offer().orderOffer())
                    .sorted(Comparator.comparing(o -> !o.offer().limitedPrice())).toList();
            var winner = new OnlineOffer[left.length];
            for (var offer : items) {
                for (int i = 0; i < left.length; i++) {
                    long worth = offer.offer().weights()[i];
                    if (worth > (winner[i] == null ? 0 : winner[i].offer().weights()[i])) winner[i] = offer;
                }
            }
            boolean[] discounted = new boolean[left.length];
            for (int i = 0; member != null && i < left.length; i++) {
                discounted[i] = member.off()[i] > (winner[i] == null ? 0 : winner[i].offer().weights()[i]);
                if (discounted[i]) winner[i] = null;
            }
            for (var offer : items) {
                var lines = IntStream.range(0, left.length).filter(i -> winner[i] == offer).boxed().toList();
                if (lines.isEmpty()) continue;
                lines.forEach(i -> taken[i] = true);
                grant(offer, lines, lines.stream().mapToLong(i -> offer.offer().weights()[i]).sum());
            }
            var price = member == null ? null : member.applied(i -> discounted[i]);
            if (price != null) {
                subtract(unboxed(price.lineMinor()), off, left);
                var lines = IntStream.range(0, left.length).filter(i -> discounted[i]).boxed().toList();
                lines.forEach(i -> taken[i] = true);
                granted.add(new Granted(price, 0, null, lines, List.of()));
            }
            return price != null || Arrays.stream(winner).anyMatch(Objects::nonNull);
        }

        private OnlineOffer chosen() {
            String choice = asked.orderActivity();
            if (choice == null) return options.isEmpty() ? null : options.getFirst();
            if (CampaignPort.CHOICE_NONE.equals(choice)) return null;
            return options.stream().filter(o -> choice.equals(o.offer().activityNo())).findFirst()
                    .orElseThrow(OrderBenefitPortImpl::unavailable);
        }

        /** @param worthMinor 这几行上值多少：要从应付里减的，或赠品值的 */
        private void grant(OnlineOffer online, List<Integer> lines, long worthMinor) {
            var offer = online.offer();
            long[] weights = new long[left.length];
            lines.forEach(i -> weights[i] = offer.weights()[i]);
            var gifts = online.gifts().isEmpty() ? List.<Gift>of()
                    : lines.stream().map(i -> new Gift(i, online.gifts().get(i), weights[i])).toList();
            long amount = gifts.isEmpty() ? worthMinor : 0;
            long[] shares = ProportionalShares.allocate(amount, weights, step);
            if (!fits(shares, off, left)) throw unavailable();
            subtract(shares, off, left);
            granted.add(new Granted(new Applied(offer.orderOffer() ? Kind.ORDER_ACTIVITY : Kind.ITEM_ACTIVITY,
                    offer.activityNo(), offer.name(), online.enrollmentNo() == null ? Funder.MERCHANT : Funder.PLATFORM,
                    offer.versionNo(), amount, boxed(shares)), online.platformMinor(), online.enrollmentNo(), lines, gifts));
        }

        private List<OnlineOffer> offers(List<Integer> shown) {
            if (shown.isEmpty()) return List.of();
            return activities.onlineOffers(shopper(cart), lines(cart, shown)).stream()
                    .filter(o -> platformFunded || o.enrollmentNo() == null).toList();
        }

        private List<Integer> shown(IntPredicate shown) {
            return IntStream.range(0, left.length).filter(shown).boxed().toList();
        }

        long due() {
            return Arrays.stream(left).sum();
        }

        StoreResult result(long[] couponMinor, List<OnlineOffer> options) {
            return new StoreResult(List.copyOf(granted), boxed(couponMinor), options.stream().map(o -> new Option(
                    o.offer().activityNo(), o.offer().name(), o.offer().amountMinor())).toList());
        }
    }

    private static Shopper shopper(Cart cart) {
        return new Shopper(cart.tenantNo(), cart.entityNo(), cart.storeNo(), cart.userNo(), cart.currency());
    }

    /** 线上的行金额是单价乘件数，除得尽；让出的行件数记 0 */
    private static List<OrderActivityService.Line> lines(Cart cart, List<Integer> shown) {
        return IntStream.range(0, cart.lines().size()).mapToObj(i -> {
            var l = cart.lines().get(i);
            if (l.amountMinor() % l.quantity() != 0) throw new IllegalArgumentException("Line amount is not price times quantity");
            return shown.contains(i) ? new OrderActivityService.Line(l.goodsNo(), l.categoryNo(), l.quantity(),
                    l.amountMinor() / l.quantity()) : new OrderActivityService.Line("", null, 0, 0);
        }).toList();
    }

    // ------------------------------------------------------------------ 券

    /** 券能减多少，先按各店剩下要付的摊到店，再摊到行；落在每一家的步长上。减 0 就是用不上，与柜台一样 */
    private CouponResult coupon(Checkout checkout, List<Store> stores, long[][] couponMinor) {
        var dues = stores.stream().map(Store::due).toList();
        var allocation = allocate(checkout, checkout.couponNo(), stores, dues);
        long step = stores.stream().mapToLong(s -> s.step).max().orElse(1);
        long total = CashStepPolicy.floor(allocation.totalDiscount(), step);
        long[] amounts = new long[stores.size()];
        for (int i = 0; i < amounts.length; i++) {
            var cart = stores.get(i).cart;
            boolean takesPart = allocation.shares().stream().anyMatch(s -> cart.entityNo().equals(s.merchantNo())
                    && Objects.equals(cart.storeNo(), s.storeNo()));
            amounts[i] = takesPart ? dues.get(i) : 0;
        }
        if (total <= 0 || total > Arrays.stream(amounts).sum()) throw BizException.of(ErrorCode.COUPON_NOT_APPLICABLE);
        long[] shares = ProportionalShares.allocate(total, amounts, step);
        for (int i = 0; i < shares.length; i++) {
            if (shares[i] > 0) couponMinor[i] = couponShares(shares[i], amounts[i], stores.get(i).left, step);
        }
        return new CouponResult(checkout.couponNo(), allocation.title(),
                allocation.byMerchant() ? Funder.MERCHANT : Funder.PLATFORM, total);
    }

    private CouponPort.Allocation allocate(Checkout checkout, String couponNo, List<Store> stores, List<Long> dues) {
        return coupons.allocate(checkout.userNo(), couponNo, IntStream.range(0, stores.size())
                .mapToObj(i -> new CouponPort.MerchantAmount(stores.get(i).cart.entityNo(), dues.get(i),
                        stores.get(i).cart.storeNo())).toList());
    }

    // ------------------------------------------------------------------ 最省的组合

    /**
     * 活动与券一起枚举：参加满减后金额可能掉到券的门槛以下，只用券反而更省。单品优惠每种组合都有。
     * 一样省的取先遇到的：每家店减得多的在前、不参加在最后，券不用在最前，改动最少的先。
     *
     * @param ways 会员价的几种用法，第一种是都不用；提交时会自己取便宜的，所以这里取最省的那种
     */
    private Suggestion suggest(Checkout checkout, List<List<Store>> ways) {
        var plain = ways.getFirst();
        var held = new ArrayList<String>();
        held.add(null);
        if (checkout.userNo() != null) held.addAll(coupons.heldUsable(checkout.userNo()));
        if (held.size() == 1 && plain.stream().allMatch(s -> s.options.isEmpty())) return null;
        Suggestion best = null;
        for (var stores : ways) {
            var found = suggest(checkout, stores, held, plain);
            if (best == null || found.discountMinor() > best.discountMinor()) best = found;
        }
        return best;
    }

    private Suggestion suggest(Checkout checkout, List<Store> stores, List<String> held, List<Store> plain) {
        long step = stores.stream().mapToLong(s -> s.step).max().orElse(1);
        long items = stores.stream().mapToLong(s -> s.itemMinor).sum();
        long best = -1;
        List<OnlineOffer> bestOffers = List.of();
        String bestCoupon = null;
        for (var offers : combinations(stores, held.size())) {
            var dues = IntStream.range(0, stores.size()).mapToObj(i -> stores.get(i).due() + stores.get(i).orderMinor
                    - minor(offers.get(i))).toList();
            long activityMinor = offers.stream().mapToLong(CheckoutBenefits::minor).sum();
            for (String no : held) {
                long couponMinor = no == null ? 0 : tryCoupon(checkout, no, stores, dues, step);
                if (no != null && couponMinor <= 0 || activityMinor + couponMinor <= best) continue;
                best = activityMinor + couponMinor;
                bestOffers = offers;
                bestCoupon = no;
            }
        }
        var chosen = new ArrayList<String>();
        for (int i = 0; i < stores.size(); i++) {
            var offer = bestOffers.get(i);
            chosen.add(plain.get(i).options.isEmpty() ? null
                    : offer == null ? CampaignPort.CHOICE_NONE : offer.offer().activityNo());
        }
        return new Suggestion(chosen, bestCoupon, items + best);
    }

    private long tryCoupon(Checkout checkout, String couponNo, List<Store> stores, List<Long> dues, long step) {
        try {
            var allocation = allocate(checkout, couponNo, stores, dues);
            return !checkout.platformFunded() && !allocation.byMerchant() ? 0
                    : CashStepPolicy.floor(allocation.totalDiscount(), step);
        } catch (BizException notApplicable) {
            return 0;
        }
    }

    /** 每家店从 [可选的…, 不参加] 里取一个；没得选的店是空 */
    private static List<List<OnlineOffer>> combinations(List<Store> stores, int coupons) {
        long count = coupons;
        for (var store : stores) count *= store.options.size() + 1;
        boolean onlyBest = count > MAX_COMBINATIONS;
        List<List<OnlineOffer>> out = List.of(List.of());
        for (var store : stores) {
            var choices = new ArrayList<OnlineOffer>(onlyBest ? store.options.stream().limit(1).toList() : store.options);
            if (!onlyBest || choices.isEmpty()) choices.add(null);
            out = out.stream().flatMap(prefix -> choices.stream().map(choice -> {
                var next = new ArrayList<>(prefix);
                next.add(choice);
                return (List<OnlineOffer>) next;
            })).toList();
        }
        return out;
    }

    private static long minor(OnlineOffer offer) {
        return offer == null ? 0 : offer.offer().amountMinor();
    }

    // ------------------------------------------------------------------ 占用

    private record Wanted(int store, int index, Granted granted) {}

    List<List<Occupied>> occupy(String payGroupNo, List<String> storeOrderNos, Checkout checkout, CheckoutResult result) {
        var wanted = new ArrayList<Wanted>();
        var out = new ArrayList<List<Occupied>>();
        for (int s = 0; s < result.stores().size(); s++) {
            var granted = result.stores().get(s).granted();
            out.add(new ArrayList<>(java.util.Collections.nCopies(granted.size(), (Occupied) null)));
            for (int i = 0; i < granted.size(); i++) {
                var applied = granted.get(i).applied();
                // 会员价没有名额，不用占
                if (applied.kind() != Kind.MEMBER_PRICE) wanted.add(new Wanted(s, i, granted.get(i)));
                else out.get(s).set(i, new Occupied(applied.kind(), applied.benefitNo(), null, applied.versionNo(),
                        checkout.stores().get(s).cart().lines().stream().map(l -> l.amountMinor()).toList(),
                        applied.lineMinor()));
            }
        }
        // 按活动号、再按门店排：几张单同时占时加锁次序一致
        wanted.sort(Comparator.comparing((Wanted w) -> w.granted().applied().benefitNo())
                .thenComparing(w -> checkout.stores().get(w.store()).cart().storeNo()));
        for (var w : wanted) {
            var cart = checkout.stores().get(w.store()).cart();
            var applied = w.granted().applied();
            long worth = w.granted().gifts().isEmpty() ? applied.amountMinor()
                    : w.granted().gifts().stream().mapToLong(Gift::valueMinor).sum();
            var use = activities.applyOnline(shopper(cart), payGroupNo, storeOrderNos.get(w.store()), applied.benefitNo(),
                    worth, lines(cart, w.granted().lines()));
            out.get(w.store()).set(w.index(), new Occupied(applied.kind(), applied.benefitNo(), use.applyNo(),
                    use.versionNo(), boxed(use.weights()), applied.lineMinor()));
        }
        if (result.coupon() != null) occupyCoupon(payGroupNo, checkout, result, out);
        return out;
    }

    private void occupyCoupon(String payGroupNo, Checkout checkout, CheckoutResult result, List<List<Occupied>> out) {
        var coupon = result.coupon();
        var shares = new ArrayList<CouponPort.MerchantDiscount>();
        for (int s = 0; s < result.stores().size(); s++) {
            var cart = checkout.stores().get(s).cart();
            var store = result.stores().get(s);
            long minor = store.couponMinor().stream().mapToLong(Long::longValue).sum();
            if (minor == 0) continue;
            shares.add(new CouponPort.MerchantDiscount(cart.entityNo(), minor, cart.storeNo()));
            long[] basis = cart.lines().stream().mapToLong(l -> l.amountMinor()).toArray();
            for (var g : store.granted()) {
                for (int i = 0; i < basis.length; i++) basis[i] -= g.applied().lineMinor().get(i);
            }
            out.get(s).add(new Occupied(Kind.COUPON, coupon.couponNo(), coupon.couponNo(), null, boxed(basis),
                    store.couponMinor()));
        }
        // 锁着券行再判一次可用：已被另一张未取消的单占着就回 COUPON_NOT_APPLICABLE，整单回滚
        coupons.markUsed(checkout.userNo(), coupon.couponNo(), payGroupNo, new CouponPort.Allocation(coupon.amountMinor(),
                coupon.funder() == Funder.MERCHANT, shares, coupon.title()));
    }
}

package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.CashStepPolicy;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.ActivityMode;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.MemberPrice;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * 门店订单的报价怎么拼（TDD-零售柜台服务端算价 §2、TDD-试算与报价统一 §6.4）：活动与券由会员营销经 {@link OrderBenefitPort}
 * 一次算完，这里接着减整单优惠、取整、摊行实付，再拼成报价。零售柜台与行业结账（餐饮、美业）共用这一份。
 *
 * <p>只读；占用都在建单那一个事务里。进位（TDD-试算与报价统一 §3.1）：每一项减额向下取到币种收得到的步长（台币整元），
 * 活动与券由营销取好，整单优惠与应收在这里取。
 */
final class StoreOrderBenefitPricing {
    /** 建单时记的活动事实版本：按报价建的单一律留事实，付清、取消时才认得出活动 */
    static final int FACTS_VERSION = 1;

    /**
     * 存在 {@code result_snapshot} 里的报价正文
     *
     * @param hold      来自哪张挂单的哪次认领；不是挂单来的为空
     * @param itemLines 见 {@link Quoted#itemLines}；这一项之前存下的报价没有，读出来为空
     * @param memberPrice 见 {@link Quoted#memberPrice}
     */
    record Body(String memberNo, List<LineView> lines, List<DiscountView> discounts,
            List<UnavailableView> unavailable, PosHoldService.Claim hold, Map<String, List<Integer>> itemLines,
            MemberPrice memberPrice) {}

    /** @param activityMode 空 = 自动带出 */
    record Choice(String activityMode, List<String> activityNos, String couponNo) {}

    /**
     * 按谁算
     *
     * @param memberNo 店员选的会员；散客、只知道账号的为空
     * @param userNo   顾客账号；散客、没有账号的会员为空
     */
    record Buyer(String memberNo, String userNo) {
        boolean memberWithoutAccount() {
            return memberNo != null && userNo == null;
        }
    }

    /** 应收取到步长时去掉的零头叫这个名字，与人工优惠记在一处。只有标价本身带零头时才有 */
    private static final String ROUNDING = "取整";

    /** 整单优惠：在活动与券之后的金额上算（{@code base} 不含费用行），逐项给出减多少。取到步长、超过剩余金额就拒绝都在 {@link #price} */
    interface Manual {
        List<DiscountView> off(long base, long step);
    }

    /**
     * @param activityMinor 活动与会员价合计：报价的头只有活动、券、人工三列
     * @param payable   每行应付：先扣这一行的活动优惠，剩下的按比例摊券与整单优惠 —— 建单主干同一摊法
     * @param activityLines 每行减在活动与会员价上的，合计是 {@code activityMinor}
     * @param itemLines 见 {@link Quoted#itemLines}
     * @param memberPrice 见 {@link Quoted#memberPrice}
     */
    record Priced(long goodsMinor, long activityMinor, long couponMinor, long manualMinor, long receivableMinor,
            long[] payable, long[] activityLines, List<DiscountView> discounts, List<UnavailableView> unavailable,
            Map<String, List<Integer>> itemLines, MemberPrice memberPrice) {}

    private final OrderBenefitPort benefits;
    private final CashSteps cashSteps;

    StoreOrderBenefitPricing(OrderBenefitPort benefits, CashSteps cashSteps) {
        this.benefits = benefits;
        this.cashSteps = cashSteps;
    }

    /**
     * 柜台报价：没有顾客账号的会员，点名的券和要认账号的活动先拿掉、写明原因，其余照算。
     * 行业结账不走这里，点名的用不上仍整笔拒绝，原因随错误带回。
     */
    Priced counter(Scope scope, Buyer buyer, String currency, List<OrderBenefitPort.Line> cart, Choice choice,
            Manual manual) {
        if (!buyer.memberWithoutAccount()) return price(scope, buyer, currency, cart, choice, manual);
        var blocked = new ArrayList<UnavailableView>();
        var asked = choice.activityNos() == null ? List.<String>of() : choice.activityNos();
        var accountOnly = CounterQuoteService.ACTIVITY_EXPLICIT.equals(choice.activityMode())
                ? benefits.accountOnly(StoreOrderServiceImpl.TENANT, asked) : List.<String>of();
        accountOnly.forEach(no -> blocked.add(new UnavailableView(CounterQuoteService.DISCOUNT_ACTIVITY, no,
                CounterQuoteService.REASON_MEMBER_ACCOUNT_REQUIRED)));
        if (choice.couponNo() != null) blocked.add(new UnavailableView(CounterQuoteService.DISCOUNT_COUPON,
                choice.couponNo(), CounterQuoteService.REASON_MEMBER_ACCOUNT_REQUIRED));
        var priced = price(scope, buyer, currency, cart, new Choice(choice.activityMode(),
                asked.stream().filter(no -> !accountOnly.contains(no)).toList(), null), manual);
        blocked.addAll(priced.unavailable());
        return new Priced(priced.goodsMinor(), priced.activityMinor(), priced.couponMinor(), priced.manualMinor(),
                priced.receivableMinor(), priced.payable(), priced.activityLines(), priced.discounts(), blocked,
                priced.itemLines(), priced.memberPrice());
    }

    Priced price(Scope scope, Buyer buyer, String currency, List<OrderBenefitPort.Line> cart, Choice choice,
            Manual manual) {
        long step = cashSteps.of(currency);
        var used = benefits.evaluate(new OrderBenefitPort.Cart(StoreOrderServiceImpl.TENANT, scope.entityNo(),
                scope.storeNo(), buyer.userNo(), currency, cart, buyer.memberNo()), new OrderBenefitPort.Choice(mode(choice.activityMode()),
                choice.activityNos(), choice.couponNo()));
        long[] amounts = cart.stream().mapToLong(OrderBenefitPort.Line::amountMinor).toArray();
        long goodsMinor = Arrays.stream(amounts).reduce(0, Math::addExact);
        long[] remaining = amounts.clone();
        long activityMinor = 0;
        long couponMinor = 0;
        var discounts = new ArrayList<DiscountView>();
        var itemLines = new LinkedHashMap<String, List<Integer>>();
        MemberPrice memberPrice = null;
        for (var item : used.applied()) {
            if (item.kind() == OrderBenefitPort.Kind.ITEM_ACTIVITY) {
                itemLines.put(item.benefitNo(), IntStream.range(0, remaining.length)
                        .filter(i -> item.lineMinor().get(i) > 0).boxed().toList());
            }
            if (item.kind() == OrderBenefitPort.Kind.MEMBER_PRICE) {
                memberPrice = new MemberPrice(item.benefitNo(), item.versionNo(), item.lineMinor());
            }
            if (item.kind().beforeCoupon()) {
                activityMinor += item.amountMinor();
                for (int i = 0; i < remaining.length; i++) remaining[i] -= item.lineMinor().get(i);
            } else {
                couponMinor += item.amountMinor();
            }
            discounts.add(new DiscountView(switch (item.kind()) {
                case ITEM_ACTIVITY, ORDER_ACTIVITY -> CounterQuoteService.DISCOUNT_ACTIVITY;
                case MEMBER_PRICE -> CounterQuoteService.DISCOUNT_MEMBER_PRICE;
                case COUPON -> CounterQuoteService.DISCOUNT_COUPON;
            }, item.benefitNo(), item.name(), item.amountMinor()));
        }
        long base = goodsMinor - activityMinor - couponMinor;
        boolean[] fees = new boolean[remaining.length];
        long feeMinor = 0;
        for (int i = 0; i < fees.length; i++) {
            fees[i] = cart.get(i).fee();
            if (fees[i]) feeMinor += remaining[i];
        }
        long manualMinor = manual(manual.off(base - feeMinor, step), base, step, discounts);
        long receivable = base - manualMinor;
        return new Priced(goodsMinor, activityMinor, couponMinor, manualMinor, receivable,
                LineShares.allocate(receivable, remaining, fees, step),
                IntStream.range(0, amounts.length).mapToLong(i -> amounts[i] - remaining[i]).toArray(), discounts,
                used.unused().stream()
                        .map(no -> new UnavailableView(CounterQuoteService.DISCOUNT_ACTIVITY, no,
                                CounterQuoteService.REASON_EXCLUSIVE)).toList(), itemLines, memberPrice);
    }

    /** 行业怎么选活动：没写时点了名按点名，没点名就是不用 —— 行业单不替店员自动带出 */
    static Choice choice(String mode, List<String> activityNos, String couponNo) {
        if (mode == null) mode = activityNos == null || activityNos.isEmpty() ? CounterQuoteService.ACTIVITY_NONE
                : CounterQuoteService.ACTIVITY_EXPLICIT;
        return switch (mode) {
            case CounterQuoteService.ACTIVITY_AUTO, CounterQuoteService.ACTIVITY_EXPLICIT,
                    CounterQuoteService.ACTIVITY_NONE -> new Choice(mode, activityNos, couponNo);
            default -> throw BizException.of(ErrorCode.BAD_REQUEST);
        };
    }

    /** 没写或不认识的按自动带出 */
    private static ActivityMode mode(String asked) {
        if (CounterQuoteService.ACTIVITY_NONE.equals(asked)) return ActivityMode.NONE;
        return CounterQuoteService.ACTIVITY_EXPLICIT.equals(asked) ? ActivityMode.EXPLICIT : ActivityMode.AUTO;
    }

    /** 店员的整单改价减多少（柜台与行业共用）：按比例时零头不减（台币再取到整元）；有角分的币种仍是应付四舍五入到分。 */
    static DiscountView reprice(String kind, Long amountMinor, Integer payableRateBp, String reason, long base,
            long step) {
        long off = !CounterQuoteService.MANUAL_PERCENT.equals(kind) ? amountMinor
                : step == 1 ? base - (Math.multiplyExact(base, (long) payableRateBp) + 5_000) / 10_000
                : Math.multiplyExact(base, 10_000L - payableRateBp) / 10_000;
        return new DiscountView(CounterQuoteService.DISCOUNT_MANUAL, null, reason, off);
    }

    /** 整单优惠逐项取到步长；标价带零头时，剩下的应收再取一次整，去掉的那一点也记成一项 */
    private static long manual(List<DiscountView> asked, long base, long step, List<DiscountView> discounts) {
        if (asked.stream().mapToLong(DiscountView::amountMinor).reduce(0, Math::addExact) > base)
            throw BizException.of(ErrorCode.STORE_ORDER_TOTAL_INVALID);
        long total = 0;
        for (var item : asked) {
            long off = CashStepPolicy.floor(item.amountMinor(), step);
            total += off;
            if (off > 0) discounts.add(new DiscountView(item.kind(), item.refNo(), item.name(), off));
        }
        long tail = base - total - CashStepPolicy.floor(base - total, step);
        if (tail > 0) discounts.add(new DiscountView(CounterQuoteService.DISCOUNT_MANUAL, null, ROUNDING, tail));
        return total + tail;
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
            case CounterQuoteService.DISCOUNT_MEMBER_PRICE -> new AdjustmentCmd(StoreOrderService.ADJUSTMENT_MEMBER_PRICE,
                    discount.name(), -discount.amountMinor());
            default -> new AdjustmentCmd(StoreOrderService.ADJUSTMENT_DISCOUNT, discount.name(),
                    -discount.amountMinor());
        }).toList();
    }

    static Quoted quoted(String quoteNo, List<DiscountView> discounts, Map<String, List<Integer>> itemLines,
            MemberPrice memberPrice) {
        return new Quoted(quoteNo, discounts.stream()
                .filter(d -> CounterQuoteService.DISCOUNT_COUPON.equals(d.kind()))
                .map(DiscountView::refNo).findFirst().orElse(null), itemLines, memberPrice);
    }

    static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }
}

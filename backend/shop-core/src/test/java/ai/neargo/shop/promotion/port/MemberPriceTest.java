package ai.neargo.shop.promotion.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.ActivityMode;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Applied;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Cart;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Choice;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Kind;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Line;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.MemberPrice;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Occupied;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Pick;
import ai.neargo.shop.promotion.service.OrderActivityService;
import ai.neargo.shop.spi.member.MemberQueryPort;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongUnaryOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** 会员价怎么算、与别的优惠怎么取舍（TDD-试算与报价统一 §6.10 的情形表）。标价 100 元的货，金卡 95 折。 */
class MemberPriceTest {
    private static final Choice AUTO = new Choice(ActivityMode.AUTO, null, null);

    private final OrderActivityService activities = mock(OrderActivityService.class);
    private final CouponPort coupons = mock(CouponPort.class);
    private final MemberQueryPort members = mock(MemberQueryPort.class);
    private final OrderBenefitPort port = new OrderBenefitPortImpl(activities, coupons, CashStepsFixture.taiwan(), members);
    private final List<String> running = new ArrayList<>();

    @BeforeEach
    void wire() {
        gold(9500);
        when(activities.running(any(), any(), any())).thenReturn(running);
    }

    private void gold(int payableRateBp) {
        when(members.gradeDiscount("MAIN", "E1", "USER-1")).thenReturn(Optional.of(
                new MemberQueryPort.GradeDiscount("GOLD", "金卡", payableRateBp, "LR-1")));
    }

    private static Line listed(int quantity, long price) {
        return new Line("G1", "C1", quantity, quantity * price, true);
    }

    private static Cart cart(String userNo, String currency, Line... lines) {
        return new Cart("MAIN", "E1", "S1", userNo, currency, List.of(lines));
    }

    /** 应收，与每一项 种类:号=减额 */
    private String priced(Cart cart, Choice choice) {
        var applied = port.evaluate(cart, choice).applied();
        long due = cart.lines().stream().mapToLong(Line::amountMinor).sum()
                - applied.stream().mapToLong(Applied::amountMinor).sum();
        var out = new StringBuilder().append(due);
        applied.forEach(a -> out.append(' ').append(a.benefitNo()).append('=').append(a.amountMinor()));
        return out.toString();
    }

    private String priced(Line... lines) {
        return priced(cart("USER-1", "CNY", lines), AUTO);
    }

    /** 单品活动，每行减多少由 {@code each}（单价 → 每件减额）给 */
    private void item(String no, boolean limited, LongUnaryOperator each) {
        running.add(no);
        when(activities.evaluate(any(), any(), any(), any(), any(), eq(no), anyList())).thenAnswer(a -> {
            long[] off = a.<List<OrderActivityService.Line>>getArgument(6).stream()
                    .mapToLong(l -> l.quantity() * each.applyAsLong(l.unitPriceMinor())).toArray();
            long sum = java.util.Arrays.stream(off).sum();
            return sum == 0 ? null : new OrderActivityService.Offer(no, no, sum, off, false, "V", limited);
        });
        if (limited) when(activities.limitedPrices(any(), any(), any())).thenReturn(List.of(no));
    }

    private void cut(long threshold, long off) {
        running.add("CUT");
        when(activities.evaluate(any(), any(), any(), any(), any(), eq("CUT"), anyList())).thenAnswer(a -> {
            long[] weights = weights(a.getArgument(6));
            return java.util.Arrays.stream(weights).sum() < threshold ? null
                    : new OrderActivityService.Offer("CUT", "满减", off, weights, true, "V");
        });
    }

    private static long[] weights(List<OrderActivityService.Line> lines) {
        return lines.stream().mapToLong(l -> l.quantity() * l.unitPriceMinor()).toArray();
    }

    // ------------------------------------------------------------------ 情形表

    @Test
    void aGradeTakesItsShareOffTheListPrice() {
        assertThat(port.evaluate(cart("USER-1", "CNY", listed(2, 10_000), new Line("", null, 1, 500)), AUTO).applied())
                .containsExactly(new Applied(Kind.MEMBER_PRICE, "GOLD", "金卡", OrderBenefitPort.Funder.MERCHANT, "LR-1",
                        1000, List.of(1000L, 0L)));
    }

    @Test
    void theBiggerOfLimitedPriceAndMemberPriceWins() {
        item("FLASH", true, price -> 1000);
        assertThat(priced(listed(1, 10_000))).isEqualTo("9000 FLASH=1000");
        gold(8500);
        assertThat(priced(listed(1, 10_000))).isEqualTo("8500 GOLD=1500");
    }

    /** 一样多：特价、买赠先，原来的单结果不变 */
    @Test
    void theMemberPriceComesLastWhenEqual() {
        gold(9000);
        item("FLASH", true, price -> 1000);
        assertThat(priced(listed(1, 10_000))).isEqualTo("9000 FLASH=1000");
        running.clear();
        item("GIFT", false, price -> 1000);
        assertThat(priced(listed(1, 10_000))).isEqualTo("9000 GIFT=1000");
    }

    @Test
    void giftsWorthMoreWinTheLine() {
        running.add("GIFT");
        when(activities.evaluate(any(), any(), any(), any(), any(), eq("GIFT"), anyList())).thenReturn(
                new OrderActivityService.Offer("GIFT", "买二送一", 10_000, new long[] {10_000}, false, "V"));
        assertThat(priced(listed(3, 10_000))).isEqualTo("20000 GIFT=10000");
    }

    /** 每行各取各的：特价只在一行，另一行是会员价 */
    @Test
    void eachLineTakesItsOwnBest() {
        item("FLASH", true, price -> price == 10_000 ? 1000 : 0);
        assertThat(priced(listed(1, 10_000), listed(1, 20_000))).isEqualTo("28000 FLASH=1000 GOLD=1000");
    }

    /** 改过价的、行业自己定价的（餐饮）、手输的，都不是标价 */
    @Test
    void onlyListPricedLinesCount() {
        assertThat(priced(new Line("G1", "C1", 1, 9800, false, true))).isEqualTo("9800");
        assertThat(priced(new Line("G1", "C1", 1, 10_000))).isEqualTo("10000");
        verifyNoInteractions(members);
    }

    /** 台币每件的减额向下取到元，再乘件数 */
    @Test
    void taiwanFloorsEachPieceToWholeDollars() {
        assertThat(priced(cart("USER-1", "TWD", listed(1, 3000)), AUTO)).isEqualTo("2900 GOLD=100");
        assertThat(priced(cart("USER-1", "TWD", listed(10, 1500)), AUTO)).isEqualTo("15000");
        assertThat(priced(cart("USER-1", "CNY", listed(3, 333)), AUTO)).as("每件 16.65 分取 16").isEqualTo("951 GOLD=48");
    }

    @Test
    void walkInsAndUngradedMembersPayTheListPrice() {
        assertThat(priced(cart(null, "CNY", listed(1, 10_000)), AUTO)).isEqualTo("10000");
        assertThat(priced(cart("USER-2", "CNY", listed(1, 10_000)), AUTO)).isEqualTo("10000");
    }

    // ------------------------------------------------------------------ 整单取便宜的

    /** 3 件满 300 减 50：用会员价要付 285，不用付 250，取 250；满减小了就取会员价 */
    @Test
    void theCheaperWholeOrderWins() {
        cut(30_000, 5000);
        assertThat(priced(listed(3, 10_000))).isEqualTo("25000 CUT=5000");
        running.clear();
        cut(30_000, 1000);
        assertThat(priced(listed(3, 10_000))).isEqualTo("28500 GOLD=1500");
        running.clear();
        cut(30_000, 1500);
        assertThat(priced(listed(3, 10_000))).as("一样便宜就不带会员价").isEqualTo("28500 CUT=1500");
    }

    /** 比的是券之后：会员价减完够不上券的门槛 */
    @Test
    void theCouponCountsInTheComparison() {
        when(coupons.allocate(any(), eq("CP-1"), anyList())).thenAnswer(a -> {
            long base = a.<List<CouponPort.MerchantAmount>>getArgument(2).getFirst().goodsAmount();
            if (base < 10_000) throw BizException.of(ErrorCode.COUPON_NOT_APPLICABLE);
            return new CouponPort.Allocation(300, true, List.of(), "满百减三");
        });
        var withCoupon = new Choice(ActivityMode.AUTO, null, "CP-1");
        assertThat(priced(cart("USER-1", "CNY", listed(1, 10_000)), withCoupon)).isEqualTo("9700 CP-1=300");
        assertThat(priced(cart("USER-1", "CNY", listed(2, 10_000)), withCoupon)).isEqualTo("18700 GOLD=1000 CP-1=300");
    }

    /** 不用活动、点名别的活动：会员价照给；点名的满减因此用不上时，按不带会员价算，不报错 */
    @Test
    void theMemberPriceDoesNotDependOnTheActivityChoice() {
        assertThat(priced(cart("USER-1", "CNY", listed(1, 10_000)), new Choice(ActivityMode.NONE, null, null)))
                .isEqualTo("9500 GOLD=500");
        cut(30_000, 1000);
        assertThat(priced(cart("USER-1", "CNY", listed(3, 10_000)), new Choice(ActivityMode.EXPLICIT, List.of("CUT"), null)))
                .isEqualTo("29000 CUT=1000");
        running.clear();
        item("FLASH", true, price -> 200);
        assertThat(priced(cart("USER-1", "CNY", listed(1, 10_000)), new Choice(ActivityMode.NONE, null, null)))
                .as("价签上的特价也要比").isEqualTo("9500 GOLD=500");
    }

    /** 随便组合：会员从不比散客贵 */
    @ParameterizedTest
    @EnumSource(value = ActivityMode.class, names = {"AUTO", "NONE"})
    void aMemberNeverPaysMoreThanAWalkIn(ActivityMode mode) {
        var random = new java.util.Random(7);
        var choice = new Choice(mode, null, null);
        for (int n = 0; n < 300; n++) {
            running.clear();
            long flash = random.nextInt(3000);
            item("FLASH", true, price -> price > 5000 ? Math.min(flash, price) : 0);
            cut(random.nextInt(40_000), 1 + random.nextInt(400));
            gold(7000 + random.nextInt(3000));
            var lines = new Line[] {listed(1 + random.nextInt(3), 1000 + random.nextInt(9000)),
                    listed(1 + random.nextInt(3), 1000 + random.nextInt(9000)), new Line("", null, 1, 700)};
            long member = Long.parseLong(priced(cart("USER-1", "CNY", lines), choice).split(" ")[0]);
            assertThat(member).isLessThanOrEqualTo(
                    Long.parseLong(priced(cart(null, "CNY", lines), choice).split(" ")[0]));
        }
    }

    // ------------------------------------------------------------------ 占用

    /** 会员价不占东西，照试算的记；整单活动按让出它的行重算 */
    @Test
    void occupyingRecordsTheQuotedMemberPrice() {
        when(activities.itemOffers(any(), anyList())).thenReturn(Set.of());
        when(activities.apply(any(), any(), any(), any(), any(), any(), any(), eq("CUT"), anyLong(), anyList()))
                .thenAnswer(a -> new OrderActivityService.Use("USE", "V", weights(a.getArgument(9)), true));
        var used = port.occupy("OS-1", cart("USER-1", "CNY", listed(1, 10_000), new Line("G2", "C1", 1, 8000)), List.of(
                Pick.activity("CUT", 400), Pick.memberPrice(new MemberPrice("GOLD", "LR-0", List.of(500L, 0L)))));
        assertThat(used).containsExactly(
                new Occupied(Kind.MEMBER_PRICE, "GOLD", null, "LR-0", List.of(10_000L, 8000L), List.of(500L, 0L)),
                new Occupied(Kind.ORDER_ACTIVITY, "CUT", "USE", "V", List.of(0L, 8000L), List.of(0L, 400L)));
        verifyNoInteractions(members);
    }
}

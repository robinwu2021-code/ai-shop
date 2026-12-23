package ai.neargo.shop.promotion.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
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
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Funder;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Kind;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Line;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Occupied;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Pick;
import ai.neargo.shop.spi.marketing.ActivityRefusal;
import ai.neargo.shop.promotion.service.OrderActivityService;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

/** 活动与券怎么排、摊在哪几行、占用的先后（TDD-试算与报价统一 §3.3、§6.4）。一个活动、一张券各减多少由替身给。 */
class OrderBenefitPortTest {
    private static final List<Line> LINES = List.of(new Line("G1", "C1", 2, 7500), new Line("G2", "C1", 1, 3300),
            new Line("", null, 1, 3400));
    private static final Choice AUTO = new Choice(ActivityMode.AUTO, null, null);

    private final OrderActivityService activities = mock(OrderActivityService.class);
    private final CouponPort coupons = mock(CouponPort.class);
    private final OrderBenefitPort port = new OrderBenefitPortImpl(activities, coupons, CashStepsFixture.taiwan(), mock(ai.neargo.shop.spi.member.MemberQueryPort.class));
    private final List<String> trace = new ArrayList<>();

    @BeforeEach
    void wire() {
        when(activities.itemOffers(any(), anyList())).thenAnswer(a -> {
            trace.add("锁" + a.getArgument(1));
            return Set.of("Z-ITEM");
        });
        when(activities.apply(any(), any(), any(), any(), any(), any(), any(), any(), anyLong(), anyList()))
                .thenAnswer(a -> {
                    String no = a.getArgument(7);
                    trace.add("占" + no);
                    return new OrderActivityService.Use("USE-" + no, "V-" + no,
                            weights(no, a.getArgument(9)), !"Z-ITEM".equals(no));
                });
        doAnswer(a -> trace.add("占券" + a.getArgument(1))).when(coupons).markUsed(any(), any(), any(), any());
    }

    @Test
    @DisplayName("费用行不进券的基数，也不摊券；试算与占用每行相同")
    void theFeeTakesNoPartInTheCoupon() {
        when(coupons.allocate(any(), eq("CP"), anyList())).thenAnswer(a -> {
            long base = a.<List<CouponPort.MerchantAmount>>getArgument(2).getFirst().goodsAmount();
            return new CouponPort.Allocation(base / 10, true,
                    List.of(new CouponPort.MerchantDiscount("E1", base / 10, "S1")), "九折");
        });
        var cart = new Cart("MAIN", "E1", "S1", "USER-1", "TWD", List.of(new Line("G1", "C1", 1, 4000),
                new Line("G2", "C1", 1, 4000), new Line("", null, 1, 3000, false, false, true)));

        var coupon = port.evaluate(cart, new Choice(ActivityMode.NONE, null, "CP")).applied().getFirst();
        assertThat(coupon.amountMinor()).isEqualTo(800);
        assertThat(coupon.lineMinor()).containsExactly(400L, 400L, 0L);
        assertThat(port.occupy("OS-1", cart, List.of(Pick.coupon("CP", 800))).getFirst().lineMinor())
                .isEqualTo(coupon.lineMinor());
    }

    /** Z-ITEM 只认 G1；其余按各行金额 */
    private static long[] weights(String no, List<OrderActivityService.Line> lines) {
        return lines.stream().mapToLong(l -> "Z-ITEM".equals(no) && !"G1".equals(l.goodsNo()) ? 0
                : l.quantity() * l.unitPriceMinor()).toArray();
    }

    private void running(String no, long off) {
        when(activities.evaluate(any(), any(), any(), any(), any(), eq(no), anyList())).thenAnswer(a ->
                new OrderActivityService.Offer(no, "活动 " + no, off, weights(no, a.getArgument(6)), !"Z-ITEM".equals(no), "V-" + no));
    }

    private void coupon(long off, boolean byMerchant) {
        when(coupons.allocate(any(), eq("CP-1"), anyList())).thenReturn(new CouponPort.Allocation(off, byMerchant,
                List.of(new CouponPort.MerchantDiscount("E1", off, "S1")), "九五折券"));
    }

    private static Cart cart(String userNo, String currency, List<Line> lines) {
        return new Cart("MAIN", "E1", "S1", userNo, currency, lines);
    }

    private static Cart member() {
        return cart("USER-1", "TWD", LINES);
    }

    private static void assertCode(ErrorCode code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    // ------------------------------------------------------------------ 试算

    @Test
    @DisplayName("★★★ 单品活动 → 整单活动（只在没减过的行上）→ 券（活动之后的金额）；每项带出资方、规则版本与每行减额")
    void oneCallAnswersEverything() {
        running("A-ORDER", 1300);
        running("Z-ITEM", 700);
        when(activities.running("MAIN", "E1", "S1")).thenReturn(List.of("A-ORDER", "Z-ITEM"));
        coupon(745, true);

        var result = port.evaluate(member(), new Choice(ActivityMode.AUTO, null, "CP-1"));

        assertThat(result.applied()).containsExactly(
                new Applied(Kind.ITEM_ACTIVITY, "Z-ITEM", "活动 Z-ITEM", Funder.MERCHANT, "V-Z-ITEM", 700, List.of(700L, 0L, 0L)),
                new Applied(Kind.ORDER_ACTIVITY, "A-ORDER", "活动 A-ORDER", Funder.MERCHANT, "V-A-ORDER", 1300,
                        List.of(0L, 600L, 700L)),
                new Applied(Kind.COUPON, "CP-1", "九五折券", Funder.MERCHANT, null, 700, List.of(400L, 100L, 200L)));
        assertThat(result.unused()).isEmpty();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<CouponPort.MerchantAmount>> base = ArgumentCaptor.forClass(List.class);
        verify(coupons).allocate(eq("USER-1"), eq("CP-1"), base.capture());
        assertThat(base.getValue()).containsExactly(new CouponPort.MerchantAmount("E1", 14200 - 700 - 1300, "S1"));
    }

    @Test
    @DisplayName("★★ 试算只读：不占名额、不占券")
    void evaluatingTakesNothing() {
        running("A1", 1000);
        when(activities.running(any(), any(), any())).thenReturn(List.of("A1"));
        coupon(700, true);
        port.evaluate(member(), new Choice(ActivityMode.AUTO, null, "CP-1"));
        verify(activities, never()).itemOffers(any(), anyList());
        verify(activities, never()).apply(any(), any(), any(), any(), any(), any(), any(), any(), anyLong(), anyList());
        verify(coupons, never()).markUsed(any(), any(), any(), any());
    }

    @Test
    @DisplayName("★★ 整单活动只用减得最多的，一样多用先列出来的；没用上的列出来")
    void theBestOrderOfferWins() {
        running("A1", 1000);
        running("A2", 2000);
        running("A3", 2000);
        when(activities.running(any(), any(), any())).thenReturn(List.of("A1", "A2", "A3"));
        var result = port.evaluate(member(), AUTO);
        assertThat(result.applied()).extracting(Applied::benefitNo).containsExactly("A2");
        assertThat(result.unused()).containsExactly("A1", "A3");
    }

    @Test
    @DisplayName("★★ 点名的用不上就报错；自动带出的跳过；不用活动时一个都不问")
    void namedActivitiesMustApply() {
        running("A1", 1000);
        running("A2", 2000);
        when(activities.evaluate(any(), any(), any(), any(), any(), eq("GONE"), anyList()))
                .thenThrow(BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE));
        when(activities.running(any(), any(), any())).thenReturn(List.of("A1", "GONE"));
        assertThat(port.evaluate(member(), AUTO).applied()).extracting(Applied::benefitNo).containsExactly("A1");
        assertCode(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE,
                () -> port.evaluate(member(), new Choice(ActivityMode.EXPLICIT, List.of("GONE"), null)));
        assertCode(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE,
                () -> port.evaluate(member(), new Choice(ActivityMode.EXPLICIT, List.of("A1", "A2"), null)));
        var none = mock(OrderActivityService.class);
        assertThat(new OrderBenefitPortImpl(none, coupons, CashStepsFixture.taiwan(), mock(ai.neargo.shop.spi.member.MemberQueryPort.class)).evaluate(member(),
                new Choice(ActivityMode.NONE, List.of("A1"), null)).applied()).isEmpty();
        verifyNoInteractions(none);
    }

    @Test
    @DisplayName("★★★ 顾客由调用方给：活动与券都按传进来的那个人判，散客就是没有顾客")
    void theCustomerIsWhoeverTheCallerSays() {
        running("A1", 1000);
        when(activities.running(any(), any(), any())).thenReturn(List.of("A1"));
        coupon(700, true);
        port.evaluate(member(), new Choice(ActivityMode.AUTO, null, "CP-1"));
        verify(activities, org.mockito.Mockito.atLeastOnce()).evaluate(any(), any(), any(), eq("USER-1"), any(), any(), anyList());
        verify(coupons).allocate(eq("USER-1"), any(), anyList());

        org.mockito.Mockito.clearInvocations(activities, coupons);
        port.evaluate(cart(null, "TWD", LINES), AUTO);
        verify(activities, never()).evaluate(any(), any(), any(), anyString(), any(), any(), anyList());
        assertCode(ErrorCode.BAD_REQUEST, () -> port.evaluate(cart(null, "TWD", LINES),
                new Choice(ActivityMode.NONE, null, "CP-1")));
        verifyNoMoreInteractions(coupons);
    }

    @Test
    @DisplayName("★★ 券：平台出资的、取整后不足一元的、减得比剩下还多的，都算用不上；有角分的币种不取整")
    void couponsThatDoNotFit() {
        var asked = new Choice(ActivityMode.NONE, null, "CP-1");
        coupon(700, false);
        assertCode(ErrorCode.COUPON_NOT_APPLICABLE, () -> port.evaluate(member(), asked));
        coupon(14300, true);
        assertCode(ErrorCode.COUPON_NOT_APPLICABLE, () -> port.evaluate(member(), asked));
        coupon(95, true);
        assertCode(ErrorCode.COUPON_NOT_APPLICABLE, () -> port.evaluate(member(), asked));
        assertThat(port.evaluate(cart("USER-1", "CNY", LINES), asked).applied().getFirst().amountMinor()).isEqualTo(95);
    }

    // ------------------------------------------------------------------ 占用、放回

    @Test
    @DisplayName("★★★ 占用的先后：先锁全部活动，单品、整单、券；活动号的次序不影响")
    void occupiesInOneOrder() {
        var used = port.occupy("SO-1", member(), List.of(Pick.coupon("CP-1", 700), Pick.activity("A-ORDER", 1300),
                Pick.activity("Z-ITEM", 700)));
        assertThat(trace).containsExactly("锁[A-ORDER, Z-ITEM]", "占Z-ITEM", "占A-ORDER", "占券CP-1");
        assertThat(used).containsExactly(
                new Occupied(Kind.ITEM_ACTIVITY, "Z-ITEM", "USE-Z-ITEM", "V-Z-ITEM", List.of(7500L, 0L, 0L),
                        List.of(700L, 0L, 0L)),
                new Occupied(Kind.ORDER_ACTIVITY, "A-ORDER", "USE-A-ORDER", "V-A-ORDER", List.of(0L, 3300L, 3400L),
                        List.of(0L, 600L, 700L)),
                new Occupied(Kind.COUPON, "CP-1", "CP-1", null, List.of(6800L, 2700L, 2700L), List.of(400L, 100L, 200L)));
        verify(coupons).markUsed("USER-1", "CP-1", "SO-1", new CouponPort.Allocation(700, true,
                List.of(new CouponPort.MerchantDiscount("E1", 700, "S1"))));
    }

    @Test
    @DisplayName("★★ 只有一个活动时不先锁一遍；一单两个整单活动、散客带券都不收")
    void refusesWhatDoesNotGoTogether() {
        port.occupy("SO-1", member(), List.of(Pick.activity("A1", 1000)));
        assertThat(trace).containsExactly("占A1");
        assertCode(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE, () -> port.occupy("SO-1", member(),
                List.of(Pick.activity("A1", 1000), Pick.activity("A2", 1000))));
        trace.clear();
        assertCode(ErrorCode.BAD_REQUEST, () -> port.occupy("SO-1", cart(null, "TWD", LINES),
                List.of(Pick.coupon("CP-1", 700))));
        assertThat(trace).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"CNY", "TWD"})
    @DisplayName("★★★ 随机三百车：每项摊到行的合计等于减额、不超过行金额；占用给的每行减额就是试算给的")
    void occupyingGivesTheSharesQuoted(String currency) {
        var random = new Random(20261223);
        long step = CashStepsFixture.taiwan().of(currency);
        when(activities.running(any(), any(), any())).thenReturn(List.of("A-ORDER", "Z-ITEM"));
        for (int n = 0; n < 300; n++) {
            var lines = new ArrayList<Line>();
            for (int i = 0, size = 2 + random.nextInt(8); i < size; i++) {
                lines.add(new Line("G" + (i + 1), "C1", 1 + random.nextInt(3), (10 + random.nextInt(500)) * step));
            }
            long rest = lines.stream().skip(1).mapToLong(Line::amountMinor).sum();
            running("Z-ITEM", Math.max(1, random.nextInt(10)) * step);
            running("A-ORDER", Math.max(1, random.nextLong(rest / step)) * step);
            coupon(Math.max(1, random.nextInt(9)) * step, true);
            var cart = cart("USER-1", currency, lines);
            var quoted = port.evaluate(cart, new Choice(ActivityMode.AUTO, null, "CP-1")).applied();
            assertThat(quoted).hasSize(3);
            for (var item : quoted) {
                assertThat(item.lineMinor().stream().mapToLong(Long::longValue).sum()).isEqualTo(item.amountMinor());
            }
            for (int i = 0; i < lines.size(); i++) {
                int at = i;
                assertThat(quoted).allMatch(q -> q.lineMinor().get(at) >= 0 && q.lineMinor().get(at) % step == 0);
                assertThat(quoted.stream().mapToLong(q -> q.lineMinor().get(at)).sum())
                        .isLessThanOrEqualTo(lines.get(i).amountMinor());
            }
            var used = port.occupy("SO-" + n, cart, quoted.stream().map(q -> q.kind().beforeCoupon()
                    ? Pick.activity(q.benefitNo(), q.amountMinor()) : Pick.coupon(q.benefitNo(), q.amountMinor())).toList());
            assertThat(used).extracting(Occupied::kind).containsExactlyElementsOf(quoted.stream().map(Applied::kind).toList());
            assertThat(used).extracting(Occupied::lineMinor)
                    .containsExactlyElementsOf(quoted.stream().map(Applied::lineMinor).toList());
        }
    }

    @Test
    @DisplayName("★★ 放回：活动与券可以分开放；整单退完两样都放")
    void releases() {
        port.releaseActivities("SO-1");
        verify(activities).release("SO-1");
        verifyNoInteractions(coupons);
        port.releaseCoupon("SO-2");
        verify(coupons).release("SO-2");
        port.release("SO-3");
        verify(activities).release("SO-3");
        verify(coupons).release("SO-3");
        verifyNoMoreInteractions(activities, coupons);
    }

    // ------------------------------------------------------------------ 限时特价（§6.5）

    /** 一个单品活动：给出它在每件货上每件减多少；看不到的行（让出的）不减 */
    private void item(String no, boolean limitedPrice, java.util.Map<String, Long> perPiece) {
        java.util.function.Function<List<OrderActivityService.Line>, long[]> off = lines -> lines.stream()
                .mapToLong(l -> perPiece.getOrDefault(l.goodsNo(), 0L) * l.quantity()).toArray();
        when(activities.evaluate(any(), any(), any(), any(), any(), eq(no), anyList())).thenAnswer(a -> {
            long[] weights = off.apply(a.getArgument(6));
            long sum = java.util.Arrays.stream(weights).sum();
            return sum == 0 ? null : new OrderActivityService.Offer(no, no, sum, weights, false, "V", limitedPrice);
        });
        when(activities.apply(any(), any(), any(), any(), any(), any(), any(), eq(no), anyLong(), anyList()))
                .thenAnswer(a -> {
                    long[] weights = off.apply(a.getArgument(9));
                    assertThat(java.util.Arrays.stream(weights).sum()).as(no).isEqualTo(a.<Long>getArgument(8));
                    return new OrderActivityService.Use("USE-" + no, "V", weights, false);
                });
    }

    private static Cart shelf(Line... lines) {
        return cart("USER-1", "TWD", List.of(lines));
    }

    private static List<String> takenOff(OrderBenefitPort.Result result) {
        return result.applied().stream().map(a -> a.benefitNo() + a.lineMinor()).toList();
    }

    /** 试算给的每一项都占得到，每行减额一样 */
    private void occupiesTheSame(Cart cart, OrderBenefitPort.Result quoted) {
        when(activities.itemOffers(any(), anyList())).thenReturn(Set.copyOf(quoted.applied().stream()
                .filter(a -> a.kind() == Kind.ITEM_ACTIVITY).map(Applied::benefitNo).toList()));
        var picks = quoted.applied().stream().map(a -> Pick.activity(a.benefitNo(), a.amountMinor(),
                a.kind() != Kind.ITEM_ACTIVITY ? null : java.util.stream.IntStream.range(0, a.lineMinor().size())
                        .filter(i -> a.lineMinor().get(i) > 0).boxed().toList())).toList();
        assertThat(port.occupy("SO-1", cart, picks)).extracting(o -> o.benefitNo() + o.lineMinor())
                .containsExactlyInAnyOrderElementsOf(takenOff(quoted));
    }

    @Test
    @DisplayName("★★★ 按标价卖的行，不用活动、只点名别的活动时照样有特价；改过价的行没有")
    void theLimitedPriceIsOnTheTagWhateverTheCashierChose() {
        item("FLASH", true, java.util.Map.of("G1", 500L));
        running("A-ORDER", 1000);
        when(activities.limitedPrices("MAIN", "E1", "S1")).thenReturn(List.of("FLASH"));
        var tagged = shelf(new Line("G1", "C1", 2, 5000, true), new Line("G2", "C1", 1, 3300, true));
        var none = port.evaluate(tagged, new Choice(ActivityMode.NONE, null, null));
        assertThat(takenOff(none)).containsExactly("FLASH[1000, 0]");
        assertThat(none.unused()).isEmpty();
        occupiesTheSame(tagged, none);
        // 点名整单活动：特价减过的行让出
        assertThat(takenOff(port.evaluate(tagged, new Choice(ActivityMode.EXPLICIT, List.of("A-ORDER"), null))))
                .containsExactly("FLASH[1000, 0]", "A-ORDER[0, 1000]");
        // 点了特价自己：只占一次
        assertThat(takenOff(port.evaluate(tagged, new Choice(ActivityMode.EXPLICIT, List.of("FLASH"), null))))
                .containsExactly("FLASH[1000, 0]");

        var repriced = shelf(repriced("G1", 2, 4800), new Line("G1", "C1", 1, 2500, true));
        var mixed = port.evaluate(repriced, new Choice(ActivityMode.NONE, null, null));
        assertThat(takenOff(mixed)).containsExactly("FLASH[0, 500]");
        occupiesTheSame(repriced, mixed);
    }

    @Test
    @DisplayName("★★★ 一行至多一项：特价之间取减得最多的；特价碰上买赠逐行取减得多的，一样多给特价")
    void eachLineTakesTheBetterItemOffer() {
        item("F1", true, java.util.Map.of("G1", 300L, "G2", 200L));
        item("F2", true, java.util.Map.of("G1", 500L, "G2", 100L));
        item("GIFT", false, java.util.Map.of("G1", 400L, "G2", 900L, "G3", 100L));
        var cart = shelf(new Line("G1", "C1", 1, 5000, true), new Line("G2", "C1", 1, 5000, true),
                new Line("G3", "C1", 1, 5000, true));
        when(activities.running(any(), any(), any())).thenReturn(List.of("F1", "F2"));
        var prices = port.evaluate(cart, AUTO);
        assertThat(takenOff(prices)).containsExactly("F1[0, 200, 0]", "F2[500, 0, 0]");
        occupiesTheSame(cart, prices);

        when(activities.running(any(), any(), any())).thenReturn(List.of("F1", "F2", "GIFT"));
        var all = port.evaluate(cart, AUTO);
        assertThat(takenOff(all)).containsExactly("F2[500, 0, 0]", "GIFT[0, 900, 100]");
        assertThat(all.unused()).containsExactly("F1");
        occupiesTheSame(cart, all);

        item("GIFT", false, java.util.Map.of("G1", 500L));
        assertThat(takenOff(port.evaluate(cart, AUTO))).containsExactly("F1[0, 200, 0]", "F2[500, 0, 0]");
        // 店员点了名的先给，自动的特价只在剩下的行上
        item("GIFT", false, java.util.Map.of("G1", 400L));
        when(activities.limitedPrices(any(), any(), any())).thenReturn(List.of("F1", "F2"));
        assertThat(takenOff(port.evaluate(cart, new Choice(ActivityMode.EXPLICIT, List.of("GIFT"), null))))
                .containsExactly("GIFT[400, 0, 0]", "F1[0, 200, 0]");
    }

    // ------------------------------------------------------------------ 店员改过价的行（§9 Q10）

    private static Line repriced(String goodsNo, int quantity, long amount) {
        return new Line(goodsNo, "C1", quantity, amount, false, true);
    }

    @Test
    @DisplayName("★★★ 改过价的行：特价、买赠都不给，自动带出与点名都一样；同一件货没改价的行照给，占用与试算相同")
    void repricedLinesTakeNoItemOffer() {
        item("FLASH", true, java.util.Map.of("G1", 500L));
        item("GIFT", false, java.util.Map.of("G2", 900L));
        when(activities.running(any(), any(), any())).thenReturn(List.of("FLASH", "GIFT"));
        var all = shelf(repriced("G1", 2, 9500), repriced("G2", 1, 3000));
        assertThat(port.evaluate(all, AUTO)).isEqualTo(new OrderBenefitPort.Result(List.of(), List.of()));
        assertCode(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE,
                () -> port.evaluate(all, new Choice(ActivityMode.EXPLICIT, List.of("FLASH"), null)));

        var mixed = shelf(repriced("G1", 2, 9500), new Line("G1", "C1", 1, 5000, true), repriced("G2", 1, 3000),
                new Line("G2", "C1", 1, 5000, true));
        for (var choice : List.of(AUTO, new Choice(ActivityMode.EXPLICIT, List.of("FLASH", "GIFT"), null))) {
            var result = port.evaluate(mixed, choice);
            assertThat(takenOff(result)).containsExactly("FLASH[0, 500, 0, 0]", "GIFT[0, 0, 0, 900]");
            occupiesTheSame(mixed, result);
        }
    }

    @Test
    @DisplayName("★★★ 改过价的行照样参加整单活动与券，按改后的价算；没让出的特价行仍不参加")
    void repricedLinesStillCountForOrderOffersAndCoupons() {
        item("FLASH", true, java.util.Map.of("G1", 500L));
        running("A-ORDER", 1000);
        when(activities.running(any(), any(), any())).thenReturn(List.of("A-ORDER", "FLASH"));
        coupon(700, true);
        var cart = shelf(repriced("G1", 1, 9500), new Line("G1", "C1", 1, 10_000, true));
        var result = port.evaluate(cart, new Choice(ActivityMode.AUTO, null, "CP-1"));
        assertThat(takenOff(result).subList(0, 2)).containsExactly("FLASH[0, 500]", "A-ORDER[1000, 0]");
        verify(coupons).allocate(any(), any(), eq(List.of(new CouponPort.MerchantAmount("E1", 19_500 - 1500, "S1"))));
    }

    @Test
    @DisplayName("★★ 行业自己定价的行不是店员改价：自动带出时照旧有单品优惠")
    void pricesSetByTheIndustryAreNotRepriced() {
        item("FLASH", true, java.util.Map.of("G1", 500L));
        when(activities.running(any(), any(), any())).thenReturn(List.of("FLASH"));
        assertThat(takenOff(port.evaluate(shelf(new Line("G1", "C1", 2, 9500)), AUTO))).containsExactly("FLASH[1000]");
    }

    // ------------------------------------------------------------------ 用不上的原因（TDD-收银读端补字段与小修 §2.11）

    private static java.util.Map<String, Object> refused(Runnable action) {
        var data = new java.util.HashMap<String, Object>();
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ai.neargo.shop.common.BizDetailedException.class, e -> {
            assertThat(e.errorCode()).isEqualTo(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
            data.putAll(e.details());
        });
        return data;
    }

    private java.util.Map<String, Object> named(Cart cart, String... nos) {
        return refused(() -> port.evaluate(cart, new Choice(ActivityMode.EXPLICIT, List.of(nos), null)));
    }

    private static java.util.Map<String, Object> entry(String no, String reason) {
        return java.util.Map.of("activityNo", no, "reason", reason);
    }

    private void refusing(String no, ActivityRefusal why) {
        when(activities.refusal(any(), any(), any(), any(), any(), eq(no), anyList())).thenReturn(why);
    }

    @Test
    @DisplayName("★★ 点名的用不上：每一个都列出原因与差多少；说不出原因的是 UNKNOWN，不猜")
    void everyNamedActivityThatFailsSaysWhy() {
        running("A1", 1000);
        refusing("B-SHORT", ActivityRefusal.amountShort(1500));
        var data = named(member(), "A1", "B-SHORT", "C-GONE");
        assertThat(data).containsEntry("activityNo", "B-SHORT").containsEntry("reason", "THRESHOLD_NOT_MET")
                .containsEntry("shortMinor", 1500L).doesNotContainKey("shortQty");
        assertThat(data.get("unusable")).isEqualTo(List.of(java.util.Map.of("activityNo", "B-SHORT",
                "reason", "THRESHOLD_NOT_MET", "shortMinor", 1500L), entry("C-GONE", "UNKNOWN")));
    }

    @Test
    @DisplayName("★★ 两个整单活动只用减得多的，另一个是不同用；自动带出时照旧只列出来，不问原因")
    void theSmallerOrderActivityIsExclusive() {
        running("A1", 1000);
        running("A2", 2000);
        assertThat(named(member(), "A1", "A2").get("unusable")).isEqualTo(List.of(entry("A1", "EXCLUSIVE")));
        when(activities.running(any(), any(), any())).thenReturn(List.of("A1", "A2", "GONE"));
        org.mockito.Mockito.clearInvocations(activities);
        assertThat(port.evaluate(member(), AUTO).unused()).containsExactly("A1");
        verify(activities, never()).refusal(any(), any(), any(), any(), any(), any(), anyList());
    }

    @Test
    @DisplayName("★★★ 单品优惠占走了行，剩下的不够整单活动：说行已享单品优惠，并带还差多少")
    void linesTakenByAnItemOffer() {
        item("FLASH", true, java.util.Map.of("G1", 500L));
        // 滿 100 元：整车 128 元够，让出特价那一行剩 33 元
        when(activities.evaluate(any(), any(), any(), any(), any(), eq("ORDER"), anyList())).thenAnswer(a -> {
            long[] weights = weights("ORDER", a.getArgument(6));
            return java.util.Arrays.stream(weights).sum() < 10000 ? null
                    : new OrderActivityService.Offer("ORDER", "滿百折", 1000, weights, true, "V");
        });
        refusing("ORDER", ActivityRefusal.amountShort(6700));
        var cart = shelf(new Line("G1", "C1", 1, 9500, true), new Line("G2", "C1", 1, 3300, true));
        assertThat(named(cart, "FLASH", "ORDER").get("unusable")).isEqualTo(List.of(java.util.Map.of(
                "activityNo", "ORDER", "reason", "LINES_HAVE_ITEM_OFFER", "shortMinor", 6700L)));

        // 两个特价抢同一行，减得少的没分到行
        item("FLASH-2", true, java.util.Map.of("G1", 300L));
        assertThat(named(cart, "FLASH", "FLASH-2").get("unusable"))
                .isEqualTo(List.of(entry("FLASH-2", "LINES_HAVE_ITEM_OFFER")));
    }

    @Test
    @DisplayName("★★ 只差在店员改过价：说改过价；没改价也用不上的，说它自己的原因")
    void repricedLinesAreNamedAsTheReason() {
        item("FLASH", true, java.util.Map.of("G1", 500L));
        assertThat(named(shelf(repriced("G1", 1, 9500)), "FLASH")).containsEntry("reason", "LINES_REPRICED");
        refusing("FLASH", ActivityRefusal.of(ActivityRefusal.Reason.GOODS_NOT_ELIGIBLE));
        assertThat(named(shelf(repriced("G2", 1, 9500)), "FLASH")).containsEntry("reason", "GOODS_NOT_ELIGIBLE");
    }

    @Test
    @DisplayName("★★ 占用时才用不上：名额用完、金额变了、分不清，各说各的")
    void occupyingSaysWhyToo() {
        running("A1", 1000);
        org.mockito.Mockito.doThrow(BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE)).when(activities).apply(any(), any(), any(), any(),
                any(), any(), any(), eq("A1"), anyLong(), anyList());
        assertThat(refused(() -> port.occupy("SO-1", member(), List.of(Pick.activity("A1", 900)))))
                .containsEntry("reason", "AMOUNT_CHANGED");
        assertThat(refused(() -> port.occupy("SO-1", member(), List.of(Pick.activity("A1", 1000)))))
                .containsEntry("reason", "UNKNOWN");
        refusing("A1", ActivityRefusal.of(ActivityRefusal.Reason.QUOTA_USED_UP));
        assertThat(refused(() -> port.occupy("SO-1", member(), List.of(Pick.activity("A1", 1000)))))
                .containsEntry("activityNo", "A1").containsEntry("reason", "QUOTA_USED_UP");
    }
}

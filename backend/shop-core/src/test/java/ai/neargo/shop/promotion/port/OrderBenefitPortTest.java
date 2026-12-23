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
import ai.neargo.shop.spi.marketing.PosActivityPort;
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

    private final PosActivityPort activities = mock(PosActivityPort.class);
    private final CouponPort coupons = mock(CouponPort.class);
    private final OrderBenefitPort port = new OrderBenefitPortImpl(activities, coupons, CashStepsFixture.taiwan());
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
                    return new PosActivityPort.Use("USE-" + no, "V-" + no,
                            weights(no, a.getArgument(9)), !"Z-ITEM".equals(no));
                });
        doAnswer(a -> trace.add("占券" + a.getArgument(1))).when(coupons).markUsed(any(), any(), any(), any());
    }

    /** Z-ITEM 只认 G1；其余按各行金额 */
    private static long[] weights(String no, List<PosActivityPort.Line> lines) {
        return lines.stream().mapToLong(l -> "Z-ITEM".equals(no) && !"G1".equals(l.goodsNo()) ? 0
                : l.quantity() * l.unitPriceMinor()).toArray();
    }

    private void running(String no, long off) {
        when(activities.evaluate(any(), any(), any(), any(), any(), eq(no), anyList())).thenAnswer(a ->
                new PosActivityPort.Offer(no, "活动 " + no, off, weights(no, a.getArgument(6)), !"Z-ITEM".equals(no), "V-" + no));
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
        var none = mock(PosActivityPort.class);
        assertThat(new OrderBenefitPortImpl(none, coupons, CashStepsFixture.taiwan()).evaluate(member(),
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
            var used = port.occupy("SO-" + n, cart, quoted.stream().map(q -> q.kind().activity()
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
        verify(activities).cancel("SO-1");
        verifyNoInteractions(coupons);
        port.releaseCoupon("SO-2");
        verify(coupons).release("SO-2");
        port.release("SO-3");
        verify(activities).cancel("SO-3");
        verify(coupons).release("SO-3");
        verifyNoMoreInteractions(activities, coupons);
    }
}

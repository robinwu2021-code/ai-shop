package ai.neargo.shop.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.AllocationCases.Outcome;
import java.util.Currency;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** 三个行业现在的下限：零售柜台 0 元、美业大于 0、餐饮 1 元，与收成一份之前各自的判断相同。 */
class LeastDueTest {

    @Test
    void retailMayChargeNothing() {
        assertThatCode(() -> LeastDue.NOTHING.require(0, "TWD")).doesNotThrowAnyException();
    }

    @Test
    void beautyMustChargeSomething() {
        assertThatCode(() -> LeastDue.ABOVE_ZERO.require(1, "CNY")).as("人民币可以到 0.01 元").doesNotThrowAnyException();
        refused(LeastDue.ABOVE_ZERO, 0, "CNY");
    }

    @Test
    void foodChargesAtLeastOneYuan() {
        assertThatCode(() -> LeastDue.ONE_UNIT.require(100, "TWD")).doesNotThrowAnyException();
        refused(LeastDue.ONE_UNIT, 99, "CNY");
        assertThat(LeastDue.ONE_UNIT.minor("JPY")).as("没有角分的币种，1 元就是 1").isEqualTo(1);
    }

    /** 餐饮结帐的整条换算（{@code DiningPostpayCheckoutTest} 的数）：45 元菜、2 元服务费，最多减到剩 1 元 */
    @Test
    void foodCheckoutSamplesStayTheSame() {
        assertThat(food(450L, null, 4_500, 200, "TWD", 100)).as("4.5 元取到 4 元").isEqualTo(400);
        assertThat(food(4_400L, null, 4_500, 0, "TWD", 100)).isEqualTo(4_400);
        assertThat(food(null, 9_000, 1_005, 0, "CNY", 1)).isEqualTo(100);
        assertThatThrownBy(() -> food(4_500L, null, 4_500, 0, "TWD", 100)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> food(4_600L, null, 4_500, 200, "TWD", 100)).as("服务费不能拿来抵")
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> food(50L, null, 4_500, 0, "TWD", 100)).as("取整后一分没减")
                .isInstanceOf(BizException.class);
    }

    /** 餐饮插件换成公共件之后的写法，与它现在的（{@code ManualDiscounts.off}）逐分相同 */
    @Test
    void foodCanSwitchWithoutChangingAnyResult() {
        var random = new Random(20261226);
        for (int round = 0; round < 200_000; round++) {
            boolean whole = random.nextBoolean();
            String currency = whole ? "TWD" : "CNY";
            long step = whole ? 100 : 1;
            long goods = random.nextLong(20_000);
            long fee = random.nextInt(3) == 0 ? random.nextLong(500) : 0;
            Long amount = random.nextBoolean() ? 1 + random.nextLong(21_000) : null;
            Integer rate = amount == null ? random.nextInt(10_000) : null;
            assertThat(Outcome.of(() -> new long[]{food(amount, rate, goods, fee, currency, step)}))
                    .as("%s / %s / %s + %s %s", amount, rate, goods, fee, currency)
                    .isEqualTo(Outcome.of(() -> new long[]{legacyFood(amount, rate, goods, fee, currency, step)}));
        }
    }

    private static long food(Long amount, Integer rate, long goods, long fee, String currency, long step) {
        long off = CashStepPolicy.floor(amount != null ? amount : ManualOff.percent(goods, rate, step), step);
        if (off <= 0 || off > goods) throw BizException.of(ErrorCode.STORE_ORDER_TOTAL_INVALID);
        LeastDue.ONE_UNIT.require(goods + fee - off, currency);
        return off;
    }

    private static long legacyFood(Long amount, Integer rate, long goods, long fee, String currency, long step) {
        long asked = amount != null ? amount
                : step == 1 ? goods - (Math.multiplyExact(goods, (long) rate) + 5_000) / 10_000
                : Math.multiplyExact(goods, 10_000L - rate) / 10_000;
        long off = asked - Math.floorMod(asked, step);
        long least = (long) Math.pow(10, Currency.getInstance(currency).getDefaultFractionDigits());
        if (off <= 0 || off > goods || goods + fee - off < least)
            throw BizException.of(ErrorCode.STORE_ORDER_TOTAL_INVALID);
        return off;
    }

    private static void refused(LeastDue least, long due, String currency) {
        assertThatThrownBy(() -> least.require(due, currency)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.STORE_ORDER_TOTAL_INVALID));
    }
}

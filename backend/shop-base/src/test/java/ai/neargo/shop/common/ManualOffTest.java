package ai.neargo.shop.common;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.AllocationCases.Outcome;
import ai.neargo.shop.common.promotion.CouponCalculation;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** 按比例改价减多少，与收成一份之前零售、餐饮的两份逐分相同。 */
class ManualOffTest {
    private static final int ROUNDS = 200_000;

    @Test
    void centsRoundThePayableAndWholeUnitsRoundTheReductionDown() {
        assertThat(ManualOff.percent(1_005, 9_000, 1)).as("应付 904.5 进到 905").isEqualTo(100);
        assertThat(ManualOff.percent(1_015, 9_000, 1)).as("应付 913.5 进到 914").isEqualTo(101);
        assertThat(ManualOff.percent(48_050, 9_000, 100)).as("收到步长由调用方做").isEqualTo(4_805);
        assertThat(ManualOff.percent(1_005, 10_000, 1)).isZero();
        assertThat(ManualOff.percent(1_005, 0, 1)).isEqualTo(1_005);
        assertThat(ManualOff.percent(0, 9_000, 100)).isZero();
    }

    @Test
    void matchesTheOldFormula() {
        var random = new Random(20261225);
        for (int round = 0; round < ROUNDS; round++) {
            long bound = switch (random.nextInt(4)) {
                case 0 -> 100;
                case 1 -> 5_000_000;
                case 2 -> Long.MAX_VALUE / 10_000 + 2;
                default -> Long.MAX_VALUE;
            };
            same(random.nextInt(10) == 0 ? -random.nextLong(bound) : random.nextLong(bound), random.nextInt(-1, 10_002),
                    AllocationCases.step(random));
        }
        for (long base : new long[]{Long.MIN_VALUE, -1, 0, 1, 99, 100, Long.MAX_VALUE / 10_000, Long.MAX_VALUE / 10_000 + 1,
                Long.MAX_VALUE})
            for (int rate : new int[]{Integer.MIN_VALUE, -1, 0, 1, 4_999, 5_000, 9_999, 10_000, 10_001, Integer.MAX_VALUE})
                for (long step : new long[]{0, 1, 10, 100}) same(base, rate, step);
    }

    /** 券的减额一律向下取，有角分的币种会差一分，所以没有并进来 */
    @Test
    void couponsRoundTheOtherWay() {
        assertThat(CouponCalculation.discount("PERCENT", 9_000L, null, 1_001)).isEqualTo(100);
        assertThat(ManualOff.percent(1_001, 9_000, 1)).isEqualTo(100);
        assertThat(CouponCalculation.discount("PERCENT", 9_000L, null, 1_006)).isEqualTo(100);
        assertThat(ManualOff.percent(1_006, 9_000, 1)).isEqualTo(101);
    }

    private static void same(long base, int rate, long step) {
        assertThat(Outcome.of(() -> new long[]{ManualOff.percent(base, rate, step)}))
                .as(base + " / " + rate + " / " + step)
                .isEqualTo(Outcome.of(() -> new long[]{legacy(base, rate, step)}));
    }

    /** {@code StoreOrderBenefitPricing.reprice} 与 {@code ManualDiscounts.off} 里的那一段（81f85fa059），两份逐字相同 */
    private static long legacy(long base, Integer payableRateBp, long step) {
        return step == 1 ? base - (Math.multiplyExact(base, (long) payableRateBp) + 5_000) / 10_000
                : Math.multiplyExact(base, 10_000L - payableRateBp) / 10_000;
    }
}

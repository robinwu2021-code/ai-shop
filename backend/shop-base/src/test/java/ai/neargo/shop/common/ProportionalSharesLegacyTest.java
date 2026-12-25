package ai.neargo.shop.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.AllocationCases.Outcome;
import ai.neargo.shop.common.pricing.PricingFeeAllocation;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * 按比例分摊与费用分摊收成一个内核之后，每一份都与合并前相同。合并前的两份实现原样留在下面作对照。
 *
 * <p>只有一种输入与合并前不同：行金额合计、或合计乘步长超出 {@code long} 时，{@link ProportionalShares} 以前可能抛
 * {@link ArithmeticException}，现在照算。
 */
class ProportionalSharesLegacyTest {
    private static final int ROUNDS = 200_000;
    private static final BigInteger MAX = BigInteger.valueOf(Long.MAX_VALUE);

    @Test
    void proportionalSharesMatchTheOldOnes() {
        var random = new Random(20261225);
        int computed = 0;
        for (int round = 0; round < ROUNDS; round++) {
            long[] amounts = AllocationCases.amounts(random, true);
            long total = AllocationCases.total(random, amounts);
            long step = AllocationCases.step(random);
            if (same(total, amounts, step)) computed++;
        }
        assertThat(computed).as("多数用例要真的摊得出来").isGreaterThan(ROUNDS / 2);
    }

    @Test
    void feeAllocationMatchesTheOldOne() {
        var random = new Random(3);
        for (int round = 0; round < ROUNDS; round++) {
            long[] amounts = AllocationCases.amounts(random, random.nextInt(20) == 0);
            sameFee(AllocationCases.total(random, amounts), boxed(amounts), AllocationCases.step(random));
        }
    }

    @Test
    void edgesMatchTheOldOnes() {
        long max = Long.MAX_VALUE;
        long[][] lines = {{}, {0}, {1}, {-1}, {100}, {150}, {max}, {0, 0, 0}, {1, 1, 1}, {0, 5, 0}, {-3, 5, 7}, {3_050, 0},
                {783, 217}, {250, 250}, {max - 50, 50}, {max / 2, max / 2}, {max - 1, 1}, {max, 0}, {max, 1}, {max, max}};
        long[] totals = {Long.MIN_VALUE, -101, -100, -1, 0, 1, 2, 3, 99, 100, 101, 1_050, max - 1, max};
        for (long[] amounts : lines) {
            for (long total : totals) {
                for (long step : new long[]{1, 10, 100, 0}) {
                    same(total, amounts, step);
                    sameFee(total, boxed(amounts), step);
                }
            }
        }
    }

    @Test
    void missingWeightsFailAsBefore() {
        for (long step : new long[]{1, 100}) {
            sameFee(100, null, step);
            sameFee(100, Arrays.asList(1L, null), step);
            sameFee(100, Collections.singletonList(null), step);
            assertThatThrownBy(() -> ProportionalShares.allocate(1, null, step)).isInstanceOf(NullPointerException.class);
        }
        assertThatThrownBy(() -> ProportionalShares.toStep(null, 100)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void theEntriesKeepTheirOwnRules() {
        assertThat(ProportionalShares.allocate(1_001, new long[]{0, 0})).as("没有权重就不摊").containsExactly(0, 0);
        assertThat(PricingFeeAllocation.allocate(1_001, List.of(0L, 0L))).as("费用平均分").containsExactly(501L, 500L);
        assertThat(ProportionalShares.allocate(1_050, new long[]{1_000, 1_050}, 100)).as("零头给还有余地的行")
                .containsExactly(500, 550);
        assertThat(PricingFeeAllocation.allocate(1_050, List.of(1_000L, 1_050L), 100)).as("零头留第一份")
                .containsExactly(550L, 500L);
        assertThat(ProportionalShares.allocate(10, new long[]{-5, 5})).as("负权重不摊").containsExactly(0, 10);
        assertThatThrownBy(() -> PricingFeeAllocation.allocate(10, List.of(-5L, 5L)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** @return 合并前算得出来 */
    private static boolean same(long total, long[] amounts, long step) {
        long[] before = amounts.clone();
        var old = Outcome.of(() -> LegacyProportionalShares.allocate(total, amounts, step));
        assertSame(old, () -> ProportionalShares.allocate(total, amounts, step), total, amounts, step);
        if (step != 0) assertSame(Outcome.of(() -> LegacyProportionalShares.toStep(amounts, step)),
                () -> ProportionalShares.toStep(amounts, step), Arrays.stream(amounts).sum(), amounts, step);
        assertThat(amounts).as("不改传进来的数组").isEqualTo(before);
        return old.error() == null;
    }

    private static void assertSame(Outcome old, Supplier<long[]> call, long total, long[] amounts, long step) {
        var now = Outcome.of(call);
        if (now.equals(old)) return;
        String input = total + " / " + Arrays.toString(amounts) + " / " + step;
        var sum = Arrays.stream(amounts).filter(a -> a > 0).mapToObj(BigInteger::valueOf)
                .reduce(BigInteger.ZERO, BigInteger::add);
        assertThat(sum.multiply(BigInteger.valueOf(Math.max(1, step)))).as("只准在超出 long 时不同：" + input).isGreaterThan(MAX);
        assertThat(old.error()).as(input).isEqualTo(ArithmeticException.class);
        assertThat(now.error()).as(input).isNull();
        long[] shares = call.get();
        assertThat(Arrays.stream(shares).min().orElseThrow()).as(input).isNotNegative();
        assertThat(Arrays.stream(shares).reduce(0, Math::addExact)).as(input).isEqualTo(Math.max(0, total));
    }

    private static void sameFee(long amount, List<Long> weights, long step) {
        String input = amount + " / " + weights + " / " + step;
        assertThat(fee(() -> PricingFeeAllocation.allocate(amount, weights, step))).as(input)
                .isEqualTo(fee(() -> LegacyPricingFeeAllocation.allocate(amount, weights, step)));
        assertThat(fee(() -> PricingFeeAllocation.allocate(amount, weights))).as(input)
                .isEqualTo(fee(() -> LegacyPricingFeeAllocation.allocate(amount, weights)));
    }

    private static Outcome fee(Supplier<List<Long>> call) {
        return Outcome.of(() -> call.get().stream().mapToLong(Long::longValue).toArray());
    }

    private static List<Long> boxed(long[] values) {
        return Arrays.stream(values).boxed().toList();
    }

    // ------------------------------------------------------------------ 合并前的两份实现（81f85fa059），原样

    private static final class LegacyProportionalShares {

        public static long[] allocate(long total, long[] weights) {
            long[] out = new long[weights.length];
            long sumW = Arrays.stream(weights).filter(w -> w > 0).reduce(0L, Math::addExact);
            if (total <= 0 || sumW <= 0) {
                return out;
            }
            long[] rem = new long[weights.length];
            long given = 0;
            BigInteger totalMinor = BigInteger.valueOf(total);
            BigInteger denominator = BigInteger.valueOf(sumW);
            for (int i = 0; i < weights.length; i++) {
                long w = Math.max(0, weights[i]);
                var split = totalMinor.multiply(BigInteger.valueOf(w)).divideAndRemainder(denominator);
                out[i] = split[0].longValueExact();
                rem[i] = split[1].longValueExact();
                given += out[i];
            }
            Integer[] order = byRemainder(rem);
            for (int k = 0; given < total; k++) {
                int i = order[k % order.length];
                if (weights[i] > 0) {
                    out[i]++;
                    given++;
                }
            }
            return out;
        }

        public static long[] allocate(long total, long[] amounts, long step) {
            if (step == 1) return allocate(total, amounts);
            long[] out = new long[amounts.length];
            long sum = Arrays.stream(amounts).filter(a -> a > 0).reduce(0L, Math::addExact);
            if (total <= 0 || sum <= 0) return out;
            if (total > sum) throw new IllegalArgumentException("Total exceeds line amounts");
            long[] rem = new long[amounts.length];
            long left = total;
            var denominator = BigInteger.valueOf(sum).multiply(BigInteger.valueOf(step));
            for (int i = 0; i < amounts.length; i++) {
                var split = BigInteger.valueOf(total).multiply(BigInteger.valueOf(Math.max(0, amounts[i])))
                        .divideAndRemainder(denominator);
                out[i] = split[0].longValueExact() * step;
                rem[i] = split[1].longValueExact();
                left -= out[i];
            }
            Integer[] order = byRemainder(rem);
            for (int i : order) {
                if (left < step) break;
                if (out[i] + step > amounts[i]) continue;
                out[i] += step;
                left -= step;
            }
            for (int i : order) {
                long more = Math.min(left, Math.max(0, amounts[i]) - out[i]);
                out[i] += more;
                left -= more;
            }
            return out;
        }

        public static long[] toStep(long[] shares, long step) {
            long total = Arrays.stream(shares).reduce(0L, Math::addExact);
            if (step == 1 || total % step != 0) return shares.clone();
            return Arrays.stream(allocate(total / step, shares)).map(units -> units * step).toArray();
        }

        private static Integer[] byRemainder(long[] rem) {
            Integer[] order = new Integer[rem.length];
            Arrays.setAll(order, i -> i);
            Arrays.sort(order, (x, y) -> rem[x] != rem[y] ? Long.compare(rem[y], rem[x]) : Integer.compare(x, y));
            return order;
        }
    }

    private static final class LegacyPricingFeeAllocation {

        public static List<Long> allocate(long amount, List<Long> originalWeights, long step) {
            if (step == 1) return allocate(amount, originalWeights);
            var shares = new ArrayList<>(allocate(amount / step, originalWeights));
            shares.replaceAll(units -> units * step);
            shares.set(0, Math.addExact(shares.getFirst(), amount % step));
            return List.copyOf(shares);
        }

        public static List<Long> allocate(long amount, List<Long> originalWeights) {
            if (amount < 0
                    || originalWeights == null
                    || originalWeights.isEmpty()
                    || originalWeights.stream().anyMatch(v -> v == null || v < 0))
                throw new IllegalArgumentException("Invalid fee allocation");
            var weights = new ArrayList<>(originalWeights);
            BigInteger sum =
                    weights.stream().map(BigInteger::valueOf).reduce(BigInteger.ZERO, BigInteger::add);
            if (sum.signum() == 0) {
                weights.replaceAll(v -> 1L);
                sum = BigInteger.valueOf(weights.size());
            }
            var result = new ArrayList<Long>();
            var remainders = new ArrayList<BigInteger>();
            long allocated = 0;
            for (long weight : weights) {
                var parts =
                        BigInteger.valueOf(amount)
                                .multiply(BigInteger.valueOf(weight))
                                .divideAndRemainder(sum);
                long value = parts[0].longValueExact();
                result.add(value);
                remainders.add(parts[1]);
                allocated = Math.addExact(allocated, value);
            }
            var order = new ArrayList<Integer>();
            for (int i = 0; i < weights.size(); i++) order.add(i);
            order.sort(
                    (a, b) -> {
                        int c = remainders.get(b).compareTo(remainders.get(a));
                        return c == 0 ? Integer.compare(a, b) : c;
                    });
            for (int i = 0; i < amount - allocated; i++) {
                int index = order.get(i);
                result.set(index, result.get(index) + 1);
            }
            return List.copyOf(result);
        }
    }
}

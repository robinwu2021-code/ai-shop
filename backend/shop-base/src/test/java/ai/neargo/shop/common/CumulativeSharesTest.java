package ai.neargo.shop.common;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.AllocationCases.Outcome;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** 累计取整分摊，与餐饮里现有的三份逐份相同。那三份原样留在下面作对照，只把实体换成了同名字段的记录。 */
class CumulativeSharesTest {
    private static final int ROUNDS = 200_000;

    @Test
    void sharesAreTheDifferenceOfRunningTotals() {
        assertThat(CumulativeShares.allocate(100, new long[]{1, 1, 1}, 1)).containsExactly(33, 33, 34);
        assertThat(ProportionalShares.allocate(100, new long[]{1, 1, 1})).as("最大余数法不一样").containsExactly(34, 33, 33);
        assertThat(CumulativeShares.allocate(-100, new long[]{1, 1, 1}, 1)).as("负数对称").containsExactly(-33, -33, -34);
        assertThat(CumulativeShares.allocate(1_000, new long[]{1, 1, 1}, 100)).containsExactly(300, 300, 400);
        assertThat(CumulativeShares.allocate(-1_050, new long[]{1, 1, 0}, 100)).as("加满的那一行拿零头，后面的 0 行没有")
                .containsExactly(-500, -550, 0);
        assertThat(CumulativeShares.allocate(100, new long[]{0, 0}, 1)).containsExactly(0, 0);
        assertThat(CumulativeShares.allocate(100, new long[0], 1)).isEmpty();
    }

    @Test
    void matchesTheThreeInFood() {
        var random = new Random(20261225);
        int computed = 0;
        for (int round = 0; round < ROUNDS; round++) {
            long[] amounts = AllocationCases.amounts(random, random.nextInt(10) == 0);
            long total = AllocationCases.total(random, amounts);
            if (same(random.nextBoolean() ? total : -total, amounts, AllocationCases.step(random), random)) computed++;
        }
        assertThat(computed).as("多数用例要真的摊得出来").isGreaterThan(ROUNDS / 2);
    }

    @Test
    void edgesMatchTheThreeInFood() {
        long max = Long.MAX_VALUE;
        long[][] lines = {{}, {0}, {1}, {-1}, {100}, {max}, {0, 0}, {0, 5, 0}, {5, 0, 0}, {5, 3, -3}, {5, -5}, {5, -5, 0},
                {1, 1, 1}, {150, 150}, {max - 50, 50}, {max - 1, 1}, {max, 0}, {max, 1}, {max, 1, -1}, {3, -2}};
        long[] totals = {Long.MIN_VALUE, -max, -1_050, -101, -100, -1, 0, 1, 99, 100, 101, 1_050, max - 1, max};
        var random = new Random(1);
        for (long[] amounts : lines)
            for (long total : totals)
                for (long step : new long[]{1, 10, 100}) same(total, amounts, step, random);
    }

    /** @return 算得出来 */
    private static boolean same(long total, long[] amounts, long step, Random random) {
        String input = total + " / " + Arrays.toString(amounts) + " / " + step;
        var now = Outcome.of(() -> CumulativeShares.allocate(total, amounts, 1));
        var items = IntStream.range(0, amounts.length).mapToObj(i -> new Item("B" + i, amounts[i])).toList();

        assertThat(now).as("批次收款 " + input).isEqualTo(Outcome.of(() -> {
            var byBatch = amounts(total, items);
            return items.stream().mapToLong(item -> byBatch.get(item.batch())).toArray();
        }));

        var mine = new HashSet<String>();
        for (var item : items) if (random.nextBoolean()) mine.add(item.batch());
        assertThat(Outcome.of(() -> {
            long[] shares = CumulativeShares.allocate(total, amounts, 1);
            long result = 0;
            for (int i = 0; i < shares.length; i++) if (mine.contains(items.get(i).batch())) result += shares[i];
            return new long[]{result};
        })).as("日结 " + input).isEqualTo(Outcome.of(() -> new long[]{share(total, items, mine)}));

        // 结帐：合计为 0 又有差额的，在分摊之前就返回了
        if (now.error() != null || Arrays.stream(amounts).sum() != 0 || total == 0) {
            var dishes = items.stream().map(item -> {
                int kind = random.nextInt(3);
                return new Piece(item.dueAmount(), kind == 0, kind == 1);
            }).toList();
            assertThat(Outcome.of(() -> {
                long[] shares = CumulativeShares.allocate(total, amounts, step);
                long mineMinor = 0, own = 0, free = 0;
                for (int i = 0; i < shares.length; i++) {
                    var dish = dishes.get(i);
                    if (dish.charged()) {
                        mineMinor = Math.addExact(mineMinor, shares[i]);
                        own = Math.addExact(own, dish.amountMinor());
                    } else if (dish.gifted()) free = Math.addExact(free, dish.amountMinor() + shares[i]);
                }
                return new long[]{mineMinor, own, free};
            })).as("结帐 " + input).isEqualTo(Outcome.of(() -> checkout(total, dishes, step)));
        }
        return now.error() == null;
    }

    // ------------------------------------------------------------------ 餐饮的三份（81f85fa059）

    private record Item(String batch, long dueAmount) {}

    private record Piece(long amountMinor, boolean charged, boolean gifted) {}

    /** {@code IndustryBatchCollectionPortImpl.amounts} */
    private static Map<String, Long> amounts(long due, List<Item> scopes) {
        long listed = scopes.stream().mapToLong(Item::dueAmount).reduce(0, Math::addExact);
        var result = new HashMap<String, Long>();
        long seen = 0, given = 0;
        for (var scope : scopes) {
            seen = Math.addExact(seen, scope.dueAmount());
            long upTo = listed == 0 ? 0 : BigDecimal.valueOf(due).multiply(BigDecimal.valueOf(seen))
                    .divide(BigDecimal.valueOf(listed), 0, RoundingMode.DOWN).longValueExact();
            result.put(scope.batch(), upTo - given);
            given = upTo;
        }
        return result;
    }

    /** {@code BusinessDayFacts.share} */
    private static long share(long total, List<Item> items, Set<String> mine) {
        long listed = items.stream().mapToLong(Item::dueAmount).reduce(0, Math::addExact);
        if (listed == 0) return 0;
        long seen = 0, given = 0, result = 0;
        for (var item : items) {
            seen = Math.addExact(seen, item.dueAmount());
            long upTo = BigDecimal.valueOf(total).multiply(BigDecimal.valueOf(seen))
                    .divide(BigDecimal.valueOf(listed), 0, RoundingMode.DOWN).longValueExact();
            if (mine.contains(item.batch()))
                result += upTo - given;
            given = upTo;
        }
        return result;
    }

    /** {@code DiningPostpayCheckout.share} 里分摊批次级差额的那一段 */
    private static long[] checkout(long diff, List<Piece> dishes, long step) {
        long listed = dishes.stream().mapToLong(Piece::amountMinor).reduce(0, Math::addExact);
        long seen = 0, given = 0, mine = 0, own = 0, free = 0;
        for (var dish : dishes) {
            seen = Math.addExact(seen, dish.amountMinor());
            long upTo = diff == 0 ? 0 : BigDecimal.valueOf(diff).multiply(BigDecimal.valueOf(seen))
                    .divide(BigDecimal.valueOf(listed), 0, RoundingMode.DOWN).longValueExact();
            if (seen != listed) upTo -= upTo % step;
            if (dish.charged()) {
                mine = Math.addExact(mine, upTo - given);
                own = Math.addExact(own, dish.amountMinor());
            } else if (dish.gifted()) free = Math.addExact(free, dish.amountMinor() + upTo - given);
            given = upTo;
        }
        return new long[]{mine, own, free};
    }
}

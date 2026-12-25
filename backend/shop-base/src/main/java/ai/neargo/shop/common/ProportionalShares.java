package ai.neargo.shop.common;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Comparator;

/**
 * 把一笔钱按比例摊到几行：<b>最大余数法</b>，先各自向下取整，再把差额按小数部分从大到小补上，Σ 恰等于总额。
 *
 * <p>会员营销摊活动与券、零售摊行实付用同一份：两边各写一份，同一张单的优惠与实付就会差一分。
 * 费用分摊（{@link ai.neargo.shop.common.pricing.PricingFeeAllocation}）的入口规矩不同，算法也用这一份。
 */
public final class ProportionalShares {

    private ProportionalShares() {
    }

    /** 把 {@code total} 按 {@code weights} 比例分摊；负权重当 0，权重全 0 或总额 ≤ 0 时全 0 */
    public static long[] allocate(long total, long[] weights) {
        var sum = positiveSum(weights);
        if (total <= 0 || sum.signum() == 0) return new long[weights.length];
        var split = split(total, weights, sum);
        long[] out = split.floors();
        long left = total - Arrays.stream(out).sum();
        // 差额一定少于有小数部分的行数，每行最多补一次
        for (int k = 0; k < left; k++) out[split.order()[k]]++;
        return out;
    }

    /**
     * 按各行金额摊一笔不超过合计的钱，每行落在步长上（台币整元；{@code step} 为 1 时与 {@link #allocate(long, long[])} 相同）。
     *
     * <p>余数按小数部分从大到小、一样大的给前面的行，每行补一个步长。任何一行都不超过它自己的金额。
     * 金额本身就带零头的（标价 NT$30.50），整步长摊不下的那一点按同一顺序补到还有余地的行上，合计仍一分不差。
     */
    public static long[] allocate(long total, long[] amounts, long step) {
        if (step == 1) return allocate(total, amounts);
        var sum = positiveSum(amounts);
        if (total <= 0 || sum.signum() == 0) return new long[amounts.length];
        if (BigInteger.valueOf(total).compareTo(sum) > 0) throw new IllegalArgumentException("Total exceeds line amounts");
        var split = split(total, amounts, sum.multiply(BigInteger.valueOf(step)));
        long[] out = split.floors();
        for (int i = 0; i < out.length; i++) out[i] *= step;
        long left = total - Arrays.stream(out).sum();
        Integer[] order = split.order();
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

    /**
     * 已经摊好的份额收到步长上，合计不变：先各自向下取，差的步长按小数部分从大到小补，每份动不到一个步长。
     * 合计本身不在步长上的收不了，原样返回。
     */
    public static long[] toStep(long[] shares, long step) {
        long total = Arrays.stream(shares).reduce(0L, Math::addExact);
        if (step == 1 || total % step != 0) return shares.clone();
        return Arrays.stream(allocate(total / step, shares)).map(units -> units * step).toArray();
    }

    /** @param order 各行按小数部分从大到小，一样大的前面的行在先 */
    private record Split(long[] floors, Integer[] order) {}

    /** 最大余数法的内核：每行 {@code total × weight ÷ denominator} 向下取整，再排出差额先补给谁 */
    private static Split split(long total, long[] weights, BigInteger denominator) {
        long[] floors = new long[weights.length];
        var remainders = new BigInteger[weights.length];
        var order = new Integer[weights.length];
        for (int i = 0; i < weights.length; i++) {
            var parts = BigInteger.valueOf(total).multiply(BigInteger.valueOf(Math.max(0, weights[i])))
                    .divideAndRemainder(denominator);
            floors[i] = parts[0].longValueExact();
            remainders[i] = parts[1];
            order[i] = i;
        }
        // 对象数组的排序是稳定的：余数一样时保持原来的先后
        Arrays.sort(order, Comparator.comparing((Integer i) -> remainders[i]).reversed());
        return new Split(floors, order);
    }

    private static BigInteger positiveSum(long[] weights) {
        return Arrays.stream(weights).filter(w -> w > 0).mapToObj(BigInteger::valueOf)
                .reduce(BigInteger.ZERO, BigInteger::add);
    }
}

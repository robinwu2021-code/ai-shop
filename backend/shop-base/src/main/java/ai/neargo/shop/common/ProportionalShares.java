package ai.neargo.shop.common;

import java.math.BigInteger;
import java.util.Arrays;

/**
 * 把一笔钱按比例摊到几行：<b>最大余数法</b>，先各自向下取整，再把差额按小数部分从大到小补上，Σ 恰等于总额。
 *
 * <p>会员营销摊活动与券、零售摊行实付用同一份：两边各写一份，同一张单的优惠与实付就会差一分。
 */
public final class ProportionalShares {

    private ProportionalShares() {
    }

    /** 把 {@code total} 按 {@code weights} 比例分摊；权重全 0 或总额 ≤ 0 时全 0 */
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

    /**
     * 按各行金额摊一笔不超过合计的钱，每行落在步长上（台币整元；{@code step} 为 1 时与 {@link #allocate(long, long[])} 相同）。
     *
     * <p>余数按小数部分从大到小、一样大的给前面的行，每行补一个步长。任何一行都不超过它自己的金额。
     * 金额本身就带零头的（标价 NT$30.50），整步长摊不下的那一点按同一顺序补到还有余地的行上，合计仍一分不差。
     */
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

    /**
     * 已经摊好的份额收到步长上，合计不变：先各自向下取，差的步长按小数部分从大到小补，每份动不到一个步长。
     * 合计本身不在步长上的收不了，原样返回。
     */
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

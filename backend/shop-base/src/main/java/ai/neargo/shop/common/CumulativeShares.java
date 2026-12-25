package ai.neargo.shop.common;

import java.math.BigInteger;
import java.util.Arrays;

/**
 * 把一笔钱按先后摊到几行：<b>累计取整</b>，从第一行加到这一行的金额占合计多少，就累计分到多少（先乘后除、向零取整），
 * 每行得到累计数之差。
 *
 * <p>与 {@link ProportionalShares}（最大余数法）<b>不能互换</b>：同样的输入两边差一个最小单位是常事，换了历史单据就对不上。
 * 例如 100 摊给三行一样的金额，这里是 33、33、34，那边是 34、33、33。已经用哪一种算过的钱，就一直用哪一种。
 *
 * <p>这一种的结果跟行的顺序有关，调用方每次要按同一顺序传；要摊的钱可以是负的（整单优惠），两边对称。
 */
public final class CumulativeShares {

    private CumulativeShares() {
    }

    /**
     * 各行加起来正好是 {@code total}；行金额合计为 0 时没有依据可摊，全 0，这笔钱归谁由调用方定。
     *
     * @param step 累计数向零收到这个步长（{@link CashSteps}），加满合计的那一行起不再收，零头归它；不限步长传 1
     */
    public static long[] allocate(long total, long[] amounts, long step) {
        long[] out = new long[amounts.length];
        long sum = Arrays.stream(amounts).reduce(0, Math::addExact);
        if (sum == 0) return out;
        long seen = 0;
        long given = 0;
        for (int i = 0; i < amounts.length; i++) {
            seen = Math.addExact(seen, amounts[i]);
            long upTo = BigInteger.valueOf(total).multiply(BigInteger.valueOf(seen))
                    .divide(BigInteger.valueOf(sum)).longValueExact();
            // 看的是加满没有，不是最后一行：后面还可能有金额为 0 的行
            if (seen != sum) upTo -= upTo % step;
            out[i] = upTo - given;
            given = upTo;
        }
        return out;
    }
}

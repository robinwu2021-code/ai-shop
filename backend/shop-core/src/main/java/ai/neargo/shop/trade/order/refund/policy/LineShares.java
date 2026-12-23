package ai.neargo.shop.trade.order.refund.policy;

import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 行实付分摊：子单「商品实付」（实付 − 运费，已含优惠与积分抵扣）按各行金额比例分到每一行（TDD-订单状态机 AC19 / AC20）。
 *
 * <p><b>最大余数法</b>：先各自向下取整，再把差额按小数部分从大到小逐分补上 —— Σ 恰等于总额，零头不丢、不多。
 *
 * <p>下单时落快照（{@code ord_item.paid_share_minor}）；存量行没有快照时读时用<b>同一算法</b>现算 ——
 * 不在迁移里回填，是因为「零头补到某一行」要 UPDATE 子查询引用同表，MySQL 报 1093、H2 语法又不同。
 */
public final class LineShares {

    private LineShares() {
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

    private static Integer[] byRemainder(long[] rem) {
        Integer[] order = new Integer[rem.length];
        Arrays.setAll(order, i -> i);
        Arrays.sort(order, (x, y) -> rem[x] != rem[y] ? Long.compare(rem[y], rem[x]) : Integer.compare(x, y));
        return order;
    }

    /** 子单商品实付（实付 − 运费），不小于 0 */
    public static long goodsPaid(OrdSubOrder sub) {
        long pay = sub.getPayAmount() == null ? 0L : sub.getPayAmount();
        long freight = sub.getFreightAmount() == null ? 0L : sub.getFreightAmount();
        return Math.max(0L, pay - freight);
    }

    /**
     * 各行实付（按行 id）。快照齐全（Σ 等于商品实付）用快照，否则按同一算法现算（存量单）。
     */
    public static Map<Long, Long> of(OrdSubOrder sub, List<OrdItem> items) {
        long goodsPaid = goodsPaid(sub);
        long snapSum = items.stream().mapToLong(i -> i.getPaidShareMinor() == null ? 0L : i.getPaidShareMinor()).sum();
        Map<Long, Long> out = new LinkedHashMap<>();
        if (snapSum == goodsPaid && goodsPaid > 0) {
            items.forEach(i -> out.put(i.getId(), i.getPaidShareMinor()));
            return out;
        }
        long[] w = items.stream().mapToLong(i -> i.getAmount() == null ? 0L : i.getAmount()).toArray();
        long[] s = allocate(goodsPaid, w);
        for (int k = 0; k < items.size(); k++) {
            out.put(items.get(k).getId(), s[k]);
        }
        return out;
    }
}

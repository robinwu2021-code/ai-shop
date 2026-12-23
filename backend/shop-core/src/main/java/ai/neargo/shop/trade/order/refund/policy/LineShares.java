package ai.neargo.shop.trade.order.refund.policy;

import ai.neargo.shop.common.ProportionalShares;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 行实付分摊：子单「商品实付」（实付 − 运费，已含优惠与积分抵扣）按各行金额比例分到每一行（TDD-订单状态机 AC19 / AC20）。
 *
 * <p>怎么摊在 {@link ProportionalShares}（会员营销摊优惠也用它），这里只管订单行。
 *
 * <p>下单时落快照（{@code ord_item.paid_share_minor}）；存量行没有快照时读时用<b>同一算法</b>现算 ——
 * 不在迁移里回填，是因为「零头补到某一行」要 UPDATE 子查询引用同表，MySQL 报 1093、H2 语法又不同。
 */
public final class LineShares {

    private LineShares() {
    }

    /** 见 {@link ProportionalShares#allocate(long, long[])} */
    public static long[] allocate(long total, long[] weights) {
        return ProportionalShares.allocate(total, weights);
    }

    /** 见 {@link ProportionalShares#allocate(long, long[], long)} */
    public static long[] allocate(long total, long[] amounts, long step) {
        return ProportionalShares.allocate(total, amounts, step);
    }

    /**
     * 费用行不打折：先收足，剩下的才摊给别的行。整单收的比费用还少时，全在费用行上。
     *
     * @param fees 哪几行是费用
     */
    public static long[] allocate(long total, long[] amounts, boolean[] fees, long step) {
        long[] fee = new long[amounts.length];
        long[] goods = amounts.clone();
        for (int i = 0; i < fees.length; i++) {
            if (!fees[i]) continue;
            fee[i] = amounts[i];
            goods[i] = 0;
        }
        long kept = Math.min(total, Arrays.stream(fee).sum());
        long[] out = allocate(kept, fee, step);
        long[] rest = allocate(total - kept, goods, step);
        for (int i = 0; i < out.length; i++) out[i] += rest[i];
        return out;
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

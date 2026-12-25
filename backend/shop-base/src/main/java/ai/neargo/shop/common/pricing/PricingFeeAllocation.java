package ai.neargo.shop.common.pricing;

import ai.neargo.shop.common.ProportionalShares;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 把费用摊到各份：算法是 {@link ProportionalShares}，入口规矩是费用自己的 —— 费用可以大于原来的商品金额，
 * 权重全 0 时平均分，金额或权重为负、没有权重就报错，零头留在第一份。
 */
public final class PricingFeeAllocation {
    private PricingFeeAllocation() {}

    /** 摊到每份都落在步长上；费用本身带零头的（以前收过零头费用，这次补差额），零头留在第一份 */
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
        long[] weights = originalWeights.stream().mapToLong(Long::longValue).toArray();
        if (Arrays.stream(weights).allMatch(w -> w == 0)) Arrays.fill(weights, 1);
        return Arrays.stream(ProportionalShares.allocate(amount, weights)).boxed().toList();
    }
}

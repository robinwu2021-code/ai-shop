package ai.neargo.shop.pay.migration.service;

import java.util.List;

/**
 * 支付域 LegacyCouponAliasComparator 的线上视图类型（只剩类型，实现在独立支付服务 near-pay）。
 * 主应用不再内嵌支付域，这里保留同名同包，契约接口与调用方的 import 不用改。
 */
public final class LegacyCouponAliasComparator {

    private LegacyCouponAliasComparator() {
    }

    public record Comparison(String status, boolean importReady, long matchedInstanceCount,
                             String comparisonHash, List<String> differences) {
        public Comparison {
            if (importReady) throw new IllegalArgumentException("A comparison cannot authorize an import");
            differences = List.copyOf(differences);
        }
    }
}

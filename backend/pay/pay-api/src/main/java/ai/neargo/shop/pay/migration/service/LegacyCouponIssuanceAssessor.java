package ai.neargo.shop.pay.migration.service;

import java.util.List;

/**
 * 支付域 LegacyCouponIssuanceAssessor 的线上视图类型（只剩类型，实现在独立支付服务 near-pay）。
 * 主应用不再内嵌支付域，这里保留同名同包，契约接口与调用方的 import 不用改。
 */
public final class LegacyCouponIssuanceAssessor {

    private LegacyCouponIssuanceAssessor() {
    }

    /** Lifetime exposure is an issuance promise; it must never be presented as historical consumption. */
    public record Assessment(Long sourceIssuedCount, long observedInstanceCount, Long limitCount, int perUserLimit,
                             Long maxExposureMinor, Long lifetimeIssuedExposureMinor, Long activeRemainingExposureMinor,
                             long archivalInstanceCount, long recipientCount, List<String> blockers) {
        public Assessment { blockers = List.copyOf(blockers); }
    }
}

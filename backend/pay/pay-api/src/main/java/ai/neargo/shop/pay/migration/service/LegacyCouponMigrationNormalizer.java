package ai.neargo.shop.pay.migration.service;

import ai.neargo.shop.spi.entitlement.EntitlementDefinition;
import java.time.Instant;
import java.util.List;

/**
 * 支付域 LegacyCouponMigrationNormalizer 的线上视图类型（只剩类型，实现在独立支付服务 near-pay）。
 * 主应用不再内嵌支付域，这里保留同名同包，契约接口与调用方的 import 不用改。
 */
public final class LegacyCouponMigrationNormalizer {

    private LegacyCouponMigrationNormalizer() {
    }

    /** Deleted rows remain archival plans; no recipient identifiers or legacy bearer codes are exposed. */
    public record InstancePlan(String sourceInstanceNo, boolean archivalOnly, String sourceStatus, long remainingUnits,
                               Instant effectiveFrom, Instant effectiveUntil, EntitlementDefinition historicalDefinition) {}

    public record Report(String stageNo, String status, boolean importReady, EntitlementDefinition definition,
                         List<InstancePlan> instances, List<String> notices, List<String> blockers,
                         LegacyCouponIssuanceAssessor.Assessment issuance) {
        public Report(String stageNo, String status, boolean importReady, EntitlementDefinition definition,
                      List<InstancePlan> instances, List<String> notices, List<String> blockers) {
            this(stageNo,status,importReady,definition,instances,notices,blockers,null);
        }
        public Report {
            if (importReady) throw new IllegalArgumentException("Assessment is never an import permission");
            instances = List.copyOf(instances); notices = List.copyOf(notices); blockers = List.copyOf(blockers);
        }
    }
}

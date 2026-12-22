package ai.neargo.shop.trade.dto;

import ai.neargo.shop.common.pricing.EffectivePricingConfig;
import ai.neargo.shop.common.pricing.MerchantTaxSnapshot;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort;
import ai.neargo.shop.spi.trade.PricingConfigEvidencePort.Evidence;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Plan;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Snapshot;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;

import ai.neargo.shop.common.pricing.PricingSnapshotHash;

import java.time.Instant;
import java.util.Arrays;

/**
 * Internal calculation prerequisites only: not a public quote, transaction permission or asset
 * reservation.
 */
public final class PricingPreparation {
    private PricingPreparation() {}

    public record RuntimeConfig(
            Scope scope,
            String industry,
            String configNo,
            String revisionNo,
            long revision,
            String templateRevisionNo,
            String engineSpecVersion,
            String ruleCatalogVersion,
            EffectivePricingConfig config,
            Evidence evidence,
            String snapshotHash) {}

    public record Prepared(
            Snapshot source,
            RuntimeConfig rules,
            MerchantTaxSnapshot tax,
            GoodsPricingPolicyPort.Snapshot goodsPolicies,
            Instant expiresAt,
            String preparationHash,
            @JsonInclude(Include.NON_NULL) Plan feePlan) {
        public Prepared(
                Snapshot source,
                RuntimeConfig rules,
                MerchantTaxSnapshot tax,
                GoodsPricingPolicyPort.Snapshot policies,
                Instant expiresAt,
                String hash) {
            this(source, rules, tax, policies, expiresAt, hash, null);
        }

        /**
         * 只看内容、不看有效期的指纹（餐饮点餐 M9 步骤 4）。{@link #preparationHash} 含配置证据的到期时间（≤ 5 分钟就换），
         * 人工调整等审批的单子要撑过证据刷新，所以绑这个：来源、配置版本与内容、税、商品定价策略、费用计划一样就算同一份。
         */
        public String contentHash() {
            return PricingSnapshotHash.of(Arrays.asList("PRICING_PREPARATION_CONTENT_V1", source.snapshotHash(),
                    rules.scope(), rules.industry(), rules.configNo(), rules.revisionNo(), rules.revision(),
                    rules.templateRevisionNo(), rules.engineSpecVersion(), rules.ruleCatalogVersion(),
                    rules.config().configHash(), PricingSnapshotHash.of(tax), goodsPolicies.snapshotHash(),
                    feePlan == null ? null : feePlan.planHash()));
        }
    }
}

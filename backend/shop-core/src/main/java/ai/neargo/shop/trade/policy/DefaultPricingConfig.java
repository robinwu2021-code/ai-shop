package ai.neargo.shop.trade.policy;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.pricing.PricingCapabilities;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.trade.dto.PricingConfigCommands.Context;
import ai.neargo.shop.trade.dto.PricingConfigCommands.InitializeReq;
import ai.neargo.shop.trade.policy.PricingDefinitions.Owner;
import ai.neargo.shop.trade.policy.PricingDefinitions.TemplateRevision;
import java.time.Instant;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

/**
 * 新店第一次报价时，用平台发布的行业模板替它建好计价配置（TDD-首次报价自动建定价配置）。
 * 建不了就什么都不做，后面取配置照旧回 40190。
 */
@Component
public class DefaultPricingConfig {
    private static final Logger LOG = LoggerFactory.getLogger(DefaultPricingConfig.class);
    /** 门店用不了券时要一起关掉的几项；模板默认开着券，不关就通不过能力核对 */
    private static final String NO_COUPONS = "{\"couponLimits\":{\"total\":0,\"percent\":0,\"amountTotal\":0,"
            + "\"cash\":0,\"deduction\":0},\"discountCouponPolicy\":{\"maxUsedPerOrder\":0},"
            + "\"allowedCouponCombinations\":[]}";

    private final PricingDefinitions definitions;
    private final PricingPublicationPolicy publications;
    private final PricingAccessPolicy access;
    private final Set<String> industries;

    public DefaultPricingConfig(PricingDefinitions definitions, PricingPublicationPolicy publications,
            PricingAccessPolicy access,
            @Value("${shop.pricing.default-config.industries:FOOD}") Set<String> industries) {
        this.definitions = definitions;
        this.publications = publications;
        this.access = access;
        this.industries = industries;
    }

    /** 不能在事务里调：凭证要跨模块读 */
    public void ensure(Scope scope, String industry) {
        if (!industries.contains(industry)) {
            return;
        }
        var owner = Owner.store(scope.tenantNo(), scope.entityNo(), scope.storeNo());
        if (DataScopeContext.executeWithoutScope(() -> definitions.hasStoreConfig(owner, industry))) {
            return;
        }
        var templates = DataScopeContext.executeWithoutScope(
                () -> definitions.activeTemplates(scope.tenantNo(), industry));
        if (templates.size() != 1) {
            LOG.warn("门店 {} 还没有计价配置，也没法自动建：平台给行业 {} 发布的模板{}", scope.storeNo(), industry,
                    templates.isEmpty() ? "一份都没有" : "不只一份");
            return;
        }
        create(scope, templates.getFirst());
    }

    private void create(Scope scope, TemplateRevision template) {
        var identity = new Context(scope.tenantNo(), "SYSTEM", false, scope.entityNo(), scope.storeNo(),
                new PricingCapabilities(0, 0, false, false, false), "DRAFT_ONLY", Instant.EPOCH, Set.of());
        var proven = access.proven(identity, template.revisionNo());
        String override = proven.capabilities().maxCouponsPerOrder() == 0 ? NO_COUPONS : "{}";
        try {
            publications.createDefault(proven, new InitializeReq(template.revisionNo(), "首次报价自动建立", override));
        } catch (DuplicateKeyException builtByAnotherRequest) {
            LOG.debug("门店 {} 的计价配置刚被另一个请求建好", scope.storeNo());
        }
    }
}

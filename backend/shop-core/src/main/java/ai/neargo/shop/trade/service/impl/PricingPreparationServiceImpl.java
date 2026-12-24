package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.MerchantTaxSnapshot;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.spi.product.GoodsPricingPolicyFacts;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort.SkuRef;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Plan;
import ai.neargo.shop.spi.trade.PricingFeeRulePort;
import ai.neargo.shop.spi.trade.IndustrySourceDeclaration;
import ai.neargo.shop.spi.trade.PricingSourceFacts;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Credentials;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Snapshot;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.spi.trade.PricingTaxSettingPort;
import ai.neargo.shop.trade.dto.PricingPreparation.Prepared;
import ai.neargo.shop.trade.dto.PricingPreparation.RuntimeConfig;
import ai.neargo.shop.trade.policy.DefaultPricingConfig;
import ai.neargo.shop.trade.policy.IndustrySourceRegistry;
import ai.neargo.shop.trade.policy.PricingMarketPolicy;
import ai.neargo.shop.trade.service.PricingPreparationService;
import ai.neargo.shop.trade.service.PricingRuntimeConfigService;
import ai.neargo.shop.trade.service.PricingSourceService;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Optimistic source/rule/tax consistency only; order persistence must independently revalidate
 * these prerequisites.
 */
@Service
public class PricingPreparationServiceImpl implements PricingPreparationService {
    private PricingFeeRulePort feeOwner;

    @Autowired(required = false)
    public void setFeeOwner(PricingFeeRulePort owner) {
        feeOwner = owner;
    }

    private final PricingSourceService sources;
    private final PricingRuntimeConfigService rules;
    private final PricingTaxSettingPort taxes;
    private final Clock clock;
    private final GoodsPricingPolicyPort goodsPolicies;
    private final IndustrySourceRegistry industries;
    private final PricingMarketPolicy markets;
    private final DefaultPricingConfig defaults;

    @Autowired
    public PricingPreparationServiceImpl(
            PricingSourceService sources,
            PricingRuntimeConfigService rules,
            PricingTaxSettingPort taxes,
            GoodsPricingPolicyPort goodsPolicies,
            IndustrySourceRegistry industries,
            PricingMarketPolicy markets,
            DefaultPricingConfig defaults) {
        this(sources, rules, taxes, goodsPolicies, industries, markets, defaults, Clock.systemUTC());
    }

    public PricingPreparationServiceImpl(
            PricingSourceService sources,
            PricingRuntimeConfigService rules,
            PricingTaxSettingPort taxes,
            GoodsPricingPolicyPort goodsPolicies,
            IndustrySourceRegistry industries,
            PricingMarketPolicy markets,
            DefaultPricingConfig defaults,
            Clock clock) {
        this.sources = sources;
        this.rules = rules;
        this.taxes = taxes;
        this.clock = clock;
        this.goodsPolicies = goodsPolicies;
        this.industries = industries;
        this.markets = markets;
        this.defaults = defaults;
    }

    @Override
    public boolean configured(Scope scope, String sourceSystem) {
        if (scope == null || sourceSystem == null || sourceSystem.isBlank())
            throw BizException.of(ErrorCode.BAD_REQUEST);
        return industries.find(sourceSystem)
                .filter(source -> rules.active(scope, source.industryCode())).isPresent();
    }

    @Override
    public Prepared staff(Scope scope, PricingSourceRef source) {
        return prepare(source, () -> sources.staff(scope, source));
    }

    @Override
    public Prepared customer(PricingSourceRef source, Credentials credentials) {
        return prepare(source, () -> sources.customer(source, credentials));
    }

    @Override
    public Prepared confirmStaff(
            Scope scope, PricingSourceRef source, String expectedPreparationHash) {
        hash(expectedPreparationHash);
        return same(staff(scope, source), expectedPreparationHash);
    }

    @Override
    public Prepared confirmCustomer(
            PricingSourceRef source, Credentials credentials, String expectedHash) {
        hash(expectedHash);
        return same(customer(source, credentials), expectedHash);
    }

    private Prepared prepare(PricingSourceRef requested, Supplier<Snapshot> read) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || !industries.admits(IndustrySourceRegistry.Use.PRICING, requested)) throw blocked();
        var source = read.get();
        try {
            PricingSourceFacts.validate(source);
        } catch (RuntimeException invalid) {
            throw blocked();
        }
        var scope = source.scope();
        // 行业报的价必须就是门店所在市场的币种，不能把一个市场的价格标成另一个市场的币
        if (!markets.require(scope.entityNo()).currency().equals(source.prices().currency())) throw blocked();
        String industry =
                industries
                        .find(requested.sourceSystem())
                        .map(IndustrySourceDeclaration::industryCode)
                        .orElseThrow(PricingPreparationServiceImpl::blocked);
        defaults.ensure(scope, industry);
        var first = config(scope, industry);
        var tax = tax(scope);
        var catalog = catalog(source);
        var feePlan = fees(source);
        var current = read.get();
        try {
            PricingSourceFacts.validate(current);
        } catch (RuntimeException invalid) {
            throw blocked();
        }
        if (current == null || !source.snapshotHash().equals(current.snapshotHash()))
            throw conflict();
        var currentConfig = config(scope, industry);
        var currentTax = tax(scope);
        var currentCatalog = catalog(current);
        var currentFees = fees(current);
        if (!Objects.equals(feePlan, currentFees)) throw conflict();
        if (!first.snapshotHash().equals(currentConfig.snapshotHash())
                || !tax.equals(currentTax)
                || !catalog.snapshotHash().equals(currentCatalog.snapshotHash())
                || !clock.instant().isBefore(currentConfig.evidence().expiresAt()))
            throw conflict();
        String digest =
                PricingSnapshotHash.of(
                        List.of(
                                "PRICING_PREPARATION_V3",
                                current.snapshotHash(),
                                currentConfig.snapshotHash(),
                                currentTax,
                                currentCatalog.snapshotHash()));
        if (currentFees != null)
            digest =
                    PricingSnapshotHash.of(
                            List.of("PRICING_PREPARATION_FEES_V1", digest, currentFees.planHash()));
        return new Prepared(
                current,
                currentConfig,
                currentTax,
                currentCatalog,
                currentConfig.evidence().expiresAt(),
                digest,
                currentFees);
    }

    private Plan fees(Snapshot source) {
        if (source.fees() == null || source.fees().isEmpty()) return null;
        if (feeOwner == null) throw blocked();
        return feeOwner.resolve(source);
    }

    private GoodsPricingPolicyPort.Snapshot catalog(Snapshot source) {
        var scope = source.scope();
        var ownerScope =
                new GoodsPricingPolicyPort.Scope(
                        scope.tenantNo(), scope.entityNo(), scope.storeNo());
        var refs =
                source.prices().units().stream()
                        .map(unit -> new SkuRef(unit.goodsNo(), unit.skuNo()))
                        .distinct()
                        .toList();
        var value = goodsPolicies.resolve(ownerScope, refs);
        try {
            GoodsPricingPolicyFacts.validate(ownerScope, refs, value);
        } catch (RuntimeException invalid) {
            throw blocked();
        }
        return value;
    }

    private RuntimeConfig config(Scope scope, String industry) {
        var result = rules.resolve(scope, industry);
        if (result == null
                || !scope.equals(result.scope())
                || !industry.equals(result.industry())
                || result.evidence() == null
                || result.evidence().expiresAt() == null
                || result.snapshotHash() == null
                || !result.snapshotHash().matches("[0-9a-f]{64}")) throw blocked();
        return result;
    }

    private MerchantTaxSnapshot tax(Scope scope) {
        var value =
                taxes.resolve(
                        new PricingTaxSettingPort.Scope(
                                scope.tenantNo(), scope.entityNo(), scope.storeNo()));
        if (value == null
                || !scope.tenantNo().equals(value.tenantNo())
                || !scope.entityNo().equals(value.entityNo())
                || !scope.storeNo().equals(value.storeNo())) throw blocked();
        return markets.localTax(scope.entityNo(), value);
    }

    private static Prepared same(Prepared current, String expected) {
        if (!current.preparationHash().equals(expected)) throw conflict();
        return current;
    }

    private static void hash(String value) {
        if (value == null || !value.matches("[0-9a-f]{64}"))
            throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static BizException blocked() {
        return BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}

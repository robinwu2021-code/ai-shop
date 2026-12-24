package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.MerchantTaxSnapshot;
import ai.neargo.shop.common.pricing.PricingCapabilities;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.spi.trade.IndustrySourceDeclaration;
import ai.neargo.shop.spi.trade.PricingConfigEvidencePort.Evidence;
import ai.neargo.shop.spi.trade.PricingConfigEvidencePort.Scope;
import ai.neargo.shop.spi.trade.PricingFundingCapabilities;
import ai.neargo.shop.spi.trade.PricingFundingCapabilities.Family;
import ai.neargo.shop.spi.trade.PricingFundingCapabilities.Snapshot;
import ai.neargo.shop.spi.trade.PricingFundingCapabilities.Status;
import ai.neargo.shop.spi.trade.PricingSourceFacts;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.spi.trade.PricingTaxSettingPort;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import ai.neargo.shop.trade.policy.IndustrySourceRegistry;
import ai.neargo.shop.trade.policy.PricingDefinitions;
import ai.neargo.shop.trade.policy.PricingDefinitions.Owner;
import ai.neargo.shop.trade.policy.PricingDefinitions.TemplateRevision;
import ai.neargo.shop.trade.policy.PricingMarketPolicy;
import ai.neargo.shop.trade.service.PricingConfigEvidenceService;
import ai.neargo.shop.trade.policy.PricingRuntimeConfigPolicy;
import ai.neargo.shop.trade.service.PricingFundingCapabilityService;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Narrow actual negative capability evidence: a missing owner is never interpreted as zero supported benefits. */
@Service
public class PricingConfigEvidenceServiceImpl implements PricingConfigEvidenceService {
    private final PricingDefinitions definitions;
    private final StoreDirectoryPort stores;
    private final MerchantScopeFactsPort owners;
    private final PricingMarketPolicy markets;
    private final IndustrySourceRegistry industries;
    private final PricingFundingCapabilityService funding;
    private final PricingTaxSettingPort taxes;
    private final Clock clock;
    private String homeMarket = "CN";

    @Value("${shop.merchant.default-market:CN}")
    void setHomeMarket(String market) {
        this.homeMarket = market.trim().toUpperCase(Locale.ROOT);
    }

    @Autowired
    public PricingConfigEvidenceServiceImpl(PricingDefinitions definitions,
            StoreDirectoryPort stores, MerchantScopeFactsPort owners, PricingMarketPolicy markets,
            IndustrySourceRegistry industries, PricingFundingCapabilityService funding, PricingTaxSettingPort taxes) {
        this(definitions, stores, owners, markets, industries, funding, taxes, Clock.systemUTC());
    }
    public PricingConfigEvidenceServiceImpl(PricingDefinitions definitions,
            StoreDirectoryPort stores, MerchantScopeFactsPort owners, PricingMarketPolicy markets,
            IndustrySourceRegistry industries, PricingFundingCapabilityService funding, PricingTaxSettingPort taxes,
            Clock clock) {
        this.definitions = definitions; this.stores = stores; this.owners = owners;
        this.markets = markets; this.industries = industries;
        this.funding = funding; this.taxes = taxes; this.clock = clock;
    }
    @Override public Evidence load(Scope scope) {
        if (scope == null || scope.template() || TransactionSynchronizationManager.isActualTransactionActive()) {
            throw blocked();
        }
        try {
            PricingSourceFacts.key(scope.tenantNo()); PricingSourceFacts.key(scope.entityNo());
            PricingSourceFacts.key(scope.storeNo()); PricingSourceFacts.key(scope.resourceNo());
            if (!"MAIN".equals(scope.tenantNo())) throw blocked();
        } catch (IllegalArgumentException invalid) { throw blocked(); }
        var first = facts(scope);
        var second = facts(scope);
        if (!first.equals(second)) throw BizException.of(ErrorCode.CONFLICT);
        var current = second.facts();
        // 参考号只由内容算：内容没变就是同一份凭证，跨过任何时间点都不会让报过的价失效；时效只看 expiry
        Instant expiry = clock.instant().truncatedTo(ChronoUnit.SECONDS).plusSeconds(300);
        String reference = PricingSnapshotHash.of(List.of(second.source().sourceSystem() + "_"
                + second.source().primaryPricingType() + "_NEGATIVE_CAPABILITY_V2", scope, current))
                .substring(0, 32);
        var sources = new ArrayList<PricingSourceRef>();
        // Source versions here are real descriptor schema versions; the owner receipt hash identifies its contents.
        sources.add(descriptor(current.coupons())); sources.add(descriptor(current.stored()));
        var tax = current.tax();
        sources.add(new PricingSourceRef("CORE", "PRICING_TAX", tax.ownerNo(), tax.sourceVersion(),
                scope.storeNo(), tax.managedVersion()));
        sources.add(new PricingSourceRef("CORE", current.resource().type(), current.resource().no(),
                current.resource().version(), null, null));
        return new Evidence(scope, new PricingCapabilities(0, 0, false, false, false), reference, expiry,
                Set.of(), sources);
    }
    private Current facts(Scope scope) {
        if (!owners.entityActive(scope.tenantNo(), scope.entityNo())
                || !owners.storesOwned(scope.tenantNo(), scope.entityNo(), Set.of(scope.storeNo()))) throw blocked();
        var cards = stores.cards(List.of(scope.storeNo()));
        var card = cards == null ? null : cards.get(scope.storeNo());
        if (card == null || !scope.storeNo().equals(card.storeNo()) || !scope.entityNo().equals(card.entityNo())
                || !card.active()) throw blocked();
        var market = markets.require(scope.entityNo());
        // 商品取价只读本部署市场那一行；主体属于别的市场时不能拿来换个币别用
        if (!homeMarket.equals(market.market())) throw blocked();
        var owned = resource(scope);
        var resource = owned.resource();
        var ownerScope = new PricingFundingCapabilities.Scope(scope.tenantNo(), scope.entityNo(), scope.storeNo(),
                owned.source().sourceSystem(), owned.source().primaryPricingType(), market.currency());
        var coupons = unsupported(Family.ORDER_COUPON, ownerScope);
        // 储值是付款方式、不参与报价，没有来源可问；行业来源的结论一直是「来源不支持」，凭证内容不变
        var stored = PricingFundingCapabilities.freeze(Family.STORED_VALUE, ownerScope, Status.SOURCE_UNSUPPORTED);
        var tax = taxes.resolve(new PricingTaxSettingPort.Scope(scope.tenantNo(), scope.entityNo(), scope.storeNo()));
        if (tax == null || !scope.tenantNo().equals(tax.tenantNo()) || !scope.entityNo().equals(tax.entityNo())
                || !scope.storeNo().equals(tax.storeNo())) throw blocked();
        return new Current(owned.source(), new Facts(scope.tenantNo(), card.entityNo(), card.storeNo(), card.status(),
                market.market(), market.currency(), market.currencyScale(), resource, coupons, stored, tax));
    }
    private Snapshot unsupported(Family family, PricingFundingCapabilities.Scope scope) {
        var value = funding.inspect(family, scope);
        try { PricingFundingCapabilities.validate(value, family, scope); }
        catch (IllegalArgumentException invalid) { throw blocked(); }
        if (value.status() != Status.SOURCE_UNSUPPORTED) throw blocked();
        return value;
    }
    private Owned resource(Scope scope) {
        return DataScopeContext.executeWithoutScope(() -> {
            var config = definitions.activeStoreByNo(
                    Owner.store(scope.tenantNo(), scope.entityNo(), scope.storeNo()), scope.resourceNo());
            // 门店配置只看生效那一版：存草稿不影响已经报出去的价，发布才会
            var template = checked(config == null ? definitions.template(scope.tenantNo(), scope.resourceNo())
                    : config.template());
            if (config == null) {
                return new Owned(source(template), new Resource("PRICING_TEMPLATE", template.revisionNo(),
                        template.revision(), template.definitionHash()));
            }
            String hash = PricingSnapshotHash.of(List.of(template.templateNo(), config.revisionNo(),
                    template.revisionNo(), config.override(), template.definitionHash(), template.revision()));
            return new Owned(source(template),
                    new Resource("PRICING_CONFIG", config.configNo(), config.revision(), hash));
        });
    }
    /** 模板属于哪个行业，就按那个行业来源的主类型核对能力；没有来源声明的行业拿不到证据 */
    private IndustrySourceDeclaration source(TemplateRevision template) {
        return industries.byIndustry(template.industryCode())
                .orElseThrow(PricingConfigEvidenceServiceImpl::blocked);
    }
    private static TemplateRevision checked(TemplateRevision template) {
        if (template == null || !Integer.valueOf(3).equals(template.schemaVersion())
                || !PricingRuntimeConfigPolicy.sha256(template.definition()).equals(template.definitionHash())) {
            throw blocked();
        }
        return template;
    }
    private static PricingSourceRef descriptor(Snapshot value) {
        return new PricingSourceRef("PAY", value.family().name(), value.snapshotHash().substring(0, 32),
                value.schemaVersion(), null, null);
    }
    private record Resource(String type, String no, long version, String hash) { }
    private record Owned(IndustrySourceDeclaration source, Resource resource) { }
    /** {@link Facts} 整体进参考号的哈希，来源声明放在外面，不改它的形状 */
    private record Current(IndustrySourceDeclaration source, Facts facts) { }
    private record Facts(String tenantNo, String entityNo, String storeNo, String storeStatus, String market,
            String currency, int currencyScale, Resource resource, Snapshot coupons, Snapshot stored,
            MerchantTaxSnapshot tax) { }
    private static BizException blocked() { return BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED); }
}

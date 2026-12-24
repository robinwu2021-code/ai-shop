package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.spi.trade.PricingConfigEvidencePort;
import ai.neargo.shop.spi.trade.PricingConfigEvidencePort.Evidence;
import ai.neargo.shop.spi.trade.PricingSourceFacts;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.trade.dto.PricingPreparation.RuntimeConfig;
import ai.neargo.shop.trade.policy.PricingDefinitions;
import ai.neargo.shop.trade.policy.PricingDefinitions.Owner;
import ai.neargo.shop.trade.policy.PricingRuntimeConfigPolicy;
import ai.neargo.shop.trade.service.PricingRuntimeConfigService;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Comparator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Explicit tenant/store predicates surround cross-owner reads without holding a database transaction. */
@Service
public class PricingRuntimeConfigServiceImpl implements PricingRuntimeConfigService {
    private final PricingDefinitions definitions;
    private final ObjectProvider<PricingConfigEvidencePort> providers;
    private final Clock clock;
    @Autowired
    public PricingRuntimeConfigServiceImpl(PricingDefinitions definitions,
            ObjectProvider<PricingConfigEvidencePort> providers) {
        this(definitions, providers, Clock.systemUTC());
    }
    public PricingRuntimeConfigServiceImpl(PricingDefinitions definitions,
            ObjectProvider<PricingConfigEvidencePort> providers, Clock clock) {
        this.definitions = definitions; this.providers = providers; this.clock = clock;
    }
    @Override public boolean active(Scope scope, String industry) {
        if (scope == null || industry == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        return activeRevisionNo(scope, industry) != null;
    }
    @Override public RuntimeConfig resolve(Scope scope, String industry) {
        if (scope == null || industry == null) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw blocked();
        return load(scope, industry);
    }
    private RuntimeConfig load(Scope scope, String industry) {
        var row = DataScopeContext.executeWithoutScope(() -> definitions.activeStore(owner(scope), industry));
        if (row == null) throw blocked();
        var evidenceScope = new PricingConfigEvidencePort.Scope(scope.tenantNo(), scope.entityNo(), scope.storeNo(),
                row.configNo(), false);
        Evidence evidence = evidence(evidenceScope);
        RuntimeConfig snapshot;
        try {
            var config = PricingRuntimeConfigPolicy.verify(row, evidence.capabilities());
            var raw = new RuntimeConfig(scope, industry, row.configNo(), row.revisionNo(), row.revision(),
                    row.template().revisionNo(), row.engineSpecVersion(), row.ruleCatalogVersion(), config,
                    evidence, null);
            snapshot = new RuntimeConfig(raw.scope(), raw.industry(), raw.configNo(), raw.revisionNo(), raw.revision(),
                    raw.templateRevisionNo(), raw.engineSpecVersion(), raw.ruleCatalogVersion(), raw.config(),
                    raw.evidence(), PricingSnapshotHash.of(List.of(raw.scope(), raw.industry(), raw.configNo(),
                            raw.revisionNo(), raw.revision(), raw.templateRevisionNo(), raw.engineSpecVersion(),
                            raw.ruleCatalogVersion(), raw.config(), List.of(evidence.scope(), evidence.capabilities(),
                                    evidence.reference(),
                                    evidence.verifiedTaxProfiles().stream().sorted().toList(),
                                    evidence.sources().stream().sorted(Comparator.comparing(PricingSnapshotHash::of))
                                            .toList()))));
        } catch (RuntimeException invalid) { throw blocked(); }
        if (!row.revisionNo().equals(activeRevisionNo(scope, industry))) throw conflict();
        if (!clock.instant().isBefore(evidence.expiresAt())) throw blocked();
        return snapshot;
    }
    private String activeRevisionNo(Scope scope, String industry) {
        return DataScopeContext.executeWithoutScope(() -> definitions.activeRevisionNo(owner(scope), industry));
    }
    private static Owner owner(Scope scope) {
        return Owner.store(scope.tenantNo(), scope.entityNo(), scope.storeNo());
    }
    private Evidence evidence(PricingConfigEvidencePort.Scope scope) {
        var candidates = providers.orderedStream().limit(2).toList();
        if (candidates.size() != 1) throw blocked();
        var value = candidates.getFirst().load(scope);
        var now = clock.instant();
        if (value == null || !scope.equals(value.scope()) || value.capabilities() == null || value.expiresAt() == null
                || !now.isBefore(value.expiresAt()) || value.expiresAt().isAfter(now.plusSeconds(300))
                || value.sources().isEmpty() || value.sources().size() > 64) throw blocked();
        try { PricingSourceFacts.key(value.reference()); }
        catch (RuntimeException invalid) { throw blocked(); }
        var identities = new HashSet<OwnerIdentity>();
        for (var source : value.sources()) {
            if (source == null || !identities.add(new OwnerIdentity(source.sourceSystem(), source.sourceType(),
                    source.sourceNo(), source.scopeNo()))) throw blocked();
        }
        return value;
    }
    private record OwnerIdentity(String system, String type, String number, String scope) { }
    private static BizException blocked() { return BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED); }
    private static BizException conflict() { return BizException.of(ErrorCode.CONFLICT); }
}

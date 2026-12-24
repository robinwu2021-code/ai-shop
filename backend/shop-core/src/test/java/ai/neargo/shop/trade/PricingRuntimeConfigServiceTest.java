package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.common.data.scope.DataScopeSpec;
import ai.neargo.shop.auth.ScopeDim;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.PricingCapabilities;
import ai.neargo.shop.spi.trade.PricingConfigEvidencePort;
import ai.neargo.shop.spi.trade.PricingConfigEvidencePort.Evidence;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.trade.policy.PricingDefinitions;
import ai.neargo.shop.trade.policy.PricingDefinitions.Owner;
import ai.neargo.shop.trade.policy.PricingDefinitions.StoreRevision;
import ai.neargo.shop.trade.policy.PricingRuntimeConfigPolicy;
import ai.neargo.shop.trade.service.impl.PricingRuntimeConfigServiceImpl;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

class PricingRuntimeConfigServiceTest {
    private static final Instant NOW = Instant.parse("2026-10-23T08:00:00Z");
    private final Scope scope = new Scope("MAIN", "E", "A");
    private final Owner owner = Owner.store("MAIN", "E", "A");
    private final PricingDefinitions definitions = mock(PricingDefinitions.class);
    private final DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
    private PricingRuntimeConfigServiceImpl service() {
        return new PricingRuntimeConfigServiceImpl(definitions,
                beans.getBeanProvider(PricingConfigEvidencePort.class), Clock.fixed(NOW, ZoneOffset.UTC));
    }
    private void active(StoreRevision row) {
        when(definitions.activeStore(owner, "FOOD")).thenReturn(row);
        when(definitions.activeRevisionNo(owner, "FOOD")).thenReturn(row.revisionNo());
    }
    private Evidence evidence(PricingConfigEvidencePort.Scope requested) {
        return new Evidence(requested, PricingRuntimeFixture.CAPS, "CAP", NOW.plusSeconds(180), Set.of(),
                List.of(new PricingSourceRef("OWNER", "CAPABILITY", "CAP", 1, null, null)));
    }
    @Test void readsThePublishedVersion() throws Exception {
        var row = PricingRuntimeFixture.revision(); active(row);
        beans.registerSingleton("owner", (PricingConfigEvidencePort) this::evidence);
        var first = service().resolve(scope, "FOOD");
        assertThat(service().resolve(scope, "FOOD").snapshotHash()).isEqualTo(first.snapshotHash());
        assertThat(first.config().configHash()).isEqualTo(row.effectiveHash());
        assertThat(first.templateRevisionNo()).isEqualTo("TR");
    }
    @Test void missingAndAmbiguousEvidenceNeverBecomeZeroOrMaximumCapabilities() throws Exception {
        active(PricingRuntimeFixture.revision());
        assertThatThrownBy(() -> service().resolve(scope, "FOOD")).isInstanceOf(BizException.class);
        beans.registerSingleton("one", (PricingConfigEvidencePort) this::evidence);
        beans.registerSingleton("two", (PricingConfigEvidencePort) this::evidence);
        assertThatThrownBy(() -> service().resolve(scope, "FOOD")).isInstanceOf(BizException.class);
    }
    @Test void expiredForeignOrConflictingOwnerVersionsAreRejected() throws Exception {
        active(PricingRuntimeFixture.revision());
        beans.registerSingleton("owner", (PricingConfigEvidencePort) requested -> new Evidence(requested,
                PricingRuntimeFixture.CAPS, "CAP", NOW, Set.of(), evidence(requested).sources()));
        assertThatThrownBy(() -> service().resolve(scope, "FOOD")).isInstanceOf(BizException.class);
        beans.destroySingleton("owner");
        beans.registerSingleton("owner", (PricingConfigEvidencePort) requested -> new Evidence(
                new PricingConfigEvidencePort.Scope("MAIN", "OTHER", "A", "CONF", false),
                PricingRuntimeFixture.CAPS, "CAP", NOW.plusSeconds(180), Set.of(), evidence(requested).sources()));
        assertThatThrownBy(() -> service().resolve(scope, "FOOD")).isInstanceOf(BizException.class);
        beans.destroySingleton("owner");
        beans.registerSingleton("owner", (PricingConfigEvidencePort) requested -> new Evidence(requested,
                PricingRuntimeFixture.CAPS, "CAP", NOW.plusSeconds(180), Set.of(),
                List.of(new PricingSourceRef("OWNER", "CAPABILITY", "CAP", 1, null, null),
                        new PricingSourceRef("OWNER", "CAPABILITY", "CAP", 2, null, null))));
        assertThatThrownBy(() -> service().resolve(scope, "FOOD")).isInstanceOf(BizException.class);
    }
    @Test void ownerCapabilityDowngradeAndFrozenSnapshotTamperingBlockConsumption() throws Exception {
        var row = PricingRuntimeFixture.revision(); active(row);
        beans.registerSingleton("owner", (PricingConfigEvidencePort) requested -> new Evidence(requested,
                new PricingCapabilities(0, 0, false, false, false), "CAP", NOW.plusSeconds(180), Set.of(),
                evidence(requested).sources()));
        assertThatThrownBy(() -> service().resolve(scope, "FOOD")).isInstanceOf(BizException.class);
        beans.destroySingleton("owner"); beans.registerSingleton("owner", (PricingConfigEvidencePort) this::evidence);
        active(PricingRuntimeFixture.with(row, 3, row.effective(), "0".repeat(64), row.ruleCatalogVersion()));
        assertThatThrownBy(() -> service().resolve(scope, "FOOD")).isInstanceOf(BizException.class);
    }
    @Test void activePointerChangeDuringOwnerReadIsAConflict() throws Exception {
        var row = PricingRuntimeFixture.revision(); active(row);
        when(definitions.activeRevisionNo(owner, "FOOD")).thenReturn("OTHER");
        beans.registerSingleton("owner", (PricingConfigEvidencePort) this::evidence);
        assertThatThrownBy(() -> service().resolve(scope, "FOOD")).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }
    @Test void foreignIndustryOldSchemaOrRuleRegistryCannotBeReinterpretedAsCurrent() throws Exception {
        var row = PricingRuntimeFixture.revision(); active(row);
        beans.registerSingleton("owner", (PricingConfigEvidencePort) this::evidence);
        assertThatThrownBy(() -> service().resolve(scope, "RETAIL")).isInstanceOf(BizException.class);
        active(PricingRuntimeFixture.with(row, 2, row.effective(), row.effectiveHash(), row.ruleCatalogVersion()));
        assertThatThrownBy(() -> service().resolve(scope, "FOOD")).isInstanceOf(BizException.class);
        active(PricingRuntimeFixture.with(row, 3, row.effective(), row.effectiveHash(), "OLD"));
        assertThatThrownBy(() -> service().resolve(scope, "FOOD")).isInstanceOf(BizException.class);
    }
    @Test void laterExpiryOfTheSameEvidenceIsNotAConfigurationChange() throws Exception {
        active(PricingRuntimeFixture.revision());
        var calls = new AtomicInteger();
        beans.registerSingleton("owner", (PricingConfigEvidencePort) requested -> new Evidence(requested,
                PricingRuntimeFixture.CAPS, "CAP", NOW.plusSeconds(180 + calls.incrementAndGet()), Set.of(),
                evidence(requested).sources()));
        assertThat(service().resolve(scope, "FOOD").snapshotHash())
                .isEqualTo(service().resolve(scope, "FOOD").snapshotHash());
    }
    @Test void evidenceSetOrderingDoesNotCreateFalseConfigurationChanges() throws Exception {
        active(PricingRuntimeFixture.revision());
        var calls = new AtomicInteger();
        beans.registerSingleton("owner", (PricingConfigEvidencePort) requested -> {
            var a = new PricingSourceRef("OWNER", "CAPABILITY", "A", 1, null, null);
            var b = new PricingSourceRef("OWNER", "CAPABILITY", "B", 1, null, null);
            return new Evidence(requested, PricingRuntimeFixture.CAPS, "CAP", NOW.plusSeconds(180),
                    Set.of("PROFILE_A", "PROFILE_B"), calls.incrementAndGet() == 1 ? List.of(a, b) : List.of(b, a));
        });
        assertThat(service().resolve(scope, "FOOD").snapshotHash())
                .isEqualTo(service().resolve(scope, "FOOD").snapshotHash());
    }
    @Test void ownerCallbackPreservesCallerDataScope() throws Exception {
        active(PricingRuntimeFixture.revision());
        var caller = DataScopeSpec.of(ScopeDim.SELF, Set.of("ACTOR"));
        beans.registerSingleton("owner", (PricingConfigEvidencePort) requested -> {
            assertThat(DataScopeContext.isSkipped()).isFalse();
            assertThat(DataScopeContext.current()).isSameAs(caller);
            return evidence(requested);
        });
        DataScopeContext.set(caller);
        try {
            service().resolve(scope, "FOOD");
            assertThat(DataScopeContext.isSkipped()).isFalse();
            assertThat(DataScopeContext.current()).isSameAs(caller);
        } finally { DataScopeContext.clear(); }
    }
    @Test void purePolicyDetectsChangedTemplateOrEffectiveContent() throws Exception {
        var row = PricingRuntimeFixture.revision();
        assertThatThrownBy(() -> PricingRuntimeConfigPolicy.verify(
                PricingRuntimeFixture.withTemplateHash(row, "f".repeat(64)), PricingRuntimeFixture.CAPS))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> PricingRuntimeConfigPolicy.verify(
                PricingRuntimeFixture.with(row, 3, "{}", row.effectiveHash(), row.ruleCatalogVersion()),
                PricingRuntimeFixture.CAPS)).isInstanceOf(RuntimeException.class);
    }
}

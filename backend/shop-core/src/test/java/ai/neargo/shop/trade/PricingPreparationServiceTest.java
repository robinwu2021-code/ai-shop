package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.MerchantTaxSnapshot;
import ai.neargo.shop.common.pricing.MoneyMinor;
import ai.neargo.shop.common.pricing.PriceTaxMode;
import ai.neargo.shop.common.pricing.PricingUnit;
import ai.neargo.shop.common.pricing.TaxSettingDefinition;
import ai.neargo.shop.spi.product.GoodsPricingPolicyFacts;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.spi.trade.PricingConfigEvidencePort;
import ai.neargo.shop.spi.trade.PricingSourceFacts;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Component;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Credentials;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Kind;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Snapshot;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.spi.trade.PricingTaxSettingPort;
import ai.neargo.shop.trade.dto.PricingPreparation.RuntimeConfig;
import ai.neargo.shop.trade.policy.DefaultPricingConfig;
import ai.neargo.shop.trade.policy.PricingRuntimeConfigPolicy;
import ai.neargo.shop.trade.service.PricingRuntimeConfigService;
import ai.neargo.shop.trade.service.PricingSourceService;
import ai.neargo.shop.trade.service.impl.PricingPreparationServiceImpl;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PricingPreparationServiceTest {
    private static final Instant NOW = Instant.parse("2026-10-23T08:00:00Z");
    private final Scope scope = new Scope("MAIN", "E", "A");
    private final PricingSourceRef source = new PricingSourceRef("FOOD", "CART", "C", 4, null, null);
    private final PricingSourceService sources = mock(PricingSourceService.class);
    private final PricingRuntimeConfigService rules = mock(PricingRuntimeConfigService.class);
    private final PricingTaxSettingPort taxes = mock(PricingTaxSettingPort.class);
    private final GoodsPricingPolicyPort catalog = mock(GoodsPricingPolicyPort.class);
    private final DefaultPricingConfig defaults = mock(DefaultPricingConfig.class);
    private final PricingPreparationServiceImpl service = new PricingPreparationServiceImpl(sources, rules, taxes, catalog,
            IndustrySourceFixture.registry(), IndustrySourceFixture.market("CN", "CNY"), defaults,
            Clock.fixed(NOW, ZoneOffset.UTC));
    private Snapshot source(String subject, long amount) {
        return PricingSourceFacts.freeze(scope, subject, source, "POS", "a".repeat(64), List.of(new Component(Kind.MAIN,
                new PricingUnit("L", null, "G", "S", "V", "L", BigDecimal.ZERO, BigDecimal.ONE,
                        new MoneyMinor("CNY", amount), new MoneyMinor("CNY", amount)))));
    }
    private GoodsPricingPolicyPort.Snapshot catalog(long version) {
        return GoodsPricingPolicyFacts.freeze(new GoodsPricingPolicyPort.Scope("MAIN", "E", "A"),
                List.of(new GoodsPricingPolicyPort.Policy("P", "G", "S", version, true, TaxClass.STANDARD)));
    }
    private MerchantTaxSnapshot tax(long managedVersion) { return tax(managedVersion, PriceTaxMode.EXCLUSIVE); }
    private MerchantTaxSnapshot tax(long managedVersion, PriceTaxMode mode) {
        var definition = new TaxSettingDefinition(true, 500, mode);
        return new MerchantTaxSnapshot("MAIN", "E", "A", managedVersion, MerchantTaxSnapshot.Source.PLATFORM_DEFAULT,
                "PLATFORM", 1, 500, mode, definition.snapshotHash("PLATFORM_DEFAULT:PLATFORM", 1));
    }
    private RuntimeConfig config(String digest) throws Exception { return config("FOOD", digest); }
    private RuntimeConfig config(String industry, String digest) throws Exception {
        return config(industry, digest, NOW.plusSeconds(180));
    }
    private RuntimeConfig config(String industry, String digest, Instant expiresAt) throws Exception {
        var row = PricingRuntimeFixture.revision();
        var evidence = new PricingConfigEvidencePort.Evidence(new PricingConfigEvidencePort.Scope("MAIN", "E", "A",
                "CONF", false), PricingRuntimeFixture.CAPS, "CAP", expiresAt, Set.of(), List.of(source));
        var compiled = PricingRuntimeConfigPolicy.verify(row,
                evidence.capabilities());
        return new RuntimeConfig(scope, industry, "CONF", "R", 1, "TR", "PRICING_RULE_SPEC_V5",
                row.ruleCatalogVersion(), compiled, evidence, digest);
    }
    private void ready() throws Exception {
        when(sources.staff(scope, source)).thenReturn(source(null, 100));
        when(rules.resolve(scope, "FOOD")).thenReturn(config("b".repeat(64)));
        when(taxes.resolve(any())).thenReturn(tax(0));
        when(catalog.resolve(any(), any())).thenReturn(catalog(1));
    }
    @Test void bindsStableSourcesRulesOwnerEvidenceAndManagedTaxWithoutReadClockInDigest() throws Exception {
        ready(); var prepared = service.staff(scope, source);
        assertThat(prepared.tax().rateBp()).isEqualTo(500);
        assertThat(prepared.expiresAt()).isEqualTo(NOW.plusSeconds(180));
        assertThat(service.staff(scope, source).preparationHash()).isEqualTo(prepared.preparationHash());
        verify(sources, times(4)).staff(scope, source);
        verify(rules, times(4)).resolve(scope, "FOOD");
    }
    /** X22：先补配置再取配置；只问「启用没有」不会建，来源被拒的也不会建 */
    @Test void quotingBuildsTheDefaultConfigFirstButAskingWhetherItIsConfiguredDoesNot() throws Exception {
        ready();
        assertThat(service.configured(scope, "FOOD")).isFalse();
        when(sources.staff(scope, source)).thenThrow(BizException.of(ErrorCode.FORBIDDEN));
        assertThatThrownBy(() -> service.staff(scope, source)).isInstanceOf(BizException.class);
        verifyNoInteractions(defaults);
        org.mockito.Mockito.doReturn(source(null, 100)).when(sources).staff(scope, source);
        service.staff(scope, source);
        var order = org.mockito.Mockito.inOrder(defaults, rules);
        order.verify(defaults).ensure(scope, "FOOD");
        order.verify(rules, times(2)).resolve(scope, "FOOD");
    }
    /** 餐饮验收 X8：凭证到期时间往后推不算内容变了，报过的价还能下单 */
    @Test void laterEvidenceExpiryDoesNotInvalidateAQuoteWithUnchangedContent() throws Exception {
        ready(); var quoted = service.staff(scope, source);
        when(rules.resolve(scope, "FOOD")).thenReturn(config("FOOD", "b".repeat(64), NOW.plusSeconds(300)));
        var confirmed = service.confirmStaff(scope, source, quoted.preparationHash());
        assertThat(confirmed.expiresAt()).isEqualTo(NOW.plusSeconds(300));
    }
    @Test void sourceOrRuleChangeDuringPreparationConflicts() throws Exception {
        ready(); when(sources.staff(scope, source)).thenReturn(source(null, 100), source(null, 101));
        assertThatThrownBy(() -> service.staff(scope, source)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        when(sources.staff(scope, source)).thenReturn(source(null, 100));
        when(rules.resolve(scope, "FOOD")).thenReturn(config("b".repeat(64)), config("c".repeat(64)));
        assertThatThrownBy(() -> service.staff(scope, source)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }
    @Test void taxManagedVersionChangeEvenWithSameRateRequiresFreshConfirmation() throws Exception {
        ready(); var original = service.staff(scope, source);
        when(taxes.resolve(any())).thenReturn(tax(1));
        assertThatThrownBy(() -> service.confirmStaff(scope, source, original.preparationHash()))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }
    @Test void taxChangeDuringPreparationCannotReturnMixedVersions() throws Exception {
        ready(); when(taxes.resolve(any())).thenReturn(tax(0), tax(1));
        assertThatThrownBy(() -> service.staff(scope, source)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }
    @Test void oldHashDoesNotRestoreRevokedSourceAccess() throws Exception {
        ready(); var original = service.staff(scope, source);
        when(sources.staff(scope, source)).thenThrow(BizException.of(ErrorCode.FORBIDDEN));
        assertThatThrownBy(() -> service.confirmStaff(scope, source, original.preparationHash()))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }
    @Test void customerUsesOriginalCredentialsAndMissingOwnerBlocksBeforeTaxRead() throws Exception {
        var credentials = new Credentials("SESSION", "secret", "BUYER");
        when(sources.customer(source, credentials)).thenReturn(source("SESSION", 100));
        when(rules.resolve(scope, "FOOD")).thenThrow(BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED));
        assertThatThrownBy(() -> service.customer(source, credentials)).isInstanceOf(BizException.class);
        verify(sources).customer(source, credentials); verifyNoInteractions(taxes);
    }
    @Test void forbiddenOrMalformedSourceCannotTriggerRuleAndTaxReads() {
        when(sources.staff(scope, source)).thenThrow(BizException.of(ErrorCode.FORBIDDEN));
        assertThatThrownBy(() -> service.staff(scope, source)).isInstanceOf(BizException.class);
        verifyNoInteractions(rules, taxes);
    }
    @Test void missingOrForeignCatalogPoliciesNeverDefaultToPromotionOrZeroTax() throws Exception {
        ready(); when(catalog.resolve(any(), any())).thenReturn(null);
        assertThatThrownBy(() -> service.staff(scope, source)).isInstanceOf(BizException.class);
        when(catalog.resolve(any(), any())).thenReturn(GoodsPricingPolicyFacts.freeze(
                new GoodsPricingPolicyPort.Scope("MAIN", "OTHER", "A"),
                List.of(new GoodsPricingPolicyPort.Policy("P", "G", "S", 1, true, TaxClass.STANDARD))));
        assertThatThrownBy(() -> service.staff(scope, source)).isInstanceOf(BizException.class);
    }
    @Test void catalogVersionChangeConflictsEvenWithUnchangedEligibilityAndTaxClass() throws Exception {
        ready(); var prepared = service.staff(scope, source);
        when(catalog.resolve(any(), any())).thenReturn(catalog(2));
        assertThatThrownBy(() -> service.confirmStaff(scope, source, prepared.preparationHash()))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        when(catalog.resolve(any(), any())).thenReturn(catalog(1), catalog(2));
        assertThatThrownBy(() -> service.staff(scope, source)).isInstanceOf(BizException.class);
    }
    @Test void malformedExpectedHashDoesNotReadAnySource() {
        assertThatThrownBy(() -> service.confirmStaff(scope, source, "invalid")).isInstanceOf(BizException.class);
        verifyNoInteractions(sources, rules, taxes);
    }

    /** 行业码与来源系统可以不同名：按声明找配置，不把来源系统当行业码 */
    @Test void registeredIndustryIsPreparedWithItsDeclaredIndustryCodeAndLocalCurrency() throws Exception {
        var demo = IndustrySourceFixture.DEMO_SOURCE;
        when(sources.staff(scope, demo)).thenReturn(demoSource("TWD"));
        when(rules.resolve(scope, "DEMO_SERVICE")).thenReturn(config("DEMO_SERVICE", "b".repeat(64)));
        when(taxes.resolve(any())).thenReturn(tax(0, PriceTaxMode.INCLUSIVE));
        when(catalog.resolve(any(), any())).thenReturn(catalog(1));
        var prepared = demoService("TW", "TWD").staff(scope, demo);
        assertThat(prepared.tax().algorithm()).isEqualTo("TW_INVOICE_HALF_UP_V1");
        assertThat(prepared.source().prices().currency()).isEqualTo("TWD");
        assertThat(prepared.source().source()).isEqualTo(demo);
    }
    /** 来源报的币种与门店市场不一致时拒绝：不能把人民币价当成台币价 */
    @Test void sourcePriceInAnotherMarketsCurrencyIsRejected() {
        var demo = IndustrySourceFixture.DEMO_SOURCE;
        when(sources.staff(scope, demo)).thenReturn(demoSource("CNY"));
        assertUnsupported(demoService("TW", "TWD"), demo);
        verify(rules, org.mockito.Mockito.never()).resolve(any(), any());
    }
    @Test void undeclaredSourcesAndSourceTypesAreRejectedBeforeAnyRuleIsRead() {
        for (var undeclared : List.of(new PricingSourceRef("OTHER", "WORK_ORDER", "W1", 1, null, null),
                new PricingSourceRef("BEAUTY", "CART", "W1", 1, null, null),
                new PricingSourceRef("FOOD", "ORDER", "C", 4, null, null))) {
            assertUnsupported(demoService("CN", "CNY"), undeclared);
        }
        org.mockito.Mockito.verifyNoInteractions(sources, rules, taxes, catalog);
    }
    private PricingPreparationServiceImpl demoService(String market, String currency) {
        return new PricingPreparationServiceImpl(sources, rules, taxes, catalog,
                IndustrySourceFixture.registry(IndustrySourceFixture.DEMO),
                IndustrySourceFixture.market(market, currency), defaults, Clock.fixed(NOW, ZoneOffset.UTC));
    }
    private Snapshot demoSource(String currency) {
        return PricingSourceFacts.freeze(scope, null, IndustrySourceFixture.DEMO_SOURCE, "POS", "a".repeat(64),
                List.of(new Component(Kind.MAIN, new PricingUnit("L", null, "G", "S", "V", "L", BigDecimal.ZERO,
                        BigDecimal.ONE, new MoneyMinor(currency, 100), new MoneyMinor(currency, 100)))));
    }
    private void assertUnsupported(PricingPreparationServiceImpl target, PricingSourceRef ref) {
        assertThatThrownBy(() -> target.staff(scope, ref)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
    }
}

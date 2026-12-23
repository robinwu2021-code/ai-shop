package ai.neargo.shop.trade;

import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.MerchantTaxSnapshot;
import ai.neargo.shop.common.pricing.PriceTaxMode;
import ai.neargo.shop.common.pricing.PricingCapabilities;
import ai.neargo.shop.common.pricing.TaxSettingDefinition;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.trade.PricingConfigEvidencePort.Scope;
import ai.neargo.shop.spi.trade.PricingFundingCapabilities;
import ai.neargo.shop.spi.trade.PricingFundingCapabilities.Family;
import ai.neargo.shop.spi.trade.PricingFundingCapabilities.Status;
import ai.neargo.shop.spi.trade.PricingTaxSettingPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import ai.neargo.shop.trade.mapper.TradeMappers.PricingTemplateRevisionMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.StorePricingConfigMapper;
import ai.neargo.shop.trade.policy.PricingMarketPolicy;
import ai.neargo.shop.trade.service.PricingFundingCapabilityService;
import ai.neargo.shop.trade.service.impl.PricingConfigEvidenceServiceImpl;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PricingConfigEvidenceServiceTest {
    private static final Instant NOW = Instant.parse("2026-10-23T08:01:10Z");
    private final Scope scope = new Scope("MAIN", "E", "A", "CONF", false);
    private final StorePricingConfigMapper configs = mock(StorePricingConfigMapper.class);
    private final PricingTemplateRevisionMapper templates = mock(PricingTemplateRevisionMapper.class);
    private final StoreDirectoryPort stores = mock(StoreDirectoryPort.class);
    private final MerchantScopeFactsPort owners = mock(MerchantScopeFactsPort.class);
    private final MerchantQueryPort merchants = mock(MerchantQueryPort.class);
    private final MarketPort markets = mock(MarketPort.class);
    private final PricingFundingCapabilityService funding = mock(PricingFundingCapabilityService.class);
    private final PricingTaxSettingPort taxes = mock(PricingTaxSettingPort.class);
    private PricingConfigEvidenceServiceImpl service(Instant now) {
        return new PricingConfigEvidenceServiceImpl(configs, templates, stores, owners,
                new PricingMarketPolicy(merchants, markets), IndustrySourceFixture.registry(IndustrySourceFixture.DEMO),
                funding, taxes, Clock.fixed(now, ZoneOffset.UTC));
    }
    private MerchantTaxSnapshot tax(long managed) {
        return new MerchantTaxSnapshot("MAIN", "E", "A", managed, MerchantTaxSnapshot.Source.PLATFORM_DEFAULT,
                "PLATFORM", 1, 500, PriceTaxMode.EXCLUSIVE,
                new TaxSettingDefinition(true, 500, PriceTaxMode.EXCLUSIVE).snapshotHash("PLATFORM_DEFAULT:PLATFORM", 1));
    }
    private void ready() throws Exception {
        when(owners.entityActive("MAIN", "E")).thenReturn(true);
        when(owners.storesOwned("MAIN", "E", Set.of("A"))).thenReturn(true);
        when(stores.cards(List.of("A"))).thenReturn(Map.of("A", new StoreDirectoryPort.StoreCard("A", "Store", "E",
                null, "ACTIVE", true, null, null, null, null, 0, 0)));
        when(merchants.marketOf("E")).thenReturn("CN");
        when(markets.find("CN")).thenReturn(Optional.of(new MarketPort.MarketBrief("CN", "China", "CNY", 2,
                "Asia/Shanghai", 1, true)));
        var rows = PricingRuntimeFixture.rows();
        rows.head().setDraftSchemaVersion(3); rows.head().setDraftTemplateRevisionNo("TR");
        rows.head().setDraftOverride("{}"); rows.head().setDraftVersion(1L); rows.head().setVersion(1L);
        when(configs.selectOne(any())).thenReturn(rows.head());
        when(templates.selectOne(any())).thenReturn(rows.template());
        when(funding.inspect(any(), any())).thenAnswer(invocation -> PricingFundingCapabilities.freeze(
                invocation.getArgument(0), invocation.getArgument(1), Status.SOURCE_UNSUPPORTED));
        when(taxes.resolve(any())).thenReturn(tax(1));
    }
    @Test void exactOwnerNegativeReceiptsProveZeroWithStableReferenceAndRealTaxVersions() throws Exception {
        ready(); var first = service(NOW).load(scope); var second = service(NOW.plusSeconds(30)).load(scope);
        assertThat(first.reference()).isEqualTo(second.reference());
        assertThat(first.sources()).isEqualTo(second.sources());
        assertThat(first.capabilities()).isEqualTo(new PricingCapabilities(0, 0, false, false, false));
        assertThat(first.expiresAt()).isEqualTo(NOW.plusSeconds(300));
        assertThat(first.reference()).hasSize(32);
        assertThat(first.sources()).anySatisfy(source -> {
            assertThat(source.sourceType()).isEqualTo("PRICING_TAX");
            assertThat(source.sourceNo()).isEqualTo("PLATFORM");
            assertThat(source.sourceVersion()).isEqualTo(1);
            assertThat(source.scopeVersion()).isEqualTo(1);
        });
    }
    @Test void taiwanStoreIsAcceptedOnlyOnATaiwanDeploymentWithItsOwnCurrency() throws Exception {
        ready(); when(merchants.marketOf("E")).thenReturn("TW");
        when(markets.find("TW")).thenReturn(Optional.of(new MarketPort.MarketBrief("TW", "Taiwan", "TWD", 2,
                "Asia/Taipei", 4.4, true)));
        assertThatThrownBy(() -> service(NOW).load(scope)).isInstanceOf(BizException.class);
        var taiwan = service(NOW);
        ReflectionTestUtils.invokeMethod(taiwan, "setHomeMarket", "TW");
        assertThat(taiwan.load(scope).capabilities())
                .isEqualTo(new PricingCapabilities(0, 0, false, false, false));
        // 储值不参与报价：问了会被拒，行业单就报不出价
        verify(funding, org.mockito.Mockito.never()).inspect(eq(Family.STORED_VALUE), any());
        verify(funding, atLeastOnce()).inspect(Family.ORDER_COUPON,
                new PricingFundingCapabilities.Scope("MAIN", "E", "A", "FOOD", "CART", "TWD"));
    }
    @Test void absentOrUnavailableFundingOwnerDoesNotTurnIntoZeroCapability() throws Exception {
        ready();
        org.mockito.Mockito.doThrow(BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED))
                .when(funding).inspect(eq(Family.ORDER_COUPON), any());
        assertThatThrownBy(() -> service(NOW).load(scope)).isInstanceOf(BizException.class);
        org.mockito.Mockito.doAnswer(invocation -> PricingFundingCapabilities.freeze(
                invocation.getArgument(0), invocation.getArgument(1), Status.OWNER_UNAVAILABLE))
                .when(funding).inspect(eq(Family.ORDER_COUPON), any());
        assertThatThrownBy(() -> service(NOW).load(scope)).isInstanceOf(BizException.class);
    }
    @Test void disabledCurrencyOrTenantFailureIsNotTheExplicitSourceUnsupportedProof() throws Exception {
        ready();
        for (var status : List.of(Status.DISABLED, Status.CURRENCY_UNSUPPORTED, Status.TENANT_UNSUPPORTED)) {
            org.mockito.Mockito.doAnswer(invocation -> PricingFundingCapabilities.freeze(
                    invocation.getArgument(0), invocation.getArgument(1), status))
                    .when(funding).inspect(any(), any());
            assertThatThrownBy(() -> service(NOW).load(scope)).isInstanceOf(BizException.class);
        }
    }
    @Test void globalTemplatePublicationHasNoFabricatedStoreEvidence() {
        assertThatThrownBy(() -> service(NOW).load(new Scope("MAIN", null, null, "T", true)))
                .isInstanceOf(BizException.class);
        verifyNoInteractions(owners, stores, funding, taxes, configs, templates);
    }
    @Test void wrongStoreOwnerAndMissingMarketFailBeforeCapabilityInference() throws Exception {
        ready(); when(owners.storesOwned("MAIN", "E", Set.of("A"))).thenReturn(false);
        assertThatThrownBy(() -> service(NOW).load(scope)).isInstanceOf(BizException.class);
        verifyNoInteractions(funding, taxes);
        when(owners.storesOwned("MAIN", "E", Set.of("A"))).thenReturn(true);
        when(markets.find("CN")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service(NOW).load(scope)).isInstanceOf(BizException.class);
        verifyNoInteractions(funding, taxes);
    }
    @Test void sameRateWithNewManagedTaxVersionChangesEvidenceAndConcurrentChangeConflicts() throws Exception {
        ready(); var original = service(NOW).load(scope);
        when(taxes.resolve(any())).thenReturn(tax(2));
        assertThat(service(NOW).load(scope).reference()).isNotEqualTo(original.reference());
        when(taxes.resolve(any())).thenReturn(tax(1), tax(2));
        assertThatThrownBy(() -> service(NOW).load(scope)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }
    /** 餐饮验收 X8：整 5 分钟前 2 秒报价，跨过去下单，内容没变就是同一份凭证；每次都从取的那一刻起算 300 秒 */
    @Test void sameContentKeepsItsReferenceAcrossTheFiveMinuteBoundary() throws Exception {
        ready(); var before = Instant.parse("2026-10-23T08:04:58Z"); var after = Instant.parse("2026-10-23T08:05:01Z");
        var quoted = service(before).load(scope);
        var confirmed = service(after).load(scope);
        assertThat(confirmed.reference()).isEqualTo(quoted.reference());
        assertThat(quoted.expiresAt()).isEqualTo(before.plusSeconds(300));
        assertThat(confirmed.expiresAt()).isEqualTo(after.plusSeconds(300));
    }

    /** 非餐饮行业、台湾门店也能取到能力证据；来源按声明的主类型核对 */
    @Test void registeredIndustryInItsOwnMarketGetsEvidenceForItsDeclaredSource() throws Exception {
        ready(); industry("DEMO_SERVICE"); market("TWD", 2);
        var deployed = service(NOW);
        ReflectionTestUtils.invokeMethod(deployed, "setHomeMarket", merchants.marketOf("E"));
        assertThat(deployed.load(scope).capabilities())
                .isEqualTo(new PricingCapabilities(0, 0, false, false, false));
        var asked = org.mockito.ArgumentCaptor.forClass(PricingFundingCapabilities.Scope.class);
        org.mockito.Mockito.verify(funding, org.mockito.Mockito.atLeastOnce()).inspect(any(), asked.capture());
        assertThat(asked.getAllValues()).allSatisfy(s -> {
            assertThat(s.sourceSystem()).isEqualTo("BEAUTY");
            assertThat(s.sourceType()).isEqualTo("WORK_ORDER");
            assertThat(s.currency()).isEqualTo("TWD");
        });
    }
    /** 行业没有来源声明（零售自己的模板）、市场小数位没核对过，都不给证据 */
    @Test void industryWithoutADeclaredSourceAndUncheckedCurrencyScaleStayBlocked() throws Exception {
        ready(); industry("RETAIL");
        assertThatThrownBy(() -> service(NOW).load(scope)).isInstanceOf(BizException.class);
        industry("DEMO_SERVICE"); market("JPY", 0);
        assertThatThrownBy(() -> service(NOW).load(scope)).isInstanceOf(BizException.class);
        verifyNoInteractions(funding, taxes);
    }
    private void industry(String code) throws Exception {
        var rows = PricingRuntimeFixture.rows();
        rows.head().setDraftSchemaVersion(3); rows.head().setDraftTemplateRevisionNo("TR");
        rows.head().setDraftOverride("{}"); rows.head().setDraftVersion(1L); rows.head().setVersion(1L);
        rows.head().setIndustryCode(code); rows.template().setIndustryCode(code);
        when(configs.selectOne(any())).thenReturn(rows.head());
        when(templates.selectOne(any())).thenReturn(rows.template());
    }
    private void market(String currency, int scale) {
        when(merchants.marketOf("E")).thenReturn("M");
        when(markets.find("M")).thenReturn(Optional.of(
                new MarketPort.MarketBrief("M", "M", currency, scale, "Asia/Taipei", 1, true)));
    }
}

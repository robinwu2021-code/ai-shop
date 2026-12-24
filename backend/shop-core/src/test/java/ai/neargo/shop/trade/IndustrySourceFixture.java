package ai.neargo.shop.trade;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.trade.IndustrySourceDeclaration;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.policy.IndustrySourceRegistry;
import ai.neargo.shop.trade.policy.PricingMarketPolicy;

import org.springframework.beans.factory.ObjectProvider;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** 测试用的非餐饮行业：来源系统与行业码故意不同名，零售代码里出现任何写死的行业都会在它身上露出来。 */
final class IndustrySourceFixture {
    static final IndustrySourceDeclaration DEMO = new IndustrySourceDeclaration("BEAUTY", "DEMO_SERVICE",
            List.of("WORK_ORDER"), Set.of("WORK_ORDER"), Set.of("WORK_ORDER"), Set.of("WORK_ORDER"),
            Set.of(Fulfillments.STORE_VERIFY, Fulfillments.DINE_IN), true);
    static final PricingSourceRef DEMO_SOURCE = new PricingSourceRef("BEAUTY", "WORK_ORDER", "W1", 1, null, null);

    private IndustrySourceFixture() { }

    /** 生产里餐饮插件没有自己声明，靠过渡声明准入；测试也这样，不替它登记 */
    static IndustrySourceRegistry registry(IndustrySourceDeclaration... declared) {
        return registry(Arrays.stream(declared).map(d -> port(d.sourceSystem(), d)).toList());
    }

    static IndustrySourceRegistry registryOfPortWithoutDeclaration(String sourceSystem) {
        return registry(List.of(port(sourceSystem, null)));
    }

    @SuppressWarnings("unchecked")
    private static IndustrySourceRegistry registry(List<PricingSourceFactsPort> registered) {
        ObjectProvider<PricingSourceFactsPort> ports = mock(ObjectProvider.class);
        lenient().when(ports.orderedStream()).thenAnswer(call -> registered.stream());
        return new IndustrySourceRegistry(ports);
    }

    static PricingMarketPolicy market(String market, String currency) {
        return market(market, currency, 2);
    }

    static PricingMarketPolicy market(String market, String currency, int scale) {
        var merchants = mock(MerchantQueryPort.class);
        var markets = mock(MarketPort.class);
        lenient().when(merchants.marketOf(any())).thenReturn(market);
        lenient().when(markets.find(market)).thenReturn(Optional.of(
                new MarketPort.MarketBrief(market, market, currency, scale, "Asia/Taipei", 1, true)));
        return new PricingMarketPolicy(merchants, markets);
    }

    private static PricingSourceFactsPort port(String system, IndustrySourceDeclaration declaration) {
        return new PricingSourceFactsPort() {
            @Override public String sourceSystem() { return system; }
            @Override public IndustrySourceDeclaration declaration() { return declaration; }
            @Override public Snapshot staff(Scope scope, PricingSourceRef source) { throw new AssertionError(); }
            @Override public Snapshot customer(PricingSourceRef source, Credentials c) { throw new AssertionError(); }
        };
    }
}

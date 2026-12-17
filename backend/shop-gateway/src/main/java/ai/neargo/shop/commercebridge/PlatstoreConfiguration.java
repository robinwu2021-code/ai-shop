package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.foundation.*;
import ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.dict.DictionaryPort;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.svc.ServiceLocator;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;

import java.time.Clock;
import java.util.Set;

import javax.sql.DataSource;

/** The mall runs in platstore. Everything here that needs it goes through these beans. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "commerce.enabled", havingValue = "true")
class PlatstoreConfiguration {
    @Bean
    PlatstoreMallClient platstoreMallClient(ServiceLocator locator,
            @Value("${shop.commerce.mall.gateway-signing-key:}") String key) {
        return new PlatstoreMallClient(locator, key);
    }

    @Bean
    PlatstoreCalls platstoreCalls(PlatstoreMallClient client) {
        return new PlatstoreCalls(client);
    }

    @Bean
    PlatstoreStores platstoreStores(PlatstoreCalls calls,
            @Qualifier(ModuleDataSources.PLATFORM_DATA_SOURCE) DataSource platform, MarketPort markets) {
        return new PlatstoreStores(calls, platform, markets);
    }

    @Bean
    @Profile("api")
    FoundationQueryFacade platstoreFoundation(PlatstoreCalls calls, PlatstoreStores stores,
            @Qualifier(ModuleDataSources.PLATFORM_DATA_SOURCE) DataSource platform, FoundationAuthorityPort authority,
            ObjectProvider<FoundationPurchaseAvailabilityPort> purchase, ObjectProvider<Clock> clocks,
            ObjectProvider<DictionaryPort> dictionary) {
        return new PlatstoreFoundation(calls, stores, new JdbcPlatformEndGrantStore(platform), authority,
                purchase.getIfAvailable(() -> (actor, catalog) -> Set.of()), clocks.getIfAvailable(Clock::systemUTC),
                () -> OpsStoreSetupQuery.localTypes(dictionary.getObject().storeIndustries()));
    }

    @Bean
    @Profile({"api", "ops"})
    @ConditionalOnProperty(name = {"commerce.mall.enabled", "commerce.mall.http.enabled"}, havingValue = "true")
    MallForwarder mallForwarder(ShopMallAuthority authority, ShopCommerceStoreAdapter stores, PlatstoreMallClient client,
            PlatstoreStores malls) {
        return new MallForwarder(authority, stores, client, malls);
    }
}

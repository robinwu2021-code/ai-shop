package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.mall.reporting.PurchaseOrderQueryPort;
import ai.neargo.commerce.api.port.MallStoreWriter;
import ai.neargo.shop.svc.ServiceLocator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.*;

@Configuration(proxyBeanMethods = false)
@Profile({"api","ops"})
@ConditionalOnProperty(name={"commerce.enabled","commerce.mall.enabled","commerce.mall.http.enabled"}, havingValue="true")
@EnableConfigurationProperties(MallRoutingProperties.class)
class MallRoutingConfiguration {
    @Bean
    PlatstoreMallClient platstoreMallClient(ServiceLocator locator,
            @Value("${shop.commerce.mall.gateway-signing-key:}") String key) {
        return new PlatstoreMallClient(locator,key);
    }

    @Bean
    EntityPlanMallRoute entityPlanMallRoute(org.springframework.beans.factory.BeanFactory beans,
            @Value("${shop.modules.mall.datasource:}") String pool, MallStoreWriter writers,
            MallRoutingProperties settings, PlatstoreMallClient remote,tools.jackson.databind.ObjectMapper json, ShopMallAuthority authority) {
        var ds=pool.isBlank()?beans.getBean(javax.sql.DataSource.class)
                :beans.getBean(pool+"DataSource",javax.sql.DataSource.class);
        return new EntityPlanMallRoute(new org.springframework.jdbc.core.JdbcTemplate(ds),json,writers,settings,remote,authority);
    }

    @Bean
    MallProviderRouter mallProviderRouter(MallRoutingProperties settings, MallStoreWriter writers,
            ShopMallAuthority authority, ShopCommerceStoreAdapter stores,
            PlatstoreMallClient client, PurchaseOrderQueryPort orders, EntityPlanMallRoute entity) {
        return new MallProviderRouter(settings,writers,authority,stores,client,orders,entity);
    }
}

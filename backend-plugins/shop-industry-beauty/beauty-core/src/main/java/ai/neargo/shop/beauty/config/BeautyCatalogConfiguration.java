package ai.neargo.shop.beauty.config;

import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.ServiceCatalogQueryService;
import ai.neargo.shop.beauty.service.impl.ServiceCatalogQueryServiceImpl;
import ai.neargo.shop.beauty.service.impl.ServiceDefinitions;
import ai.neargo.shop.beauty.service.impl.StorePrices;
import ai.neargo.shop.spi.product.ServiceCatalogFactsPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/** No fallback catalog facts: absent product/directory authority rejects catalog reads. */
@Configuration(proxyBeanMethods = false)
@org.springframework.context.annotation.Import(BeautyServiceDefinitionsConfiguration.class)
@ConditionalOnBeautyEnabled
public class BeautyCatalogConfiguration {
    @Bean
    ServiceCatalogQueryService serviceCatalogQueryService(BeautyMappers.StorePolicyMapper policies,
            BeautyMappers.StorePolicyVersionMapper versions, ServiceDefinitions definitions,
            ObjectProvider<ServiceCatalogFactsPort> facts, StorePrices prices, ObjectMapper json) {
        return new ServiceCatalogQueryServiceImpl(policies, versions, definitions, facts, prices, json);
    }
}

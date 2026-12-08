package ai.neargo.shop.beauty.config;

import ai.neargo.shop.beauty.service.ServiceDefinitionService;
import ai.neargo.shop.beauty.service.impl.ServiceDefinitionServiceImpl;
import ai.neargo.shop.beauty.service.impl.ServiceDefinitions;
import ai.neargo.shop.spi.product.ServiceDefinitionPort;
import ai.neargo.shop.spi.product.ServiceProductFactsPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Missing product authority rejects new publication; policy-only deployments remain bootable. */
@Configuration(proxyBeanMethods = false)
@org.springframework.context.annotation.Import(BeautyServiceDefinitionsConfiguration.class)
@ConditionalOnBeautyEnabled
public class BeautyDefinitionConfiguration {
    @Bean
    ServiceDefinitionService serviceDefinitionService(ServiceDefinitions definitions,
            ObjectProvider<ServiceProductFactsPort> products) {
        // 定义写商品库、由商品端口自己的事务与操作号防重（清单 H3），美业这边不开事务、不写回执
        return new ServiceDefinitionServiceImpl(definitions, products);
    }
}

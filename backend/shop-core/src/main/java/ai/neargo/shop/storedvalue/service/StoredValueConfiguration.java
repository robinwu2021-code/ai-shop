package ai.neargo.shop.storedvalue.service;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(StoredValueSettings.class)
class StoredValueConfiguration {
}

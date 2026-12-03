package ai.neargo.shop.commercebridge;

import org.springframework.beans.factory.BeanFactory;
import ai.neargo.shop.common.config.ModuleDataSources;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;

/**
 * Trusted store directory for commerce. Merchant end-access (api) and the operator mall routes
 * (ops) both read the same authoritative store facts, so it is assembled in both profiles.
 */
@Configuration(proxyBeanMethods = false)
@Profile({"api", "ops"})
@ConditionalOnProperty(name = "commerce.enabled", havingValue = "true")
class CommerceStoreDirectoryConfiguration {
    @Bean
    ShopCommerceStoreAdapter commerceStoreDirectory(
            DataSource ds, PlatformTransactionManager manager, BeanFactory beans) {
        // 门店与主体表在 n_base：有平台句柄就走它（平台没绑时它就是主库的别名）。原来只认
        // shop.modules.platform.datasource 这一个键，只绑了公共时会回落到主库（TDD-n_base单句柄 AC4）。
        // 没有数据源注册器的精简装配里没有句柄，回落主库，与原来一样。
        if (beans.containsBean(ModuleDataSources.PLATFORM_DATA_SOURCE))
            return new ShopCommerceStoreAdapter(beans.getBean(ModuleDataSources.PLATFORM_DATA_SOURCE, DataSource.class),
                    beans.getBean(ModuleDataSources.PLATFORM_TX_MANAGER, PlatformTransactionManager.class));
        return new ShopCommerceStoreAdapter(ds, manager);
    }
}

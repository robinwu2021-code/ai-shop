package ai.neargo.shop.commercebridge;

import ai.neargo.shop.auth.PermChecker;
import ai.neargo.shop.common.config.ModuleDataSources;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;

import javax.sql.DataSource;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        prefix = "commerce",
        name = {"enabled", "store-creation.enabled"},
        havingValue = "true")
class CommerceStoreCreationConfiguration {
    @Bean
    HostStoreCreationAuthority hostStoreCreationAuthority(
            @Qualifier(ModuleDataSources.PLATFORM_DATA_SOURCE) DataSource ds, PermChecker permissions) {
        return new HostStoreCreationAuthority(ds, permissions);
    }
}

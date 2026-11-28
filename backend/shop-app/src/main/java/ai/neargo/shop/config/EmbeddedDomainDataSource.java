package ai.neargo.shop.config;

import ai.neargo.shop.common.config.ModuleDataSourceRegistrar;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

final class EmbeddedDomainDataSource {

    private EmbeddedDomainDataSource() {
    }

    static HikariDataSource create(Environment environment, String domain, int maxSize, int minIdle) {
        String dedicated = "shop." + domain + ".datasource";
        String prefix = hasDedicatedUrl(environment, domain) ? dedicated : "spring.datasource";
        DataSourceProperties properties = Binder.get(environment)
                .bindOrCreate(prefix, DataSourceProperties.class);
        if (!StringUtils.hasText(properties.getUrl())) {
            throw new IllegalStateException(dedicated + ".url is required");
        }
        ModuleDataSourceRegistrar.rejectLegacyTarget(dedicated, properties.getUrl(), environment);
        HikariDataSource pool = properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
        pool.setPoolName(domain + "-pool");
        pool.setMaximumPoolSize(maxSize);
        if (minIdle >= 0) {
            pool.setMinimumIdle(Math.min(minIdle, maxSize));
        }
        return pool;
    }

    static boolean hasDedicatedUrl(Environment environment, String domain) {
        return environment.containsProperty("shop." + domain + ".datasource.url");
    }
}

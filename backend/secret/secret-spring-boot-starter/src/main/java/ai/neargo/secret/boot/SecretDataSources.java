package ai.neargo.secret.boot;

import com.zaxxer.hikari.HikariDataSource;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

/**
 * 密钥库连接池：密钥库是独立的库（ADR-069），{@code neargo.secret.datasource.url} 必填；
 * 只有显式声明 {@code share-primary=true}（测试与本机）才借用 {@code spring.datasource.*}。
 */
final class SecretDataSources {

    static final String URL_PROPERTY = "neargo.secret.datasource.url";
    static final String POOL_NAME = "secret-pool";

    /** 旧前缀以环境变量出现时的名字（relaxed binding 的大写下划线形式） */
    private static final Set<String> LEGACY_ENV_PREFIXES = Set.of(
            "SHOP_SECRET_ENV", "SHOP_SECRET_DATASOURCE_", "SHOP_SECRET_POOL_", "SHOP_SECRET_FLYWAY_",
            "SHOP_SECRET_MASTERKEYS_", "SHOP_SECRET_MASTER_KEYS_", "SHOP_SECRET_KMS_");

    private SecretDataSources() {
    }

    static HikariDataSource create(SecretProperties props, Environment environment, List<SecretDataSourceGuard> guards) {
        rejectLegacyPrefix(environment);
        SecretProperties.Datasource cfg = props.datasource();
        String property = URL_PROPERTY;
        if (!StringUtils.hasText(cfg.url())) {
            if (!cfg.sharePrimary()) {
                throw new IllegalStateException(URL_PROPERTY + " is required: the secret store is a dedicated database "
                        + "and must be configured on its own (ADR-069); share-primary=true is for tests and local runs only");
            }
            cfg = Binder.get(environment)
                    .bind("spring.datasource", Bindable.of(SecretProperties.Datasource.class))
                    .orElseThrow(() -> new IllegalStateException(
                            "neargo.secret.datasource.share-primary=true but spring.datasource.url is not set"));
            property = "spring.datasource.url";
            if (!StringUtils.hasText(cfg.url())) {
                throw new IllegalStateException("neargo.secret.datasource.share-primary=true but spring.datasource.url is not set");
            }
        }
        for (SecretDataSourceGuard guard : guards) {
            guard.check(property, cfg.url());
        }
        HikariDataSource pool = new HikariDataSource();
        pool.setJdbcUrl(cfg.url());
        pool.setUsername(cfg.username());
        pool.setPassword(cfg.password());
        if (StringUtils.hasText(cfg.driverClassName())) {
            pool.setDriverClassName(cfg.driverClassName());
        }
        pool.setPoolName(POOL_NAME);
        int maxSize = props.pool().maxSize();
        pool.setMaximumPoolSize(maxSize);
        if (props.pool().minIdle() >= 0) {
            pool.setMinimumIdle(Math.min(props.pool().minIdle(), maxSize));
        }
        return pool;
    }

    /** 前缀 2026-12-07 由 {@code shop.secret.*} 改为 {@code neargo.secret.*}：旧名字还在说明部署配置没跟上，直接失败 */
    static void rejectLegacyPrefix(Environment environment) {
        if (!(environment instanceof ConfigurableEnvironment configurable)) {
            return;
        }
        for (var source : configurable.getPropertySources()) {
            if (!(source instanceof EnumerablePropertySource<?> enumerable)) {
                continue;
            }
            for (String name : enumerable.getPropertyNames()) {
                if (name.startsWith("shop.secret.") || LEGACY_ENV_PREFIXES.stream().anyMatch(name::startsWith)) {
                    throw new IllegalStateException("legacy configuration " + name + " found in " + source.getName()
                            + ": the secret store settings moved to neargo.secret.* (ADR-069), e.g. "
                            + renamed(name));
                }
            }
        }
    }

    static String renamed(String legacy) {
        return legacy.startsWith("shop.secret.")
                ? "neargo.secret." + legacy.substring("shop.secret.".length())
                : "NEARGO_SECRET_" + legacy.substring("SHOP_SECRET_".length());
    }
}

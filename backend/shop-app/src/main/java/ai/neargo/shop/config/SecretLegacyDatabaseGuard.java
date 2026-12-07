package ai.neargo.shop.config;

import ai.neargo.secret.boot.SecretDataSourceGuard;
import ai.neargo.shop.common.config.ModuleDataSourceRegistrar;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 密钥库地址也按「业务不再访问旧库」的规则校验（与各模块数据源同一条，见 {@link ModuleDataSourceRegistrar#rejectLegacyTarget}）：
 * 指向已作废的旧库就拒绝启动。通过 starter 的扩展点接入（TDD-密钥库共享装配与主密钥切换 AC7）。
 */
@Component
class SecretLegacyDatabaseGuard implements SecretDataSourceGuard {

    private final Environment environment;

    SecretLegacyDatabaseGuard(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void check(String property, String jdbcUrl) {
        ModuleDataSourceRegistrar.rejectLegacyTarget(property, jdbcUrl, environment);
    }
}

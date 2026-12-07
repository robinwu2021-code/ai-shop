package ai.neargo.secret.boot;

/**
 * 宿主扩展点：建密钥库连接池之前校验地址（例如拒绝已作废的旧库）。抛异常即启动失败。
 * 容器里可以有零到多个，全部依次调用。
 */
@FunctionalInterface
public interface SecretDataSourceGuard {

    /**
     * @param property 地址来自哪个配置（{@code neargo.secret.datasource.url} 或借用时的 {@code spring.datasource.url}）
     * @param jdbcUrl  密钥库地址
     */
    void check(String property, String jdbcUrl);
}

package ai.neargo.secret.boot;

import ai.neargo.secret.api.SecretNamespace;
import ai.neargo.secret.core.MasterKeyEntry;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 密钥库装配配置（ADR-069、TDD-密钥库共享装配与主密钥切换 §2）。
 *
 * <pre>
 * neargo.secret:
 *   env: PRODUCTION                                  # SANDBOX / PRODUCTION，无默认值：不配就拒绝加解密
 *   datasource:                                      # 密钥库是独立的库，必须独立配置
 *     url: jdbc:mysql://...:3306/n_secret
 *     username: ${NEARGO_SECRET_DB_USER}
 *     password: ${NEARGO_SECRET_DB_PASSWORD}
 *   flyway.enabled: false                            # 只在迁移持有者上开
 *   master-keys:
 *     - alias: pay-prod-2026a                        # 写进 sec_master_key.kms_key_id 的名字
 *       namespace: PAY
 *       provider: ENV                                # ENV（缺省）/ KMS；KMS 条目不带 material
 *       material: ${SECRET_MK_PAY_PROD_2026A}        # 32 字节 Base64，只从环境变量注入
 *       active: true
 * </pre>
 */
@ConfigurationProperties("neargo.secret")
public record SecretProperties(
        String env,
        @DefaultValue Datasource datasource,
        @DefaultValue Pool pool,
        @DefaultValue Flyway flyway,
        List<MasterKey> masterKeys,
        @DefaultValue Kms kms) {

    public SecretProperties {
        masterKeys = masterKeys == null ? List.of() : List.copyOf(masterKeys);
    }

    List<MasterKeyEntry> masterKeyEntries() {
        return masterKeys.stream()
                .map(k -> new MasterKeyEntry(k.alias(), k.namespace(), k.material(), k.active(), k.provider()))
                .toList();
    }

    /**
     * 密钥库连接。
     *
     * @param sharePrimary 只给测试与本机：没配 {@code url} 时借用 {@code spring.datasource.*}；生产不得开
     */
    public record Datasource(String url, String username, String password, String driverClassName,
                             boolean sharePrimary) {

        @Override
        public String toString() {
            return "Datasource[url=" + url + ", username=" + username + ", sharePrimary=" + sharePrimary + "]";
        }
    }

    public record Pool(@DefaultValue("4") int maxSize, @DefaultValue("-1") int minIdle) {
    }

    public record Flyway(boolean enabled, @DefaultValue("classpath:db/secret") String locations) {
    }

    public record Kms(String vendor) {
    }

    /** 一把主密钥；{@link #toString()} 不带材料 */
    public record MasterKey(String alias, SecretNamespace namespace, String provider, String material, boolean active) {

        @Override
        public String toString() {
            return "MasterKey[alias=" + alias + ", namespace=" + namespace + ", provider=" + provider
                    + ", active=" + active + "]";
        }
    }
}

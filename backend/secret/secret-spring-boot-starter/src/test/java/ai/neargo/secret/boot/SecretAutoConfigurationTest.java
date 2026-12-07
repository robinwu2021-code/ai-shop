package ai.neargo.secret.boot;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.secret.api.CredentialVerifier;
import ai.neargo.secret.api.KeyRegistry;
import ai.neargo.secret.api.KeyVault;
import ai.neargo.secret.api.SecretVault;
import com.zaxxer.hikari.HikariDataSource;
import java.util.UUID;
import javax.sql.DataSource;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** TDD-密钥库共享装配与主密钥切换 AC1–AC5（装配面） */
class SecretAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SecretAutoConfiguration.class));

    private static String h2() {
        return "jdbc:h2:mem:sec_" + UUID.randomUUID().toString().replace("-", "")
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
    }

    @Test
    @DisplayName("AC1 配了独立地址：四个契约都在，走 secret-pool，且不是按类型注入的默认数据源")
    void dedicatedStoreWiresContracts() {
        String url = h2();
        runner.withUserConfiguration(HostDataSource.class)
                .withPropertyValues("neargo.secret.datasource.url=" + url, "neargo.secret.datasource.username=sa",
                        "neargo.secret.flyway.enabled=true", "neargo.secret.env=SANDBOX")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx).hasSingleBean(SecretVault.class).hasSingleBean(KeyRegistry.class)
                            .hasSingleBean(KeyVault.class).hasSingleBean(CredentialVerifier.class);
                    HikariDataSource pool = ctx.getBean("secretDataSource", HikariDataSource.class);
                    assertThat(pool.getPoolName()).isEqualTo("secret-pool");
                    assertThat(pool.getJdbcUrl()).isEqualTo(url);
                    assertThat(ctx.getBean(DataSource.class)).as("按类型注入拿到宿主的").isSameAs(ctx.getBean("hostDataSource"));
                });
    }

    @Test
    @DisplayName("AC2 没配地址也没声明借用：启动失败并点名 neargo.secret.datasource.url")
    void missingUrlFails() {
        runner.run(ctx -> assertThat(ctx).getFailure().rootCause()
                .hasMessageContaining("neargo.secret.datasource.url is required"));
    }

    @Test
    @DisplayName("AC2 显式 share-primary=true：借用 spring.datasource")
    void sharePrimaryBorrowsSpringDatasource() {
        String url = h2();
        runner.withPropertyValues("neargo.secret.datasource.share-primary=true", "spring.datasource.url=" + url,
                        "spring.datasource.username=sa", "neargo.secret.flyway.enabled=true")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBean("secretDataSource", HikariDataSource.class).getJdbcUrl()).isEqualTo(url);
                });
    }

    @Test
    @DisplayName("AC3 旧前缀 shop.secret.* 还在：启动失败并给出新名字")
    void legacyPrefixFails() {
        runner.withPropertyValues("neargo.secret.datasource.url=" + h2(), "shop.secret.env=SANDBOX")
                .run(ctx -> assertThat(ctx).getFailure().rootCause()
                        .hasMessageContaining("shop.secret.env").hasMessageContaining("neargo.secret.env"));
    }

    @Test
    @DisplayName("AC4 默认不迁移：空库启动失败；迁移持有者建表后，非持有者校验通过；重复迁移不重跑")
    void migrationOwnerAndVerifiers() {
        String url = h2();
        runner.withPropertyValues("neargo.secret.datasource.url=" + url, "neargo.secret.datasource.username=sa")
                .run(ctx -> assertThat(ctx).getFailure().hasMessageContaining("lacks the current sec_* schema"));
        runner.withPropertyValues("neargo.secret.datasource.url=" + url, "neargo.secret.datasource.username=sa",
                        "neargo.secret.flyway.enabled=true")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    assertThat(ctx.getBean(SecretSchema.Ready.class).applied()).isPositive();
                });
        runner.withPropertyValues("neargo.secret.datasource.url=" + url, "neargo.secret.datasource.username=sa",
                        "neargo.secret.flyway.enabled=true")
                .run(ctx -> assertThat(ctx.getBean(SecretSchema.Ready.class).applied()).isZero());
        runner.withPropertyValues("neargo.secret.datasource.url=" + url, "neargo.secret.datasource.username=sa")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed();
                    Integer history = new JdbcTemplate(ctx.getBean("secretDataSource", DataSource.class))
                            .queryForObject("SELECT COUNT(*) FROM sec_flyway_history", Integer.class);
                    assertThat(history).isPositive();
                });
    }

    @Test
    @DisplayName("AC5 配了 KMS 主密钥却没有 KmsClient 适配器：启动失败，不退回注入式")
    void kmsWithoutAdapterFails() {
        runner.withPropertyValues("neargo.secret.datasource.url=" + h2(), "neargo.secret.datasource.username=sa",
                        "neargo.secret.flyway.enabled=true", "neargo.secret.env=SANDBOX",
                        "neargo.secret.master-keys[0].alias=projects/p/keys/pay",
                        "neargo.secret.master-keys[0].namespace=PAY",
                        "neargo.secret.master-keys[0].provider=KMS",
                        "neargo.secret.master-keys[0].active=true")
                .run(ctx -> assertThat(ctx).getFailure().rootCause()
                        .hasMessageContaining("no KmsClient adapter is installed"));
    }

    @Test
    @DisplayName("AC7 宿主守卫在建池前被调用，抛异常即启动失败")
    void hostGuardRuns() {
        runner.withBean(SecretDataSourceGuard.class, () -> (property, url) -> {
                    throw new IllegalStateException(property + " points at a retired database");
                })
                .withPropertyValues("neargo.secret.datasource.url=" + h2())
                .run(ctx -> assertThat(ctx).getFailure().rootCause()
                        .hasMessageContaining("neargo.secret.datasource.url points at a retired database"));
    }

    @Configuration(proxyBeanMethods = false)
    static class HostDataSource {

        @Bean
        DataSource hostDataSource() {
            JdbcDataSource ds = new JdbcDataSource();
            ds.setURL(h2());
            return ds;
        }
    }
}

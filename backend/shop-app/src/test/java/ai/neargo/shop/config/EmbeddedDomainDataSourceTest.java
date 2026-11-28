package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.zaxxer.hikari.HikariDataSource;
import java.util.UUID;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

class EmbeddedDomainDataSourceTest {

    private final String secretUrl = preparedSecretUrl();

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(PayDataSourceConfig.class, SecretDataSourceConfig.class)
            .withBean(PropertySourcesPlaceholderConfigurer.class, PropertySourcesPlaceholderConfigurer::new)
            .withBean(MybatisPlusInterceptor.class, MybatisPlusInterceptor::new)
            .withBean(MetaObjectHandler.class, () -> mock(MetaObjectHandler.class))
            .withPropertyValues("shop.pay.datasource.url=jdbc:h2:mem:independent_pay",
                    "shop.pay.datasource.username=sa", "shop.pay.datasource.password=",
                    "shop.pay.datasource.driver-class-name=org.h2.Driver",
                    "shop.pay.flyway.enabled=false",
                    "shop.secret.datasource.url=" + secretUrl,
                    "shop.secret.datasource.username=sa", "shop.secret.datasource.password=",
                    "shop.secret.datasource.driver-class-name=org.h2.Driver",
                    "shop.secret.flyway.enabled=false");

    @Test
    void domainPoolsAndTheirMappersDoNotRequirePrimaryProperties() {
        context.run(app -> {
            assertThat(app).hasNotFailed();
            var pay = app.getBean("payDataSource", HikariDataSource.class);
            var secret = app.getBean("secretDataSource", HikariDataSource.class);
            assertThat(pay.getJdbcUrl()).isEqualTo("jdbc:h2:mem:independent_pay");
            assertThat(secret.getJdbcUrl()).isEqualTo(secretUrl);
            for (String domain : new String[] {"pay", "secret"}) {
                var pool = app.getBean(domain + "DataSource", HikariDataSource.class);
                var tx = app.getBean(domain + "TxManager", DataSourceTransactionManager.class);
                var factory = app.getBean(domain + "SqlSessionFactory", SqlSessionFactory.class);
                assertThat(tx.getDataSource()).isSameAs(pool);
                assertThat(factory.getConfiguration().getEnvironment().getDataSource()).isSameAs(pool);
            }
        });
    }

    @Test
    void rejectsLegacyDatabaseForEitherDomain() {
        for (String domain : new String[] {"pay", "secret"}) {
            context.withPropertyValues("shop." + domain + ".datasource.url=jdbc:mysql://localhost/ai_shop_ume")
                    .run(app -> {
                        assertThat(app).hasFailed();
                        assertThat(app.getStartupFailure()).hasStackTraceContaining("shop." + domain + ".datasource")
                                .hasStackTraceContaining("ai_shop_ume");
                    });
        }
    }

    @Test
    void explicitlyBoundPayMigrationDoesNotRequirePlatformFlyway() {
        context.withPropertyValues("shop.pay.datasource.url="
                        + "jdbc:h2:mem:independent_pay_migrate;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
                "shop.pay.flyway.enabled=true", "shop.pay.flyway.locations=classpath:db/pay-fixture").run(app -> {
                    assertThat(app).hasNotFailed();
                    assertThat(app.getBean(PayDataSourceConfig.PayMigrated.class).applied()).isEqualTo(1);
                });
    }

    @Test
    void rejectsDedicatedSecretSchemaWithoutDigestContract() {
        context.withPropertyValues("shop.secret.datasource.url=jdbc:h2:mem:independent_secret_incomplete")
                .run(app -> {
                    assertThat(app).hasFailed();
                    assertThat(app.getStartupFailure()).hasStackTraceContaining("embedded-secret-digest-compat.sql");
                });
    }

    private static String preparedSecretUrl() {
        var ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:independent_secret_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        ds.setUser("sa");
        SecretDataSourceConfig.migrateSecret(ds, true, "classpath:db/secret");
        return ds.getURL();
    }

    @Test
    void explicitlyBoundSecretMigrationDoesNotRequirePlatformFlyway() {
        context.withPropertyValues("shop.secret.datasource.url="
                        + "jdbc:h2:mem:independent_secret_migrate;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
                "shop.secret.flyway.enabled=true").run(app -> {
                    assertThat(app).hasNotFailed();
                    assertThat(app.getBean(SecretDataSourceConfig.SecretMigrated.class).applied()).isEqualTo(3);
                });
    }
}

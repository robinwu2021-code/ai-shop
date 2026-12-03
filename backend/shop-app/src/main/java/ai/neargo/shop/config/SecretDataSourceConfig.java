package ai.neargo.shop.config;

import ai.neargo.secret.core.DatabaseKeyVault;
import ai.neargo.secret.core.DefaultKeyRegistry;
import ai.neargo.secret.core.DefaultSecretVault;
import ai.neargo.secret.core.DigestCredentialVerifier;
import ai.neargo.secret.core.InjectedMasterKeyProvider;
import ai.neargo.secret.core.MasterKeyBook;
import ai.neargo.secret.core.MasterKeyProvider;
import ai.neargo.secret.core.SecretLifecycleService;
import ai.neargo.secret.core.SecretSettings;
import ai.neargo.secret.core.SecretStoreMappers;
import ai.neargo.secret.store.mapper.SecretMappers;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.time.Clock;
import javax.sql.DataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.flywaydb.core.Flyway;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;

/**
 * 平台级密钥模块 {@code secret} 的装配（TDD-支付服务-W5密钥模块）：独立数据源与事务管理器、独立迁移、主密钥注入。
 *
 * <h2>照原 {@code PayDataSourceConfig}（内嵌支付，2026-12-03 已删）的形状，三处相同</h2>
 * <ol>
 *   <li>通过 {@code shop.secret.datasource} 指定独立库，连接池保留非主数据源身份；</li>
 *   <li><b>独立迁移目录</b> {@code db/secret}（在 secret-store 里），历史记在 {@code sec_flyway_history}，号从 V1 起；
 *       返回 {@link SecretMigrated} 而不是 {@code Flyway} —— 容器里出现 Flyway bean 平台迁移就整体不跑
 *       （{@code ArchitectureTest#noBeanMayExposeFlyway}）；</li>
 *   <li>独立库迁移由密钥配置显式开启。共享测试库由平台准备基线。</li>
 * </ol>
 *
 * <p>工厂使用平台的 {@link MybatisPlusInterceptor}，保留乐观锁。密钥表未登记数据域过滤。
 *
 * <p>Mapper 归属：包 {@code ai.neargo.secret.store.mapper} 不在 {@code ai.neargo.shop} 之下，平台的全局扫描本来就够不着，
 * 只由这里的工厂扫描 —— 不需要再往 {@code MybatisPlusConfig} 的排除正则里加一项。
 */
@Configuration
@EnableConfigurationProperties(SecretProperties.class)
@MapperScan(basePackages = "ai.neargo.secret.store.mapper", sqlSessionFactoryRef = "secretSqlSessionFactory")
public class SecretDataSourceConfig {

    static final String SECRET_HISTORY_TABLE = "sec_flyway_history";

    /** 密钥迁移跑完的凭据。工厂依赖它，于是 Mapper 第一次查询前表一定已建好 */
    public record SecretMigrated(String historyTable, int applied) {
    }

    @Bean
    DataSource secretDataSource(
            Environment environment,
            @Value("${shop.secret.pool.max-size:4}") int maxSize,
            @Value("${shop.secret.pool.min-idle:-1}") int minIdle) {
        return EmbeddedDomainDataSource.create(environment, "secret", maxSize, minIdle);
    }

    @Bean
    PlatformTransactionManager secretTxManager(@Qualifier("secretDataSource") DataSource ds) {
        var manager = new DataSourceTransactionManager(ds);
        manager.setTransactionSynchronization(AbstractPlatformTransactionManager.SYNCHRONIZATION_ON_ACTUAL_TRANSACTION);
        return manager;
    }

    @Bean
    SecretMigrated secretFlyway(@Qualifier("secretDataSource") DataSource ds,
                                ObjectProvider<FlywayMigrationInitializer> platformFlyway,
                                Environment environment,
                                @Value("${shop.secret.flyway.locations:classpath:db/secret}") String locations) {
        boolean dedicated = EmbeddedDomainDataSource.hasDedicatedUrl(environment, "secret");
        boolean enabled = environment.getProperty("shop.secret.flyway.enabled", Boolean.class, !dedicated);
        if (dedicated && !enabled) {
            requireSharedSecretSchema(ds);
        }
        if (dedicated || platformFlyway.getIfAvailable() != null) {
            return migrateSecret(ds, enabled, locations);
        }
        return new SecretMigrated(SECRET_HISTORY_TABLE, 0);
    }

    private static void requireSharedSecretSchema(DataSource ds) {
        try {
            new JdbcTemplate(ds).queryForList("""
                    SELECT material_digest, credential_key, label, scope FROM sec_key_version WHERE 1 = 0
                    """);
        } catch (BadSqlGrammarException missingContract) {
            throw new IllegalStateException("The dedicated secret database lacks the Shop digest contract. "
                    + "Run scripts/sql/embedded-secret-preflight.sql and apply embedded-secret-digest-compat.sql "
                    + "to the existing shared schema before starting Shop.", missingContract);
        }
    }

    static SecretMigrated migrateSecret(DataSource ds, boolean enabled, String locations) {
        if (!enabled) {
            return new SecretMigrated(SECRET_HISTORY_TABLE, 0);
        }
        Flyway flyway = Flyway.configure()
                .dataSource(ds)
                .locations(locations.split(","))
                .table(SECRET_HISTORY_TABLE)
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .load();
        return new SecretMigrated(SECRET_HISTORY_TABLE, flyway.migrate().migrationsExecuted);
    }

    /** 与 {@code paySqlSessionFactory} 同一套理由：填充器必须装、GlobalConfig 必须新建（见那边的注释） */
    @Bean
    SqlSessionFactory secretSqlSessionFactory(@Qualifier("secretDataSource") DataSource ds,
                                              MybatisPlusInterceptor interceptor,
                                              MetaObjectHandler metaObjectHandler,
                                              SecretMigrated secretMigrated) throws Exception {
        MybatisSqlSessionFactoryBean bean = new MybatisSqlSessionFactoryBean();
        bean.setDataSource(ds);
        bean.setPlugins(interceptor);
        GlobalConfig global = new GlobalConfig();
        global.setDbConfig(new GlobalConfig.DbConfig());
        global.setMetaObjectHandler(metaObjectHandler);
        bean.setGlobalConfig(global);
        return bean.getObject();
    }

    @Bean
    SecretSettings secretSettings(SecretProperties props) {
        return new SecretSettings(props.env(), Clock.systemUTC());
    }

    @Bean
    MasterKeyProvider secretMasterKeyProvider(SecretProperties props) {
        return new InjectedMasterKeyProvider(props.masterKeys().stream()
                .map(k -> new InjectedMasterKeyProvider.Entry(k.alias(), k.namespace(), k.material(), k.active()))
                .toList());
    }

    @Bean
    SecretStoreMappers secretStoreMappers(SecretMappers.MasterKeyMapper masterKeys,
                                          SecretMappers.SecretBlobMapper blobs,
                                          SecretMappers.KeyPolicyMapper policies,
                                          SecretMappers.KeyMapper keys,
                                          SecretMappers.KeyVersionMapper versions,
                                          SecretMappers.KeyEventMapper events,
                                          SecretMappers.AccessLogMapper accessLogs) {
        return new SecretStoreMappers(masterKeys, blobs, policies, keys, versions, events, accessLogs);
    }

    @Bean
    MasterKeyBook secretMasterKeyBook(SecretStoreMappers db, MasterKeyProvider provider, SecretSettings settings) {
        return new MasterKeyBook(db.masterKeys(), provider, settings);
    }

    @Bean
    DefaultSecretVault secretVault(SecretStoreMappers db, MasterKeyBook book, MasterKeyProvider provider,
                                   SecretSettings settings,
                                   @Qualifier("secretTxManager") PlatformTransactionManager tx) {
        return new DefaultSecretVault(db, book, provider, settings, tx);
    }

    @Bean
    DefaultKeyRegistry secretKeyRegistry(SecretStoreMappers db, DefaultSecretVault vault, SecretSettings settings,
                                         @Qualifier("secretTxManager") PlatformTransactionManager tx) {
        return new DefaultKeyRegistry(db, vault, settings, tx);
    }

    /** 密钥运算入口：本片只有基于数据库的两档（L2 注入主密钥 / L3 KMS 主密钥），其余档落地时换成按档路由 */
    @Bean
    DatabaseKeyVault secretKeyVault(SecretStoreMappers db, DefaultKeyRegistry registry, SecretSettings settings) {
        return new DatabaseKeyVault(db, registry, settings);
    }

    /** API Key 类凭据（运营接口密钥）：只存摘要的 DIGEST 档，不需要主密钥（TDD-基础能力库对齐 §2.2「1h 开放应用」） */
    @Bean
    DigestCredentialVerifier secretCredentialVerifier(SecretStoreMappers db, SecretSettings settings,
                                                      @Qualifier("secretTxManager") PlatformTransactionManager tx) {
        return new DigestCredentialVerifier(db, settings, tx);
    }

    @Bean
    SecretLifecycleService secretLifecycleService(SecretStoreMappers db, MasterKeyBook book,
                                                  MasterKeyProvider provider, DefaultSecretVault vault,
                                                  SecretSettings settings,
                                                  @Qualifier("secretTxManager") PlatformTransactionManager tx) {
        return new SecretLifecycleService(db, book, provider, vault, settings, tx);
    }

    /**
     * 启动时把注入的主密钥对进 {@code sec_master_key}（新名字登记、active 那把升为 ACTIVE、原 ACTIVE 降为只解密）。
     * 依赖迁移：表建好之后、全部单例就绪时做一次。没有注入主密钥的进程什么都不做。
     */
    @Bean
    SmartInitializingSingleton secretMasterKeySync(MasterKeyBook book, SecretMigrated secretMigrated) {
        return book::sync;
    }
}

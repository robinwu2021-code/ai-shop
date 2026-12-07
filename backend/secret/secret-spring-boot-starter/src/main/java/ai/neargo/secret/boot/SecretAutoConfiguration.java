package ai.neargo.secret.boot;

import ai.neargo.secret.core.DatabaseKeyVault;
import ai.neargo.secret.core.DefaultKeyRegistry;
import ai.neargo.secret.core.DefaultSecretVault;
import ai.neargo.secret.core.DigestCredentialVerifier;
import ai.neargo.secret.core.InjectedMasterKeyProviderFactory;
import ai.neargo.secret.core.KmsClient;
import ai.neargo.secret.core.KmsClients;
import ai.neargo.secret.core.KmsMasterKeyProviderFactory;
import ai.neargo.secret.core.MasterKeyBook;
import ai.neargo.secret.core.MasterKeyEntry;
import ai.neargo.secret.core.MasterKeyProvider;
import ai.neargo.secret.core.MasterKeyProviders;
import ai.neargo.secret.core.SecretLifecycleService;
import ai.neargo.secret.core.SecretSettings;
import ai.neargo.secret.core.SecretStoreMappers;
import ai.neargo.secret.store.mapper.SecretMappers;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;

/**
 * 平台级密钥模块的装配（ADR-069、TDD-密钥库共享装配与主密钥切换）：各服务只依赖本 starter 并配 {@code neargo.secret.*}，
 * 不再各写一份。收拢自 ai-shop {@code SecretDataSourceConfig}、inventory {@code InventorySecretConfig}
 * 与 near-pay 删除前的 {@code SecretModuleConfiguration}。
 *
 * <ul>
 *   <li><b>独立数据源</b>：连接池、事务管理器、MyBatis 工厂都标 {@code defaultCandidate = false} —— 宿主按类型注入的地方
 *       （未写名字的事务、自动装配的 {@code SqlSessionTemplate}）不会撞上这第二个候选；要用就写名字。</li>
 *   <li><b>工厂不借宿主的拦截器</b>：只装乐观锁，宿主的数据域过滤、多租户与它无关。审计列填充沿用宿主唯一的
 *       {@link MetaObjectHandler}（ai-shop 记登录人），没有就用 {@link SecretAuditFill}。</li>
 *   <li><b>主密钥按配置切换</b>：每条 {@code master-keys[n].provider} 选 ENV / KMS，混配时按别名组合；
 *       配了 KMS 却没有 {@link KmsClient} 适配器即启动失败。</li>
 * </ul>
 *
 * <p>排在数据源与 MyBatis-Plus 自动配置之后：它们的「缺了才建」判断先做，不受这里的第二个数据源与工厂影响。
 */
@AutoConfiguration(afterName = {
        "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
        "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration"})
@EnableConfigurationProperties(SecretProperties.class)
@MapperScan(basePackages = "ai.neargo.secret.store.mapper", sqlSessionFactoryRef = "secretSqlSessionFactory")
public class SecretAutoConfiguration {

    @Bean(defaultCandidate = false)
    DataSource secretDataSource(SecretProperties props, Environment environment,
                                ObjectProvider<SecretDataSourceGuard> guards) {
        return SecretDataSources.create(props, environment, guards.orderedStream().toList());
    }

    @Bean(defaultCandidate = false)
    PlatformTransactionManager secretTxManager(@Qualifier("secretDataSource") DataSource ds) {
        var manager = new DataSourceTransactionManager(ds);
        manager.setTransactionSynchronization(AbstractPlatformTransactionManager.SYNCHRONIZATION_ON_ACTUAL_TRANSACTION);
        return manager;
    }

    /** 排在宿主的数据库初始化（建表脚本、迁移）之后：借用主库的测试与本机，表可能由宿主的脚本建 */
    @Bean
    @DependsOnDatabaseInitialization
    SecretSchema.Ready secretSchemaReady(@Qualifier("secretDataSource") DataSource ds, SecretProperties props) {
        return SecretSchema.migrateOrVerify(ds, props.flyway().enabled(), props.flyway().locations());
    }

    /** GlobalConfig 必须新建：共享的默认实例上挂填充器会串到宿主的工厂 */
    @Bean(defaultCandidate = false)
    SqlSessionFactory secretSqlSessionFactory(@Qualifier("secretDataSource") DataSource ds,
                                              ObjectProvider<MetaObjectHandler> hostFill,
                                              SecretSchema.Ready schema) throws Exception {
        MybatisSqlSessionFactoryBean bean = new MybatisSqlSessionFactoryBean();
        bean.setDataSource(ds);
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        bean.setPlugins(interceptor);
        GlobalConfig global = new GlobalConfig();
        global.setDbConfig(new GlobalConfig.DbConfig());
        global.setMetaObjectHandler(hostFill.getIfUnique(SecretAuditFill::new));
        bean.setGlobalConfig(global);
        return bean.getObject();
    }

    @Bean
    SecretSettings secretSettings(SecretProperties props) {
        return new SecretSettings(props.env(), Clock.systemUTC());
    }

    @Bean
    MasterKeyProvider secretMasterKeyProvider(SecretProperties props, ObjectProvider<KmsClient> kmsClients) {
        var providers = new MasterKeyProviders(List.of(
                new InjectedMasterKeyProviderFactory(),
                new KmsMasterKeyProviderFactory(() -> KmsClients.select(props.kms().vendor(),
                        kmsClients.orderedStream().toList()))));
        String env = props.env() == null ? "" : props.env();
        List<MasterKeyEntry> entries = props.masterKeyEntries();
        providers.validate(Map.of(env, entries));
        return providers.create(env, entries);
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

    /** 密钥运算入口：基于数据库的两档（L2 注入主密钥 / L3 KMS 主密钥） */
    @Bean
    DatabaseKeyVault secretKeyVault(SecretStoreMappers db, DefaultKeyRegistry registry, SecretSettings settings) {
        return new DatabaseKeyVault(db, registry, settings);
    }

    /** API Key 类凭据：只存摘要的 DIGEST 档，不需要主密钥 */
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
     * 启动时把本进程的主密钥对进 {@code sec_master_key}（新名字登记、active 那把升为 ACTIVE、原 ACTIVE 降为只解密）。
     * 依赖迁移或校验：表在之后、全部单例就绪时做一次。没有主密钥的进程什么都不做。
     */
    @Bean
    SmartInitializingSingleton secretMasterKeySync(MasterKeyBook book, SecretSchema.Ready schema) {
        return book::sync;
    }
}

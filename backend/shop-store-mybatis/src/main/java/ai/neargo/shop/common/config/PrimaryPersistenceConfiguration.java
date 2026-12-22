package ai.neargo.shop.common.config;

import ai.neargo.common.data.scope.DataScopeHandler;
import ai.neargo.common.data.scope.DataScopeRegistrar;
import ai.neargo.common.data.scope.DataScopeTableRegistry;
import com.baomidou.mybatisplus.autoconfigure.MybatisPlusProperties;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.core.incrementer.IdentifierGenerator;
import com.baomidou.mybatisplus.core.injector.ISqlInjector;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.DataPermissionInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.util.List;
import java.util.Properties;
import javax.sql.DataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.mapping.VendorDatabaseIdProvider;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;

/**
 * 平台与独立业务进程复用的主库装配。
 * 原 bean 名、主库标识、属性、填充器及数据域→分页→乐观锁次序保持一致；不扫描业务 Mapper。
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MybatisPlusProperties.class)
public class PrimaryPersistenceConfiguration {


    @Bean
    PlatformWritePrerequisites platformWritePrerequisites(
            Environment environment, @Qualifier(ModuleDataSources.COMMON_DATA_SOURCE) ObjectProvider<DataSource> common) {
        boolean split = environment.getProperty(
                "shop.outbox.sources.platform.same-instance-common", Boolean.class, false)
                && "unified".equalsIgnoreCase(environment.getProperty("shop.outbox.sources.platform.mode"));
        return split ? new PlatformWritePrerequisites(common.getObject()) : new PlatformWritePrerequisites();
    }

    @Bean
    @Primary
    @ConfigurationProperties("spring.datasource")
    DataSourceProperties dataSourceProperties() {
        return new DataSourceProperties();
    }

    @Bean
    @Primary
    DataSource dataSource(DataSourceProperties properties, org.springframework.core.env.Environment environment) {
        var primary = properties.initializeDataSourceBuilder().build();
        /*
         * 这个池是手工建的，Spring Boot 不会替它绑 spring.datasource.hikari.*。不绑的后果：
         * 池大小只能是 Hikari 的默认值（最多 10、空闲也保持 10），一个实例一启动就把 10 个连接占满，
         * 而运维在环境里写的 SPRING_DATASOURCE_HIKARI_* 静悄悄地不生效。没配时行为与原来一样。
         */
        if (primary instanceof com.zaxxer.hikari.HikariDataSource hikari) {
            org.springframework.boot.context.properties.bind.Binder.get(environment).bind("spring.datasource.hikari",
                    org.springframework.boot.context.properties.bind.Bindable.ofInstance(hikari));
        }
        // Same primary database/configuration, independent bounded capacity. Lazy until fresh auth runs.
        var fresh = properties.initializeDataSourceBuilder().type(com.zaxxer.hikari.HikariDataSource.class).build();
        fresh.setPoolName("account-fresh-primary");
        fresh.setMaximumPoolSize(2);
        fresh.setMinimumIdle(0);
        fresh.setConnectionTimeout(500);
        fresh.setReadOnly(true);
        return new ai.neargo.shop.auth.store.FreshAccountReadDataSource(primary, fresh);
    }

    @Bean
    @Primary
    SqlSessionFactory sqlSessionFactory(@Qualifier("dataSource") DataSource dataSource, MybatisPlusProperties properties,
                                        MybatisPlusInterceptor interceptor,
                                        ObjectProvider<MetaObjectHandler> metaObjectHandler,
                                        ObjectProvider<ISqlInjector> sqlInjector,
                                        ObjectProvider<IdentifierGenerator> identifierGenerator)
            throws Exception {
        GlobalConfig globalConfig = properties.getGlobalConfig();
        return buildSqlSessionFactory(dataSource, properties, globalConfig, interceptor,
                metaObjectHandler, sqlInjector, identifierGenerator);
    }

    /**
     * 主库工厂与模块数据源工厂共用的同一段装配（{@link ModuleDataSourceRegistrar}）。
     *
     * <p>抽出来是为了让第二个库不可能漏东西：拦截器、填充器、方言、驼峰都只在这里写一次。
     * 模块工厂传进来的 {@code globalConfig} 必须是自己的实例 —— 它记着所属的工厂，共用会互相顶掉。
     */
    static SqlSessionFactory buildSqlSessionFactory(DataSource dataSource, MybatisPlusProperties properties,
                                                    GlobalConfig globalConfig, MybatisPlusInterceptor interceptor,
                                                    ObjectProvider<MetaObjectHandler> metaObjectHandler,
                                                    ObjectProvider<ISqlInjector> sqlInjector,
                                                    ObjectProvider<IdentifierGenerator> identifierGenerator)
            throws Exception {
        MybatisSqlSessionFactoryBean bean = new MybatisSqlSessionFactoryBean();
        bean.setDataSource(dataSource);
        // Only actual H2 fixtures omit native lock-order optimizer hints.
        var dialects = new Properties();
        dialects.setProperty("MySQL", "MySQL");
        dialects.setProperty("MariaDB", "MySQL");
        dialects.setProperty("H2", "H2");
        var databaseIds = new VendorDatabaseIdProvider();
        databaseIds.setProperties(dialects);
        bean.setDatabaseIdProvider(databaseIds);
        bean.setPlugins(interceptor);

        MybatisConfiguration configuration = new MybatisConfiguration();
        if (properties.getConfiguration() != null) {
            properties.getConfiguration().applyTo(configuration);
        }
        bean.setConfiguration(configuration);
        /*
         * ⚠️ **自动配置会往 GlobalConfig 里塞三个可选 Bean，手写工厂必须一并塞**。
         *
         * 最要命的是 MetaObjectHandler（AuditMetaObjectHandler）：它负责填
         * createdAt / createdBy / updatedAt。漏了它，MyBatis-Plus 会把 null 显式写进
         * INSERT，顶掉 DDL 上的 DEFAULT CURRENT_TIMESTAMP —— 报的是
         * 「created_at 不能为空」，而排查方向会指向建表脚本。
         *
         * 另两个（SQL 注入器、主键生成器）当前没有自定义实现，
         * 但仍然按 ObjectProvider 取：将来谁加了一个，不必回头改这里。
         */
        metaObjectHandler.ifAvailable(globalConfig::setMetaObjectHandler);
        sqlInjector.ifAvailable(globalConfig::setSqlInjector);
        identifierGenerator.ifAvailable(globalConfig::setIdentifierGenerator);
        bean.setGlobalConfig(globalConfig);
        if (properties.resolveMapperLocations().length > 0) {
            bean.setMapperLocations(properties.resolveMapperLocations());
        }
        return bean.getObject();
    }

    @Bean
    @Primary
    SqlSessionTemplate sqlSessionTemplate(SqlSessionFactory sqlSessionFactory) {
        return new SqlSessionTemplate(sqlSessionFactory);
    }

    /**
     * 平台的事务管理器。
     *
     * <p>这一个最容易漏：进销存的 {@code invTransactionManager} 也是
     * {@code PlatformTransactionManager}，于是
     * {@code DataSourceTransactionManagerAutoConfiguration} 同样退让 ——
     * 而 {@code @Transactional} 不写 {@code transactionManager} 时按类型找，
     * 两个候选没有 {@code @Primary} 就直接启动失败或选错库。
     */
    @Bean
    @Primary
    PlatformTransactionManager transactionManager(@Qualifier("dataSource") DataSource dataSource) {
        var manager = new DataSourceTransactionManager(dataSource);
        manager.setTransactionSynchronization(
                AbstractPlatformTransactionManager.SYNCHRONIZATION_ON_ACTUAL_TRANSACTION);
        return manager;
    }


    @Bean
    DataScopeTableRegistry dataScopeTableRegistry(List<DataScopeRegistrar> registrars) {
        DataScopeTableRegistry registry = new DataScopeTableRegistry();
        registrars.forEach(r -> r.register(registry));
        return registry;
    }

    @Bean
    DataScopeHandler dataScopeHandler(DataScopeTableRegistry registry) {
        return new DataScopeHandler(registry);
    }

    @Bean
    MybatisPlusInterceptor mybatisPlusInterceptor(DataScopeHandler dataScopeHandler,
            @Qualifier("bookingReadTablesInterceptor") ObjectProvider<InnerInterceptor> bookingReads,
            @Qualifier("roleMemberTableInterceptor") ObjectProvider<InnerInterceptor> roleMemberTable,
            @Qualifier("bannedWordTableInterceptor") ObjectProvider<InnerInterceptor> bannedWordTable) {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new DataPermissionInterceptor(dataScopeHandler));
        bookingReads.ifAvailable(interceptor::addInnerInterceptor);
        // 运营角色表按库选（TDD-运营角色表名可配）：只在配了 shop.perm.role-member-table 时存在
        roleMemberTable.ifAvailable(interceptor::addInnerInterceptor);
        bannedWordTable.ifAvailable(interceptor::addInnerInterceptor);
        // 只在现场没建可选表时改写（TDD-订单售后与收款商户读对库 §1.2）
        interceptor.addInnerInterceptor(new AbsentTables());
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor());
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
        return interceptor;
    }
}

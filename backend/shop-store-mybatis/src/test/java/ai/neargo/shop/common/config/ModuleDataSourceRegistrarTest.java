package ai.neargo.shop.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.AuditMetaObjectHandler;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class ModuleDataSourceRegistrarTest {

    @Configuration(proxyBeanMethods = false)
    @Import(ModuleDataSourceRegistrar.class)
    static class Modules {
    }

    private static final String[] SERVICE = {
        "shop.datasources.service.url=jdbc:h2:mem:module_service;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "shop.datasources.service.username=sa", "shop.datasources.service.password=",
        "shop.datasources.service.driver-class-name=org.h2.Driver"};

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PrimaryPersistenceConfiguration.class, Modules.class)
            .withBean(MetaObjectHandler.class, AuditMetaObjectHandler::new)
            .withPropertyValues("spring.datasource.driver-class-name=org.h2.Driver",
                    "spring.datasource.url=jdbc:h2:mem:module_primary;MODE=MySQL;DB_CLOSE_DELAY=-1",
                    "spring.datasource.username=sa", "spring.datasource.password=",
                    "mybatis-plus.configuration.map-underscore-to-camel-case=true",
                    "mybatis-plus.global-config.db-config.logic-delete-field=deleted");

    @Test
    void unbound_module_handles_alias_primary() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            for (String module : ModuleDataSources.MODULES) {
                String[] target = ModuleDataSources.unboundTarget(module);
                // 句柄是别名：指向谁由模块决定，这里先核对别名本身
                assertThat(context.getBeanFactory().getAliases(target[0])).contains(ModuleDataSources.dataSource(module));
                assertThat(context.getBeanFactory().getAliases(target[1]))
                        .contains(ModuleDataSources.sqlSessionFactory(module));
                assertThat(context.getBeanFactory().getAliases(target[2])).contains(ModuleDataSources.txManager(module));
                if (!context.containsBean(target[0])) {
                    continue;   // 支付域的那一组由宿主装配，这个最小上下文里没有
                }
                assertThat(context.getBean(ModuleDataSources.dataSource(module))).isSameAs(context.getBean(target[0]));
                assertThat(context.getBean(ModuleDataSources.sqlSessionFactory(module)))
                        .isSameAs(context.getBean(target[1]));
                assertThat(context.getBean(ModuleDataSources.txManager(module))).isSameAs(context.getBean(target[2]));
            }
            // 从支付域分出来的模块没绑定时落在支付域的事务里，不是主库
            assertThat(ModuleDataSources.unboundTarget(ModuleDataSources.PAY_MERCHANT))
                    .containsExactly("payDataSource", "paySqlSessionFactory", "payTxManager");
            assertThat(ModuleDataSources.unboundTarget(ModuleDataSources.PLATFORM))
                    .containsExactly("dataSource", "sqlSessionFactory", "transactionManager");
            // 不配时不多出任何数据源或事务管理器
            assertThat(context.getBeansOfType(DataSource.class)).hasSize(1);
            assertThat(context.getBeansOfType(PlatformTransactionManager.class)).hasSize(1);
        });
    }

    @Test
    void bound_module_reads_and_writes_its_own_database() {
        runner.withPropertyValues(SERVICE).withPropertyValues("shop.modules.invoice.datasource=service")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    DataSource own = context.getBean(ModuleDataSources.INVOICE_DATA_SOURCE, DataSource.class);
                    assertThat(own).isInstanceOf(HikariDataSource.class).isNotSameAs(context.getBean("dataSource"));
                    assertThat(((HikariDataSource) own).getPoolName()).isEqualTo("service-pool");
                    SqlSessionFactory factory = context.getBean(ModuleDataSources.INVOICE_SQL_SESSION_FACTORY,
                            SqlSessionFactory.class);
                    assertThat(factory.getConfiguration().getEnvironment().getDataSource()).isSameAs(own);
                    assertThat(context.getBean(ModuleDataSources.INVOICE_TX_MANAGER, DataSourceTransactionManager.class)
                            .getDataSource()).isSameAs(own);

                    new JdbcTemplate(own).execute("CREATE TABLE probe_own (id INT PRIMARY KEY)");
                    try (var session = factory.openSession(true); var statement = session.getConnection()
                            .createStatement()) {
                        statement.executeUpdate("INSERT INTO probe_own VALUES (1)");
                    }
                    assertThat(new JdbcTemplate(own).queryForObject("SELECT COUNT(*) FROM probe_own", Integer.class))
                            .isEqualTo(1);
                    assertThat(new JdbcTemplate(context.getBean("dataSource", DataSource.class)).queryForObject(
                            "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = 'PROBE_OWN'",
                            Integer.class)).isZero();
                    // 没绑定的模块仍是主库；按类型注入拿到的也仍是主库
                    assertThat(context.getBean(ModuleDataSources.PRINT_TX_MANAGER))
                            .isSameAs(context.getBean("transactionManager"));
                    assertThat(context.getBean(SqlSessionFactory.class)).isSameAs(context.getBean("sqlSessionFactory"));
                    assertThat(context.getBean(PlatformTransactionManager.class))
                            .isSameAs(context.getBean("transactionManager"));
                });
    }

    @Test
    void modules_on_same_name_share_transaction() {
        runner.withPropertyValues(SERVICE).withPropertyValues("shop.modules.invoice.datasource=service",
                "shop.modules.print.datasource=service").run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(ModuleDataSources.INVOICE_TX_MANAGER))
                            .isSameAs(context.getBean(ModuleDataSources.PRINT_TX_MANAGER));
                    JdbcTemplate invoice = new JdbcTemplate(
                            context.getBean(ModuleDataSources.INVOICE_DATA_SOURCE, DataSource.class));
                    JdbcTemplate print = new JdbcTemplate(
                            context.getBean(ModuleDataSources.PRINT_DATA_SOURCE, DataSource.class));
                    JdbcTemplate primary = new JdbcTemplate(context.getBean("dataSource", DataSource.class));
                    invoice.execute("CREATE TABLE probe_shared (id INT PRIMARY KEY)");
                    primary.execute("CREATE TABLE probe_primary (id INT PRIMARY KEY)");
                    var tx = new TransactionTemplate(
                            context.getBean(ModuleDataSources.INVOICE_TX_MANAGER, PlatformTransactionManager.class));

                    assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                        invoice.update("INSERT INTO probe_shared VALUES (1)");
                        print.update("INSERT INTO probe_shared VALUES (2)");
                        primary.update("INSERT INTO probe_primary VALUES (1)");
                        throw new IllegalStateException("rollback");
                    })).hasMessage("rollback");

                    // 同名数据源上的两个模块一起回滚；主库不在这个事务里，那一行留下了
                    assertThat(invoice.queryForObject("SELECT COUNT(*) FROM probe_shared", Integer.class)).isZero();
                    assertThat(primary.queryForObject("SELECT COUNT(*) FROM probe_primary", Integer.class))
                            .isEqualTo(1);
                });
    }

    @Test
    void bound_factory_keeps_interceptors_and_fill() {
        runner.withPropertyValues(SERVICE).withPropertyValues("shop.modules.invoice.datasource=service")
                .run(context -> {
                    SqlSessionFactory own = context.getBean(ModuleDataSources.INVOICE_SQL_SESSION_FACTORY,
                            SqlSessionFactory.class);
                    SqlSessionFactory primary = context.getBean("sqlSessionFactory", SqlSessionFactory.class);
                    assertThat(own.getConfiguration().getInterceptors())
                            .containsExactly(context.getBean(MybatisPlusInterceptor.class));
                    assertThat(own.getConfiguration().isMapUnderscoreToCamelCase()).isTrue();
                    assertThat(own.getConfiguration().getDatabaseId()).isEqualTo("H2");
                    GlobalConfig global = GlobalConfigUtils.getGlobalConfig(own.getConfiguration());
                    assertThat(global).isNotSameAs(GlobalConfigUtils.getGlobalConfig(primary.getConfiguration()));
                    assertThat(global.getMetaObjectHandler()).isSameAs(context.getBean(MetaObjectHandler.class));
                    assertThat(global.getDbConfig().getLogicDeleteField()).isEqualTo("deleted");
                });
    }

    @Test
    void binding_to_undefined_source_fails_startup() {
        runner.withPropertyValues("shop.modules.invoice.datasource=service").run(context ->
                assertThat(context).hasFailed().getFailure()
                        .hasMessageContaining("shop.datasources.service.url"));
        runner.withPropertyValues("shop.datasources.service.username=sa").run(context ->
                assertThat(context).hasFailed().getFailure()
                        .hasMessageContaining("shop.datasources.service.url"));
    }

    // TDD-n_base单句柄 AC1：只绑公共，平台跟随（不回落主库）；反过来也一样
    @Test
    void platform_and_common_share_one_handle_when_only_one_is_bound() {
        for (String bound : new String[] {"shop.modules.common.datasource=service", "shop.modules.platform.datasource=service"}) {
            runner.withPropertyValues(SERVICE).withPropertyValues(bound).run(context -> {
                assertThat(context).hasNotFailed();
                Object own = context.getBean("serviceDataSource");
                assertThat(context.getBean(ModuleDataSources.PLATFORM_DATA_SOURCE)).isSameAs(own);
                assertThat(context.getBean(ModuleDataSources.COMMON_DATA_SOURCE)).isSameAs(own);
                assertThat(context.getBean(ModuleDataSources.PLATFORM_TX_MANAGER))
                        .isSameAs(context.getBean(ModuleDataSources.COMMON_TX_MANAGER))
                        .isNotSameAs(context.getBean("transactionManager"));
                assertThat(context.getBean(ModuleDataSources.PLATFORM_SQL_SESSION_FACTORY))
                        .isSameAs(context.getBean(ModuleDataSources.COMMON_SQL_SESSION_FACTORY));
            });
        }
    }

    // AC2：两个绑到不同名字 → 拒绝启动
    @Test
    void platform_and_common_bound_to_different_sources_fail_fast() {
        runner.withPropertyValues(SERVICE).withPropertyValues(
                        "shop.datasources.other.url=jdbc:h2:mem:module_other;MODE=MySQL;DB_CLOSE_DELAY=-1",
                        "shop.datasources.other.username=sa", "shop.datasources.other.driver-class-name=org.h2.Driver",
                        "shop.modules.platform.datasource=service", "shop.modules.common.datasource=other")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .hasMessageContaining("shop.modules.platform.datasource=service")
                        .hasMessageContaining("只能绑到同一个数据源名"));
    }

    // AC2 的另一面：两个都写、写的同一个名字，正常
    @Test
    void platform_and_common_bound_to_the_same_source_start() {
        runner.withPropertyValues(SERVICE).withPropertyValues(
                        "shop.modules.platform.datasource=service", "shop.modules.common.datasource=service")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(ModuleDataSources.COMMON_DATA_SOURCE))
                            .isSameAs(context.getBean(ModuleDataSources.PLATFORM_DATA_SOURCE));
                });
    }

    // AC3：都不绑，两个都是主库（与改动前一致）
    @Test
    void unbound_platform_and_common_stay_on_primary() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(ModuleDataSources.PLATFORM_DATA_SOURCE)).isSameAs(context.getBean("dataSource"));
            assertThat(context.getBean(ModuleDataSources.COMMON_DATA_SOURCE)).isSameAs(context.getBean("dataSource"));
        });
    }
}

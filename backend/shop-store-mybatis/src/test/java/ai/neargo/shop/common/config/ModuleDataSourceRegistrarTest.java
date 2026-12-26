package ai.neargo.shop.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.numbering.DocumentNumberGenerator;
import ai.neargo.shop.numbering.DocumentOwner;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.ReservedDocumentNumber;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.numbering.store.JdbcDocumentNumberRepository;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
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
                    "mybatis-plus.global-config.db-config.logic-delete-field=deleted",
                    // 会员营销必须显式绑定（主应用不连支付库）；放在主库同一位置，沿用主库那组句柄
                    "shop.datasources.member.url=jdbc:h2:mem:module_primary;MODE=MySQL;DB_CLOSE_DELAY=-1",
                    "shop.datasources.member.username=sa", "shop.datasources.member.password=",
                    "shop.datasources.member.driver-class-name=org.h2.Driver",
                    "shop.modules.member-marketing.datasource=member");

    @Test
    void unbound_member_marketing_fails_startup_and_pay_merchant_is_not_registered() {
        runner.withPropertyValues("shop.modules.member-marketing.datasource=").run(context ->
                assertThat(context).hasFailed().getFailure()
                        .hasMessageContaining("shop.modules.member-marketing.datasource 必须显式绑定"));
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.containsBean(ModuleDataSources.dataSource(ModuleDataSources.PAY_MERCHANT))).isFalse();
        });
    }

    @Mapper
    interface PageProbeMapper {
        @Select("SELECT id FROM page_probe ORDER BY id")
        IPage<Long> rows(IPage<Long> page);
    }

    /** 调用方传负的条数：MyBatis-Plus 原本会跳过分页、整张表查出来 */
    @Test
    void negative_page_size_never_returns_the_whole_table_on_any_source() {
        runner.withPropertyValues(SERVICE).run(context -> {
            for (String name : new String[] {"dataSource", ModuleDataSources.dataSource("service")}) {
                var jdbc = new JdbcTemplate(context.getBean(name, DataSource.class));
                jdbc.execute("CREATE TABLE IF NOT EXISTS page_probe (id BIGINT PRIMARY KEY)");
                jdbc.execute("DELETE FROM page_probe");
                jdbc.execute("INSERT INTO page_probe VALUES (1), (2), (3)");
            }
            for (String name : new String[] {"sqlSessionFactory", ModuleDataSources.sqlSessionFactory("service")}) {
                SqlSessionFactory factory = context.getBean(name, SqlSessionFactory.class);
                factory.getConfiguration().addMapper(PageProbeMapper.class);
                try (var session = factory.openSession()) {
                    var mapper = session.getMapper(PageProbeMapper.class);
                    var negative = mapper.rows(new Page<>(1, -1));
                    assertThat(negative.getRecords()).as(name).containsExactly(1L);
                    assertThat(negative.getTotal()).as(name).isEqualTo(3);
                    assertThat(mapper.rows(new Page<>(2, 2)).getRecords()).as(name).containsExactly(3L);
                }
            }
        });
    }

    @Test
    void unbound_module_handles_alias_primary() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            for (String module : ModuleDataSources.MODULES) {
                String[] target = ModuleDataSources.unboundTarget(module);
                if (target == null) {
                    continue;   // 会员营销、支付商户没有回落（主应用不连支付库），见下方专门的用例
                }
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
            // 从支付域分出来的模块没有回落：主应用不连支付库（2026-12-03）
            assertThat(ModuleDataSources.unboundTarget(ModuleDataSources.PAY_MERCHANT)).isNull();
            assertThat(ModuleDataSources.unboundTarget(ModuleDataSources.MEMBER_MARKETING)).isNull();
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

    // TDD-同库数据源沿用主库 AC1：具名数据源与主库同库同账号 → 不另开池，平台/公共的句柄就是主库那一组；
    // 发号登记（绑主库）在平台事务里能通过「须加入业务事务」的检查（81 12-03 建单 10500 的复现）
    @Test
    void source_on_the_primary_database_reuses_the_primary_handles() {
        runner.withPropertyValues(
                        "shop.datasources.base.url=jdbc:h2:mem:module_primary;MODE=MySQL;DB_CLOSE_DELAY=-1",
                        "shop.datasources.base.username=sa", "shop.datasources.base.driver-class-name=org.h2.Driver",
                        "shop.modules.common.datasource=base")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBeansOfType(DataSource.class)).hasSize(1);
                    assertThat(context.getBean("baseDataSource")).isSameAs(context.getBean("dataSource"));
                    assertThat(context.getBean(ModuleDataSources.PLATFORM_TX_MANAGER))
                            .isSameAs(context.getBean("transactionManager"));
                    assertThat(context.getBean(ModuleDataSources.COMMON_SQL_SESSION_FACTORY))
                            .isSameAs(context.getBean("sqlSessionFactory"));

                    var numbers = new DocumentNumberCoordinator(new JdbcDocumentNumberRepository(DocumentOwner.PAY,
                            context.getBean("transactionManager", DataSourceTransactionManager.class)),
                            NO_GENERATOR, context.getBean("transactionManager", PlatformTransactionManager.class));
                    var platform = new TransactionTemplate(
                            context.getBean(ModuleDataSources.PLATFORM_TX_MANAGER, PlatformTransactionManager.class));
                    // 过了事务检查，才会走到「没有预留号」—— 说明登记会加入平台事务
                    assertThatThrownBy(() -> platform.executeWithoutResult(
                                    status -> numbers.takeReserved(DocumentType.SV_RECHARGE)))
                            .hasMessageContaining("Missing pre-transaction document reservation");
                });
    }

    // 反面（81 现状）：同一个库但另开了池，主库不在事务里，发号登记拒绝 —— 这就是要避免的形态
    @Test
    void separate_pool_does_not_satisfy_the_primary_bound_numbering() {
        runner.withPropertyValues(SERVICE).withPropertyValues("shop.modules.common.datasource=service")
                .run(context -> {
                    var numbers = new DocumentNumberCoordinator(new JdbcDocumentNumberRepository(DocumentOwner.PAY,
                            context.getBean("transactionManager", DataSourceTransactionManager.class)),
                            NO_GENERATOR, context.getBean("transactionManager", PlatformTransactionManager.class));
                    var platform = new TransactionTemplate(
                            context.getBean(ModuleDataSources.PLATFORM_TX_MANAGER, PlatformTransactionManager.class));
                    assertThatThrownBy(() -> platform.executeWithoutResult(
                                    status -> numbers.takeReserved(DocumentType.SV_RECHARGE)))
                            .hasMessageContaining("Bind must join the owning service transaction");
                });
    }

    // AC2：账号不同就不并（权限可能不同），照旧另开池；MySQL 账号区分大小写，H2 不区分，借 SA 当「另一个账号」
    @Test
    void same_database_with_another_account_keeps_its_own_pool() {
        runner.withPropertyValues(
                        "shop.datasources.base.url=jdbc:h2:mem:module_primary;MODE=MySQL;DB_CLOSE_DELAY=-1",
                        "shop.datasources.base.username=SA", "shop.datasources.base.driver-class-name=org.h2.Driver",
                        "shop.modules.common.datasource=base")
                .run(context -> assertThat(context.getBean(ModuleDataSources.PLATFORM_TX_MANAGER))
                        .isNotSameAs(context.getBean("transactionManager")));
    }

    // AC3：位置比较忽略参数、大小写与 MySQL 默认端口
    @Test
    void place_of_ignores_parameters_case_and_default_port() {
        assertThat(ModuleDataSourceRegistrar.placeOf("jdbc:mysql://DB61/n_base?useSSL=false"))
                .isEqualTo(ModuleDataSourceRegistrar.placeOf("jdbc:mysql://db61:3306/N_BASE?allowPublicKeyRetrieval=true"));
        assertThat(ModuleDataSourceRegistrar.placeOf("jdbc:mysql://db61:3307/n_base"))
                .isNotEqualTo(ModuleDataSourceRegistrar.placeOf("jdbc:mysql://db61:3306/n_base"));
        assertThat(ModuleDataSourceRegistrar.placeOf("jdbc:mysql://db61:3307/n_base"))
                .isNotEqualTo(ModuleDataSourceRegistrar.placeOf("jdbc:mysql://db61:3307/n_trade"));
    }

    private static final DocumentNumberGenerator NO_GENERATOR = new DocumentNumberGenerator() {
        @Override
        public ReservedDocumentNumber reserve(DocumentType type, java.time.LocalDate businessDate) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ReservedDocumentNumber reserve(DocumentType type, java.time.Instant occurredAt) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.List<ReservedDocumentNumber> reserve(DocumentType type, java.time.LocalDate businessDate,
                int count) {
            throw new UnsupportedOperationException();
        }
    };
}

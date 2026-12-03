package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.config.OutboxConfiguration;
import ai.neargo.shop.event.DomainEvent;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.event.outbox.runtime.JdbcOutboxStore;
import ai.neargo.shop.event.outbox.runtime.UnifiedOutboxFacade;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@EnabledIfEnvironmentVariable(named = "OUTBOX_SLIM_NATIVE", matches = "true")
class OutboxCommonMysqlTest {
    @Test
    void qualifiedStoreUsesOnlyThePlatformTransactionConnection() {
        String adminUrl = System.getenv("INVENTORY_PROJECTION_TEST_URL");
        assertThat(adminUrl).startsWith("jdbc:mysql://127.0.0.1:3308/information_schema");
        var admin = new JdbcTemplate(source(adminUrl));
        assertThat(admin.queryForObject("SELECT VERSION()", String.class)).startsWith("9.");
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String primaryCatalog = "outbox_primary_" + suffix;
        String commonCatalog = "outbox_common_" + suffix;
        String tradeCatalog = "outbox_trade_" + suffix;
        try {
            admin.execute("CREATE DATABASE `" + primaryCatalog + "`");
            admin.execute("CREATE DATABASE `" + commonCatalog + "`");
            admin.execute("CREATE DATABASE `" + tradeCatalog + "`");
            var platform = source(adminUrl.replace("/information_schema", "/" + primaryCatalog));
            var common = source(adminUrl.replace("/information_schema", "/" + commonCatalog));
            var trade = source(adminUrl.replace("/information_schema", "/" + tradeCatalog));
            var businessSql = new JdbcTemplate(platform);
            var outboxSql = new JdbcTemplate(common);
            var tradeSql = new JdbcTemplate(trade);
            var platformManager = new DataSourceTransactionManager(platform);
            var tradeManager = new DataSourceTransactionManager(trade);
            var commonManager = new DataSourceTransactionManager(common);
            var platformTransaction = new TransactionTemplate(platformManager);
            var tradeTransaction = new TransactionTemplate(tradeManager);
            businessSql.execute("CREATE TABLE business_write (id INT PRIMARY KEY) ENGINE=InnoDB");
            tradeSql.execute("CREATE TABLE business_write (id INT PRIMARY KEY) ENGINE=InnoDB");
            outboxSql.execute("""
                    CREATE TABLE sys_outbox (
                        id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,event_no VARCHAR(64) NOT NULL UNIQUE,
                        aggregate_type VARCHAR(32) NOT NULL,aggregate_id VARCHAR(64) NOT NULL,
                        event_type VARCHAR(64) NOT NULL,payload TEXT NOT NULL,status VARCHAR(16) NOT NULL,
                        retry_count INT NOT NULL DEFAULT 0,next_retry_at DATETIME,last_error VARCHAR(512),
                        created_at DATETIME NOT NULL,sent_at DATETIME
                    ) ENGINE=InnoDB
                    """);
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/V471__outbox_delivery.sql"))
                    .execute(common);
            new ApplicationContextRunner().withUserConfiguration(OutboxConfiguration.class)
                    .withBean("dataSource", DataSource.class, () -> platform)
                    .withBean(ModuleDataSources.COMMON_DATA_SOURCE, DataSource.class, () -> common)
                    .withBean(ModuleDataSources.TRADE_DATA_SOURCE, DataSource.class, () -> trade)
                    .withBean("transactionManager", PlatformTransactionManager.class, () -> platformManager)
                    .withBean(ModuleDataSources.TRADE_TX_MANAGER, PlatformTransactionManager.class, () -> tradeManager)
                    .withBean(ModuleDataSources.COMMON_TX_MANAGER, PlatformTransactionManager.class,
                            () -> commonManager)
                    .withBean(ObjectMapper.class, ObjectMapper::new)
                    .withPropertyValues("shop.outbox.enabled=false", "shop.outbox.sources.platform.mode=unified",
                            "shop.outbox.sources.platform.same-instance-common=true")
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        var facade = context.getBean(UnifiedOutboxFacade.class);
                        var store = (JdbcOutboxStore) facade.stores().iterator().next();
                        Instant now = Instant.now();
                        var event = new OutboxEnvelope("EVT-1", "PLATFORM", "SOURCE-1", "ORDER", "ORDER-1",
                                "ORDER_CREATED", 1, "ORDER:ORDER-1", 0L, "{}", now);
                        assertThatThrownBy(() -> new TransactionTemplate(commonManager)
                                .execute(status -> store.append(event, Map.of("handler", false), false)))
                                .hasMessageContaining("requires source transaction");
                        platformTransaction.executeWithoutResult(status -> {
                            businessSql.update("INSERT INTO business_write VALUES (1)");
                            store.append(event, Map.of("handler", false), false);
                            assertThat(businessSql.queryForObject("SELECT COUNT(*) FROM `" + commonCatalog
                                    + "`.sys_outbox", Long.class)).isEqualTo(1);
                            assertThat(count(outboxSql, "sys_outbox")).isZero();
                            status.setRollbackOnly();
                        });
                        assertThat(count(businessSql, "business_write")).isZero();
                        for (String table : new String[]{"sys_outbox", "sys_outbox_delivery", "sys_outbox_stream"}) {
                            assertThat(count(outboxSql, table)).isZero();
                        }
                        platformTransaction.executeWithoutResult(status -> {
                            businessSql.update("INSERT INTO business_write VALUES (1)");
                            store.append(event, Map.of("handler", false), false);
                        });
                        assertThat(count(businessSql, "business_write")).isEqualTo(1);
                        assertThat(count(outboxSql, "sys_outbox")).isEqualTo(1);
                        assertThat(count(outboxSql, "sys_outbox_delivery")).isEqualTo(1);
                        assertThat(outboxSql.queryForObject("SELECT next_sequence FROM sys_outbox_stream", Long.class))
                                .isEqualTo(2);
                        assertThat(businessSql.queryForObject("SELECT COUNT(*) FROM information_schema.tables "
                                + "WHERE table_schema=DATABASE() AND table_name LIKE 'sys_outbox%'", Long.class))
                                .isZero();
                        var tradeEvent = new OutboxEnvelope("EVT-2", "PLATFORM", "SOURCE-2", "ORDER", "ORDER-1",
                                "FOOD_CHECK_CHANGED", 1, "ORDER:ORDER-1", 0L, "{}", now);
                        tradeTransaction.executeWithoutResult(status -> {
                            tradeSql.update("INSERT INTO business_write VALUES (2)");
                            store.append(tradeEvent, Map.of("handler", false), false);
                            assertThat(tradeSql.queryForObject("SELECT COUNT(*) FROM `" + commonCatalog
                                    + "`.sys_outbox", Long.class)).isEqualTo(2);
                            assertThat(count(outboxSql, "sys_outbox")).isEqualTo(1);
                            status.setRollbackOnly();
                        });
                        assertThat(count(tradeSql, "business_write")).isZero();
                        assertThat(count(outboxSql, "sys_outbox")).isEqualTo(1);
                        tradeTransaction.executeWithoutResult(status -> {
                            tradeSql.update("INSERT INTO business_write VALUES (2)");
                            facade.publish("PLATFORM", new TestEvent("ORDER", "ORDER-1", "FOOD_CHECK_CHANGED"),
                                    new PublishOptions("ORDER:ORDER-1", 1));
                        });
                        assertThat(count(tradeSql, "business_write")).isEqualTo(1);
                        assertThat(count(outboxSql, "sys_outbox")).isEqualTo(2);
                        assertThat(outboxSql.queryForObject("SELECT next_sequence FROM sys_outbox_stream", Long.class))
                                .isEqualTo(3);
                    });
        } finally {
            admin.execute("DROP DATABASE IF EXISTS `" + tradeCatalog + "`");
            admin.execute("DROP DATABASE IF EXISTS `" + commonCatalog + "`");
            admin.execute("DROP DATABASE IF EXISTS `" + primaryCatalog + "`");
        }
    }

    /**
     * 公共库就是主库句柄（同库同账号沿用主库，ModuleDataSourceRegistrar），交易库另在一个库：
     * 交易事务里发的事件照样要写进主库的发件箱（81，12-03：门店单付清时报 requires source transaction）。
     */
    @Test
    void tradeTransactionPublishesWhenCommonIsThePrimaryHandle() {
        String adminUrl = System.getenv("INVENTORY_PROJECTION_TEST_URL");
        assertThat(adminUrl).startsWith("jdbc:mysql://");
        var admin = new JdbcTemplate(source(adminUrl));
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String baseCatalog = "outbox_base_" + suffix;
        String tradeCatalog = "outbox_trade_" + suffix;
        String parameters = adminUrl.contains("?") ? adminUrl.substring(adminUrl.indexOf('?')) : "";
        String root = adminUrl.substring(0, adminUrl.indexOf("/information_schema"));
        try {
            admin.execute("CREATE DATABASE `" + baseCatalog + "`");
            admin.execute("CREATE DATABASE `" + tradeCatalog + "`");
            var base = source(root + "/" + baseCatalog + parameters);
            var trade = source(root + "/" + tradeCatalog + parameters);
            var baseSql = new JdbcTemplate(base);
            var tradeSql = new JdbcTemplate(trade);
            var baseManager = new DataSourceTransactionManager(base);
            var tradeManager = new DataSourceTransactionManager(trade);
            tradeSql.execute("CREATE TABLE business_write (id INT PRIMARY KEY) ENGINE=InnoDB");
            baseSql.execute("""
                    CREATE TABLE sys_outbox (
                        id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,event_no VARCHAR(64) NOT NULL UNIQUE,
                        aggregate_type VARCHAR(32) NOT NULL,aggregate_id VARCHAR(64) NOT NULL,
                        event_type VARCHAR(64) NOT NULL,payload TEXT NOT NULL,status VARCHAR(16) NOT NULL,
                        retry_count INT NOT NULL DEFAULT 0,next_retry_at DATETIME,last_error VARCHAR(512),
                        created_at DATETIME NOT NULL,sent_at DATETIME
                    ) ENGINE=InnoDB
                    """);
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/V471__outbox_delivery.sql"))
                    .execute(base);
            new ApplicationContextRunner().withUserConfiguration(OutboxConfiguration.class)
                    .withBean("dataSource", DataSource.class, () -> base)
                    .withBean(ModuleDataSources.COMMON_DATA_SOURCE, DataSource.class, () -> base)
                    .withBean(ModuleDataSources.TRADE_DATA_SOURCE, DataSource.class, () -> trade)
                    .withBean("transactionManager", PlatformTransactionManager.class, () -> baseManager)
                    .withBean(ModuleDataSources.TRADE_TX_MANAGER, PlatformTransactionManager.class, () -> tradeManager)
                    .withBean(ObjectMapper.class, ObjectMapper::new)
                    .withPropertyValues("shop.outbox.enabled=false", "shop.outbox.sources.platform.mode=unified")
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        var facade = context.getBean(UnifiedOutboxFacade.class);
                        new TransactionTemplate(tradeManager).executeWithoutResult(status -> {
                            tradeSql.update("INSERT INTO business_write VALUES (1)");
                            facade.publish("PLATFORM", new TestEvent("ORDER", "ORDER-1", "ORDER_PAID"),
                                    new PublishOptions("ORDER:ORDER-1", 1));
                        });
                        assertThat(count(tradeSql, "business_write")).isEqualTo(1);
                        assertThat(count(baseSql, "sys_outbox")).isEqualTo(1);
                    });
        } finally {
            admin.execute("DROP DATABASE IF EXISTS `" + tradeCatalog + "`");
            admin.execute("DROP DATABASE IF EXISTS `" + baseCatalog + "`");
        }
    }

    private record TestEvent(String aggregateType, String aggregateId, String eventType) implements DomainEvent {}

    private static DriverManagerDataSource source(String url) {
        return new DriverManagerDataSource(url, System.getenv("INVENTORY_PROJECTION_TEST_USER"),
                System.getenv("INVENTORY_PROJECTION_TEST_PASSWORD"));
    }

    private static long count(JdbcTemplate jdbc, String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
    }
}

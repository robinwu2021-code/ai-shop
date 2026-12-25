package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.common.config.ModuleDataSourceRegistrar;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.PrimaryPersistenceConfiguration;
import ai.neargo.shop.food.config.FoodIndustryTables;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration;
import ai.neargo.shop.food.config.FoodProperties;
import ai.neargo.shop.food.config.FoodTradeTables;
import ai.neargo.shop.food.entity.FnbChannelImportGuard;
import ai.neargo.shop.food.entity.FnbChannelOrderSource;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.mapper.DiningChannelMappers.ChannelImportGuardMapper;
import ai.neargo.shop.food.mapper.DiningChannelMappers.ChannelOrderSourceMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 三个句柄各写各的库（TDD-餐饮点餐表换行业库 §2）：批次在行业库，外卖平台两张还留在主库，结账单在交易库。
 * 主库里不留批次与结账单的表，走错句柄会直接报缺表。
 */
@EnabledIfEnvironmentVariable(named = "FOOD_TEST_DISPOSABLE", matches = "true")
class FoodFirstTradeMapperDatabaseTest {
    private static final Map<String, String> INITIAL_STATUSES = Map.of(
            "fnb_channel_order_source", "REGISTERED",
            "fnb_channel_import_guard", "ACTIVE");
    private static final String HASH = "a".repeat(64);

    @Test
    void eachMapperWritesAndRollsBackInItsOwnDatabase() {
        String url = System.getenv("FOOD_TEST_JDBC_URL");
        assertThat(url).matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/(?:mysql|information_schema)");
        String user = System.getenv().getOrDefault("FOOD_TEST_DB_USER", "root");
        String password = System.getenv().getOrDefault("FOOD_TEST_DB_PASSWORD", "");
        String base = url.substring(0, url.lastIndexOf('/') + 1);
        String primary = "food_it_" + UUID.randomUUID().toString().replace("-", "");
        String trade = primary + "_trade";
        String industry = primary + "_industry";
        var admin = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        try {
            admin.execute("CREATE DATABASE " + primary);
            admin.execute("CREATE DATABASE " + trade);
            admin.execute("CREATE DATABASE " + industry);
            var primarySource = new DriverManagerDataSource(base + primary, user, password);
            var tradeSql = new JdbcTemplate(new DriverManagerDataSource(base + trade, user, password));
            new ResourceDatabasePopulator(new ClassPathResource("food-primary-fixture.sql"))
                    .execute(primarySource);
            var primarySql = new JdbcTemplate(primarySource);
            for (String table : new String[] {"prd_goods", "ord_pay_group"}) {
                tradeSql.execute("CREATE TABLE " + table + " LIKE " + primary + "." + table);
                primarySql.execute("DROP TABLE " + table);
            }
            Flyway.configure().dataSource(primarySource).table("fnb_flyway_history")
                    .locations("classpath:db/industry/food").baselineOnMigrate(true)
                    .baselineVersion("0").load().migrate();
            for (String table : FoodTradeTables.NAMES) {
                tradeSql.execute("CREATE TABLE " + table + " LIKE " + primary + "." + table);
                primarySql.execute("DROP TABLE " + table);
            }
            for (String table : FoodIndustryTables.NAMES) primarySql.execute("DROP TABLE IF EXISTS " + table);
            var industrySource = new DriverManagerDataSource(base + industry, user, password);
            var industrySql = new JdbcTemplate(industrySource);
            new ResourceDatabasePopulator(
                            new ClassPathResource("db/n_industry/V1__industry_design.sql"),
                            new ClassPathResource("db/n_industry/V2__industry_supplement.sql"),
                            new ClassPathResource("db/n_industry/V3__order_tables.sql"),
                            new ClassPathResource("db/n_industry/V4__order_exception.sql"),
                            new ClassPathResource("db/n_industry/V5__order_batch_stock.sql"),
                            new ClassPathResource("db/n_industry/V6__day_close.sql"),
                        new ClassPathResource("db/n_industry/V7__recipe.sql"),
                        new ClassPathResource("db/n_industry/V8__line_portion_and_gift.sql"),
                        new ClassPathResource("db/n_industry/V9__queue_short_no.sql"),
                        new ClassPathResource("db/n_industry/V11__reservation_preorder.sql"),
                        new ClassPathResource("db/n_industry/V12__fee_source_binding.sql"))
                    .execute(industrySource);

            new ApplicationContextRunner()
                    .withUserConfiguration(PersistenceOnly.class)
                    .withBean(FoodProperties.class,
                            () -> new FoodProperties(true, FoodProperties.Deployment.STANDALONE))
                    .withBean(AuditMetaObjectHandler.class)
                    .withPropertyValues(
                            "shop.food.enabled=true",
                            "spring.datasource.url=" + base + primary,
                            "spring.datasource.username=" + user,
                            "spring.datasource.password=" + password,
                            "shop.modules.trade.datasource=foodRouteTest",
                            "shop.datasources.foodRouteTest.url=" + base + trade,
                            "shop.datasources.foodRouteTest.username=" + user,
                            "shop.datasources.foodRouteTest.password=" + password,
                            "shop.modules.industry.datasource=foodIndustryTest",
                            "shop.datasources.foodIndustryTest.url=" + base + industry,
                            "shop.datasources.foodIndustryTest.username=" + user,
                            "shop.datasources.foodIndustryTest.password=" + password)
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        assertThat(context.getBean(CheckMapper.class).selectList(null)).isEmpty();
                        assertThat(context.getBean(SettlementMapper.class).selectList(null)).isEmpty();
                        var batches = context.getBean(OrderBatchMapper.class);
                        var sources = context.getBean(ChannelOrderSourceMapper.class);
                        var guards = context.getBean(ChannelImportGuardMapper.class);
                        var transaction = new TransactionTemplate(context.getBean(
                                "transactionManager", PlatformTransactionManager.class));
                        var industryTransaction = new TransactionTemplate(context.getBean(
                                ModuleDataSources.INDUSTRY_TX_MANAGER, PlatformTransactionManager.class));
                        var batch = batch();
                        var source = source();
                        var guard = guard();
                        industryTransaction.executeWithoutResult(status -> assertThat(batches.insert(batch)).isOne());
                        transaction.executeWithoutResult(status -> {
                            assertThat(sources.insert(source)).isOne();
                            assertThat(guards.insert(guard)).isOne();
                        });
                        assertThat(batches.selectById(batch.getId()).getBatchNo()).isEqualTo("BATCH");
                        assertThat(sources.selectById(source.getId()).getExternalOrderKey()).isEqualTo("EXTERNAL");
                        assertThat(guards.selectById(guard.getId()).getImportNo()).isEqualTo("IMPORT");
                        assertCommittedStatuses(primarySql);
                        assertThat(industrySql.queryForObject("SELECT status FROM fnb_order_batch", String.class))
                                .isEqualTo("PREPARED");

                        industryTransaction.executeWithoutResult(status -> {
                            batch.setStatus("CANCELLED");
                            assertThat(batches.updateById(batch)).isOne();
                            status.setRollbackOnly();
                        });
                        transaction.executeWithoutResult(status -> {
                            source.setStatus("CANCELLED");
                            guard.setStatus("CANCELLED");
                            assertThat(sources.updateById(source)).isOne();
                            assertThat(guards.updateById(guard)).isOne();
                            status.setRollbackOnly();
                        });
                        assertCommittedStatuses(primarySql);
                        assertThat(industrySql.queryForObject("SELECT status FROM fnb_order_batch", String.class))
                                .isEqualTo("PREPARED");
                    });
        } finally {
            admin.execute("DROP DATABASE IF EXISTS " + industry);
            admin.execute("DROP DATABASE IF EXISTS " + trade);
            admin.execute("DROP DATABASE IF EXISTS " + primary);
        }
    }

    private static void assertCommittedStatuses(JdbcTemplate primary) {
        INITIAL_STATUSES.forEach((table, expected) ->
                assertThat(primary.queryForObject("SELECT status FROM " + table, String.class))
                        .isEqualTo(expected));
    }

    private static FnbOrderBatch batch() {
        var batch = new FnbOrderBatch();
        batch.setEntityNo("ENTITY");
        batch.setStoreNo("STORE");
        batch.setBatchNo("BATCH");
        batch.setRequestKey("REQUEST");
        batch.setRequestHash(HASH);
        batch.setSource("CHANNEL");
        batch.setOperatorNo("SYSTEM");
        batch.setStatus("PREPARED");
        batch.setFrozenRequest("{}");
        batch.setCartNo("CART");
        batch.setCartVersion(0L);
        batch.setQuoteRef("QUOTE");
        batch.setQuoteHash(HASH);
        batch.setBusinessDate(LocalDate.of(2026, 11, 27));
        batch.setPolicyNo("POLICY");
        batch.setFulfillment("PICKUP");
        batch.setPayMode("CHANNEL");
        batch.setActorRealm("SYSTEM");
        batch.setQuotaClaimRefs("[]");
        return batch;
    }

    private static FnbChannelOrderSource source() {
        var source = new FnbChannelOrderSource();
        source.setEntityNo("ENTITY");
        source.setStoreNo("STORE");
        source.setSourceNo("SOURCE");
        source.setImportNo("IMPORT");
        source.setChannelStoreKey("CHANNEL_STORE");
        source.setExternalOrderKey("EXTERNAL");
        source.setExternalOrderRef("EXTERNAL_REF");
        source.setOriginalDocumentHash(HASH);
        source.setOriginalFinancialHash(HASH);
        source.setConnectionNo("CONNECTION");
        source.setConnectionRevisionNo("REVISION");
        source.setExternalSnapshotNo("SNAPSHOT");
        source.setPartyNo("PARTY");
        source.setCartNo("CART");
        source.setBatchNo("BATCH");
        source.setSourceVersion(0L);
        source.setSourceHash(HASH);
        source.setSourceSnapshot("{}");
        source.setEnvelopeSnapshot("{}");
        source.setStatus("REGISTERED");
        return source;
    }

    private static FnbChannelImportGuard guard() {
        var guard = new FnbChannelImportGuard();
        guard.setEntityNo("ENTITY");
        guard.setStoreNo("STORE");
        guard.setGuardNo("GUARD");
        guard.setImportNo("IMPORT");
        guard.setOriginalDocumentHash(HASH);
        guard.setStatus("ACTIVE");
        return guard;
    }

    @Configuration(proxyBeanMethods = false)
    @Import({PrimaryPersistenceConfiguration.class, ModuleDataSourceRegistrar.class,
            FoodPersistenceConfiguration.class})
    static class PersistenceOnly {}
}

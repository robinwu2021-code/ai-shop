package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.*;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.common.data.scope.DataScopeSpec;
import ai.neargo.shop.auth.ScopeDim;
import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.common.config.ModuleDataSourceRegistrar;
import ai.neargo.shop.common.config.PrimaryPersistenceConfiguration;
import ai.neargo.shop.food.config.FoodAutoConfiguration;
import ai.neargo.shop.food.config.FoodFeatures;
import ai.neargo.shop.food.config.FoodIndustryTables;
import ai.neargo.shop.food.config.FoodProperties;
import ai.neargo.shop.food.config.FoodTradeTables;
import ai.neargo.shop.food.config.FoodSchemaReady;
import ai.neargo.shop.food.config.FoodSchemaValidator;
import ai.neargo.shop.food.entity.FnbTableArea;
import ai.neargo.shop.food.mapper.FoodMappers;

import org.apache.ibatis.session.SqlSessionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

/** Run only against the disposable container created by verify-food-primary-mysql.py. */
@EnabledIfEnvironmentVariable(named = "FOOD_TEST_DISPOSABLE", matches = "true")
class FoodPrimaryDatabaseTest {
    private String database;
    private String industryDatabase;
    private DataSource source;
    private JdbcTemplate sql;
    private final FoodSchemaValidator validator = new FoodSchemaValidator();

    @BeforeEach
    void createDatabase() {
        String url = System.getenv("FOOD_TEST_JDBC_URL");
        assertThat(url).matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/(?:mysql|information_schema)");
        database = "food_it_" + UUID.randomUUID().toString().replace("-", "");
        new JdbcTemplate(admin()).execute("CREATE DATABASE " + database);
        source = new DriverManagerDataSource(url.substring(0, url.lastIndexOf('/') + 1) + database,
                System.getenv().getOrDefault("FOOD_TEST_DB_USER", "root"),
                System.getenv().getOrDefault("FOOD_TEST_DB_PASSWORD", ""));
        sql = new JdbcTemplate(source);
        new ResourceDatabasePopulator(new ClassPathResource("food-primary-fixture.sql"))
                .execute(source);
    }

    private DataSource admin() {
        return new DriverManagerDataSource(System.getenv("FOOD_TEST_JDBC_URL"),
                System.getenv().getOrDefault("FOOD_TEST_DB_USER", "root"),
                System.getenv().getOrDefault("FOOD_TEST_DB_PASSWORD", ""));
    }

    @AfterEach
    void dropDatabase() {
        DataScopeContext.clear();
        if (industryDatabase != null) new JdbcTemplate(admin()).execute("DROP DATABASE " + industryDatabase);
        if (database != null) new JdbcTemplate(admin()).execute("DROP DATABASE " + database);
    }

    /**
     * Independent fixture applies the real immutable V1; does not use the validator to prepare
     * validation tests.
     */
    private void appliedFood() {
        Flyway.configure()
                .dataSource(source)
                .table("fnb_flyway_history")
                .locations("classpath:db/industry/food")
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .load()
                .migrate();
    }

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withConfiguration(
                        AutoConfigurations.of(
                                FoodAutoConfiguration.class,
                                ai.neargo.shop.food.config.DiningDeliveryAutoConfiguration.class))
                .withUserConfiguration(PrimaryWithModuleHandles.class)
                .withBean(
                        ai.neargo.shop.food.service.CheckBusinessGuardService.class,
                        () ->
                                new ai.neargo.shop.food.service.impl.CheckBusinessGuardServiceImpl(
                                        new ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper(
                                                source)))
                // 只拿 FoodAutoConfiguration，业务操作配置不在内；行业那半 Mapper 照部署接行业库
                .withBean(
                        ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper.class,
                        () -> new ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper(industry()))
                .withBean(AuditMetaObjectHandler.class)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withPropertyValues(
                        "shop.food.enabled=true",
                        "spring.datasource.url=" + ((DriverManagerDataSource) source).getUrl(),
                        "spring.datasource.username=" + ((DriverManagerDataSource) source).getUsername(),
                        "spring.datasource.password=" + ((DriverManagerDataSource) source).getPassword(),
                        // 778f7bc4a 起会员营销句柄必须显式绑定；指向主库同账号时登记器直接复用主句柄
                        "shop.datasources.member-probe.url=" + ((DriverManagerDataSource) source).getUrl(),
                        "shop.datasources.member-probe.username=" + ((DriverManagerDataSource) source).getUsername(),
                        "shop.datasources.member-probe.password=" + ((DriverManagerDataSource) source).getPassword(),
                        "shop.modules.member-marketing.datasource=member-probe");
    }

    @Configuration(proxyBeanMethods = false)
    @Import({PrimaryPersistenceConfiguration.class, ModuleDataSourceRegistrar.class})
    static class PrimaryWithModuleHandles {}

    @Test
    void pendingCustodyExtensionPreservesTheOriginalV1OwnerAndRemainingProperty() {
        Flyway.configure()
                .dataSource(source)
                .table("fnb_flyway_history")
                .locations("classpath:db/industry/food")
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .target("28")
                .load()
                .migrate();
        sql.execute(
                "INSERT INTO"
                    + " fnb_bottle_custody(tenant_no,entity_no,store_no,custody_no,owner_ref,sku_no,unit,remaining_qty,expires_at,status,created_at,created_by,updated_at,updated_by)"
                    + " VALUES('MAIN','E','S','OLD','ORIGINAL_CUSTOMER','SKU','PIECE',2,'2099-01-01','ACTIVE','2026-10-29','A','2026-10-29','A')");
        assertThat(initialize(FoodProperties.MigrationMode.MIGRATE).version())
                .isEqualTo("53");
        var row =
                sql.queryForMap(
                        "SELECT owner_ref,remaining_qty,deposited_qty,status FROM"
                            + " fnb_bottle_custody WHERE custody_no='OLD'");
        assertThat(row.get("owner_ref")).isEqualTo("ORIGINAL_CUSTOMER");
        assertThat((BigDecimal) row.get("remaining_qty")).isEqualByComparingTo("2");
        assertThat(row.get("deposited_qty")).isNull();
        assertThat(row.get("status")).isEqualTo("ACTIVE");
    }

    @Test
    void nativeKitchenUsesOriginalFrozenRoutesAndDurableTransactionalServiceEvents() {
        appliedFood();
        withIndustryDatabase(runner()).withUserConfiguration(RealFoodProducer.class)
                .run(
                        c -> {
                            assertThat(c).hasNotFailed();
                            var json = c.getBean(ObjectMapper.class);
                            String station =
                                    """
                                    {"contentSchema":5,"configKind":"STATION","configNo":"STATION","sourceVersion":0,
                                     "entityNo":"E","storeNo":"S","station":{"configNo":"STATION","storeNo":"S",
                                     "name":"Kitchen","stationType":"KITCHEN","enabled":true,"status":"PUBLISHED","version":0},
                                     "routes":[{"skuNo":"SKU","taskRole":"MAKE","routeVersion":1}],
                                     "skuFacts":[{"skuNo":"SKU","goodsNo":"GOODS","entityNo":"E","storeNo":"S","version":0}],
                                     "approvalRef":"APPROVAL"}
                                    """;
                            // Validate the exact publication DTO before inserting an immutable
                            // original publication fixture.
                            ai.neargo.shop.food.policy.StationPublicationDocuments.validate(
                                    json, "STATION", station);
                            String hash =
                                    ai.neargo.shop.common.pricing.PricingSnapshotHash.of(
                                            json.readTree(station));
                            var industrySql = new JdbcTemplate(industry());
                            industrySql.update(
                                    "INSERT INTO"
                                        + " ind_config_revision(tenant_no,entity_no,created_at,created_by,updated_at,updated_by,"
                                        + "policy_version_no,config_kind,policy_no,revision_index,schema_version,definition_snapshot,snapshot_hash,effective_at,status,scope_store_nos)"
                                        + " VALUES('MAIN','E',NOW(),'A',NOW(),'A','REV','STATION','STATION',1,5,?,?,NOW(),'PUBLISHED','[\"S\"]')",
                                    station,
                                    hash);
                            String frozen =
                                    json.writeValueAsString(
                                            java.util.Map.of(
                                                    "kitchenRoutes",
                                                    new ai.neargo.shop.food.dto.KitchenContracts
                                                            .FrozenRoutes(
                                                            List.of(
                                                                    new ai.neargo.shop.food.dto
                                                                            .KitchenContracts
                                                                            .FrozenRoute(
                                                                            "SKU", "STATION",
                                                                            "MAKE", 1, "REV",
                                                                            hash)))));
                            industrySql.update(
                                    "INSERT INTO"
                                        + " fnb_order_batch(entity_no,created_at,created_by,updated_at,updated_by,"
                                        + "batch_no,store_no,request_key,request_hash,source,buyer_no,operator_no,status,frozen_request,"
                                        + "accepted_at,cart_no,cart_version,quote_ref,quote_hash,business_date,policy_no,fulfillment,pay_mode,actor_realm,quota_claim_refs)"
                                        + " VALUES('E',NOW(),'A',NOW(),'A','B','S',?"
                                        + " ,?,'H5','BUYER','A',"
                                        + "'ACCEPTED',?,NOW(),'CART',0,'QUOTE',?,'2026-10-24','POLICY','PICKUP','POSTPAY','MP','[]')",
                                    "1".repeat(64),
                                    "2".repeat(64),
                                    frozen,
                                    "3".repeat(64));
                            industrySql.update(
                                    "INSERT INTO"
                                        + " fnb_order_line(entity_no,created_at,created_by,updated_at,updated_by,"
                                        + "food_line_no,batch_no,goods_no,sku_no,qty,selection_version,display_snapshot,source_line_ref,config_revision_nos,unit)"
                                        + " VALUES('E',NOW(),'A',NOW(),'A','L','B','GOODS','SKU',2,1,'{}','SRC','[]','EA')");
                            industrySql.update(
                                    "INSERT INTO"
                                        + " fnb_station(entity_no,created_at,created_by,updated_at,updated_by,station_no,store_no,name,station_type,enabled)"
                                        + " VALUES('E',NOW(),'A',NOW(),'A','STATION','S','Kitchen','HOT',true)");
                            var kitchen =
                                    c.getBean(ai.neargo.shop.food.service.KitchenTaskService.class);
                            var ticket = kitchen.accepted("E", "S", "B", "OUTBOX_ORIGINAL");
                            assertThat(kitchen.accepted("E", "S", "B", "REDELIVERY").ticketNo())
                                    .isEqualTo(ticket.ticketNo());
                            assertThat(ticket.tasks()).hasSize(1);
                            var task = ticket.tasks().getFirst();
                            var start =
                                    new ai.neargo.shop.food.dto.KitchenContracts.TaskActionReq(
                                            task.version(),
                                            "START",
                                            java.math.BigDecimal.ONE,
                                            null);
                            var event = kitchen.act("E", "S", "A", task.taskNo(), start, "START_1");
                            assertThat(
                                            kitchen.act(
                                                            "E",
                                                            "S",
                                                            "A",
                                                            task.taskNo(),
                                                            start,
                                                            "START_1")
                                                    .eventNo())
                                    .isEqualTo(event.eventNo());
                            assertThat(
                                            industrySql.queryForObject(
                                                    "SELECT COUNT(*) FROM fnb_kitchen_event",
                                                    Integer.class))
                                    .isOne();
                            assertServiceEvents(1);
                            assertThatThrownBy(
                                            () ->
                                                    kitchen.act(
                                                            "E",
                                                            "S",
                                                            "A",
                                                            task.taskNo(),
                                                            start,
                                                            "STALE_NEW_KEY"))
                                    .isInstanceOf(ai.neargo.shop.common.BizException.class);
                            assertThat(
                                            industrySql.queryForObject(
                                                    "SELECT COUNT(*) FROM fnb_kitchen_event",
                                                    Integer.class))
                                    .isOne();
                            var current = kitchen.queue("E", "S", null, "B").getFirst();
                            kitchen.act(
                                    "E",
                                    "S",
                                    "A",
                                    task.taskNo(),
                                    new ai.neargo.shop.food.dto.KitchenContracts.TaskActionReq(
                                            current.version(),
                                            "READY",
                                            java.math.BigDecimal.ONE,
                                            null),
                                    "READY_1");
                            var ready = kitchen.queue("E", "S", null, "B").getFirst();
                            assertThat(ready.readyQty()).isEqualByComparingTo("1");
                            assertThat(ready.makingQty()).isEqualByComparingTo("1");
                            assertServiceEvents(2);
                        });
    }

    /** 每个出品动作只发一次事件，每个登记的下游各得一条投递 */
    private void assertServiceEvents(int actions) {
        var targets = ai.neargo.shop.spi.food.FoodOutboxRouting.DELIVERY_TARGETS.get("DINING_SERVICE_EVENT").keySet();
        var deliveries = new java.util.HashMap<String, Integer>();
        sql.query("SELECT handler_id, COUNT(*) FROM sys_outbox_delivery GROUP BY handler_id",
                row -> { deliveries.put(row.getString(1), row.getInt(2)); });
        assertThat(deliveries).containsOnlyKeys(targets);
        assertThat(deliveries.values()).containsOnly(actions);
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    static class RealFoodProducer {
        @org.springframework.context.annotation.Bean
        ai.neargo.shop.food.service.FoodStationRuntimeService stationRuntime(
                // 与 FoodKdsAutoConfiguration 一致：出品站、路由修订在行业库
                @org.springframework.beans.factory.annotation.Qualifier(
                                ai.neargo.shop.common.config.ModuleDataSources.INDUSTRY_DATA_SOURCE)
                        DataSource source,
                @org.springframework.beans.factory.annotation.Qualifier(
                                ai.neargo.shop.common.config.ModuleDataSources.INDUSTRY_TX_MANAGER)
                        PlatformTransactionManager manager,
                ObjectMapper json) {
            return new ai.neargo.shop.food.service.impl.FoodStationRuntimeServiceImpl(
                    new ai.neargo.shop.food.mapper.FoodStationRuntimeMapper(
                            new JdbcTemplate(source)),
                    new ai.neargo.shop.food.mapper.FoodKdsMapper(new JdbcTemplate(source)),
                    null,
                    manager,
                    java.time.Clock.systemUTC(),
                    json);
        }

        @org.springframework.context.annotation.Bean
        ai.neargo.shop.event.outbox.runtime.UnifiedOutboxFacade foodProducer(
                @org.springframework.beans.factory.annotation.Qualifier("dataSource") DataSource source,
                @org.springframework.beans.factory.annotation.Qualifier(
                                ai.neargo.shop.common.config.ModuleDataSources.INDUSTRY_DATA_SOURCE)
                        DataSource industry,
                @org.springframework.beans.factory.annotation.Qualifier(
                                ai.neargo.shop.common.config.ModuleDataSources.INDUSTRY_TX_MANAGER)
                        PlatformTransactionManager industryTransactions,
                @org.springframework.beans.factory.annotation.Qualifier("transactionManager")
                        PlatformTransactionManager transactionManager,
                ObjectMapper json) {
            // OutboxConfiguration 把所有事务管理器登记给发件箱；这里只装了餐饮，补上行业那个
            ai.neargo.shop.event.outbox.runtime.OutboxTransactions.register(industryTransactions);
            var facade = new ai.neargo.shop.event.outbox.runtime.UnifiedOutboxFacade(json);
            facade.setArchiveOnly(ai.neargo.shop.spi.food.FoodOutboxRouting.ARCHIVE_ONLY);
            facade.registerProducer(
                    // 与 OutboxConfiguration 一致：行业库在别处时登记成发布连接，出品事件在行业事务里写主库发件箱
                    ai.neargo.shop.event.outbox.runtime.JdbcOutboxStore.platformOnSameMysqlInstance(
                            source, source, transactionManager, json, List.of(industry)),
                    ai.neargo.shop.spi.food.FoodOutboxRouting.DELIVERY_TARGETS);
            return facade;
        }
    }

    @Test
    void specIdentityMigrationWidensWithoutRewritingExistingRows() {
        Flyway.configure()
                .dataSource(source)
                .table("fnb_flyway_history")
                .locations("classpath:db/industry/food")
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .target("2")
                .load()
                .migrate();
        String checksumQuery =
                "SELECT checksum FROM fnb_flyway_history WHERE version IN ('1','2') ORDER BY"
                        + " version";
        var checksums = sql.queryForList(checksumQuery);
        sql.update(
                "INSERT INTO"
                    + " fnb_option_group_item(entity_no,created_at,created_by,updated_at,updated_by,option_item_no,group_no,source_kind,spec_value_no,min_qty,max_qty,default_qty,sort_no)"
                    + " VALUES('E',NOW(),'SYSTEM',NOW(),'SYSTEM','OLD','OG','SPEC_VALUE','OLD_VALUE',0,1,0,0)");
        assertThat(initialize(FoodProperties.MigrationMode.MIGRATE).version())
                .isEqualTo("53");
        assertThat(
                        sql.queryForObject(
                                "SELECT spec_value_no FROM fnb_option_group_item", String.class))
                .isEqualTo("OLD_VALUE");
        sql.update("UPDATE fnb_option_group_item SET spec_value_no=?", "V".repeat(64));
        assertThat(
                        sql.queryForObject(
                                "SELECT spec_value_no FROM fnb_option_group_item", String.class))
                .isEqualTo("V".repeat(64));
        assertThat(sql.queryForList(checksumQuery)).isEqualTo(checksums);
    }

    @Test
    void sharingMigrationBackfillsExistingOccupancyWithoutChangingV1() {
        Flyway.configure()
                .dataSource(source)
                .table("fnb_flyway_history")
                .locations("classpath:db/industry/food")
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .target("1")
                .load()
                .migrate();
        sql.update(
                "INSERT INTO"
                    + " fnb_table_occupancy(entity_no,created_at,created_by,updated_at,updated_by,occupancy_no,table_no,check_no,seats,started_at)"
                    + " VALUES('E',NOW(),'SYSTEM',NOW(),'SYSTEM',"
                    + "'OLD_OCC','OLD_TABLE','OLD_CHECK',4,NOW())");
        var result = initialize(FoodProperties.MigrationMode.MIGRATE);
        assertThat(result.version()).isEqualTo("53");
        assertThat(sql.queryForObject("SELECT sharing_mode FROM fnb_table_occupancy", String.class))
                .isEqualTo("EXCLUSIVE");
        assertThat(
                        sql.queryForObject(
                                "SELECT COUNT(*) FROM fnb_flyway_history WHERE version IN ('1','2')"
                                        + " AND success=1",
                                Integer.class))
                .isEqualTo(2);
    }

    @Test
    void validateRefusesOldOccupancySchemaWithoutMigratingIt() {
        Flyway.configure()
                .dataSource(source)
                .table("fnb_flyway_history")
                .locations("classpath:db/industry/food")
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .target("1")
                .load()
                .migrate();
        assertThatThrownBy(
                        () -> validator.initialize(source, FoodProperties.MigrationMode.VALIDATE))
                .isInstanceOf(RuntimeException.class);
        assertThat(columnExists("fnb_table_occupancy", "sharing_mode")).isFalse();
        assertThat(
                        sql.queryForObject(
                                "SELECT COUNT(*) FROM fnb_flyway_history WHERE version='2'",
                                Integer.class))
                .isZero();
    }

    @Test
    void splitDeploymentNeverRunsPrivateMigrationEvenWithV52History() {
        Flyway.configure().dataSource(source).table("fnb_flyway_history")
                .locations("classpath:db/industry/food").baselineOnMigrate(true)
                .baselineVersion("0").target("52").load().migrate();
        var credentials = (DriverManagerDataSource) source;
        var trade = new DriverManagerDataSource(
                credentials.getUrl() + "_trade", credentials.getUsername(), credentials.getPassword());
        var adminSql = new JdbcTemplate(admin());
        adminSql.execute("CREATE DATABASE " + database + "_trade");
        try {
            var tradeSql = new JdbcTemplate(trade);
            for (String table : List.of("prd_goods", "ord_pay_group"))
                tradeSql.execute("CREATE TABLE " + table + " LIKE " + database + "." + table);
            for (String table : FoodTradeTables.NAMES)
                tradeSql.execute("CREATE TABLE " + table + " LIKE " + database + "." + table);
            var industry = industry();
            assertThatThrownBy(() -> validator.initialize(source, trade, industry,
                    FoodProperties.MigrationMode.MIGRATE, FoodFeatures.ALL))
                    .hasMessageContaining("separate trade");
            var ready = validator.initialize(source, trade, industry,
                    FoodProperties.MigrationMode.VALIDATE, FoodFeatures.ALL);
            assertThat(ready.version()).isEqualTo("scripted");
            assertThat(ready.ready()).isTrue();
            assertThat(tableExists("fnb_cash_entry")).isTrue();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM fnb_flyway_history WHERE version='53'",
                    Integer.class)).isZero();
        } finally {
            adminSql.execute("DROP DATABASE " + database + "_trade");
        }
    }

    @Test
    void retiredTablesKeepHistoryButEmptySiblingsDisappear() {
        Flyway.configure().dataSource(source).table("fnb_flyway_history")
                .locations("classpath:db/industry/food").baselineOnMigrate(true)
                .baselineVersion("0").target("52").load().migrate();
        sql.execute("DROP TABLE fnb_sync_batch");
        sql.execute("""
                INSERT INTO fnb_edge_lease(entity_no,created_at,created_by,updated_at,updated_by,
                        lease_no,store_no,edge_no,epoch,expires_at,capability_snapshot,status)
                VALUES ('E',NOW(),'A',NOW(),'A','L','S','N',1,NOW(),'{}','EXPIRED')
                """);
        appliedFood();
        assertThat(sql.queryForObject("SELECT lease_no FROM fnb_edge_lease", String.class)).isEqualTo("L");
        assertThat(tableExists("fnb_cash_entry")).isFalse();
        assertThat(tableExists("fnb_sync_batch")).isFalse();
    }

    @Test
    void explicitPublishMigratesOnlyFood() {
        assertThat(initialize(FoodProperties.MigrationMode.MIGRATE).ready())
                .isTrue();
        var tables = sql.queryForList("SELECT table_name FROM information_schema.tables"
                + " WHERE table_schema = DATABASE()", String.class);
        assertThat(tables).contains("fnb_flyway_history", "fnb_operation_receipt", "fnb_check_cart")
                .doesNotContainAnyElementsOf(FoodIndustryTables.DROPPED)
                .doesNotContainAnyElementsOf(FoodIndustryTables.MERGED)
                .doesNotContainAnyElementsOf(FoodIndustryTables.MOVED_TO_PRODUCT);
        assertThat(columnExists("fnb_bottle_custody", "owner_ref")).isTrue();
        assertThat(columnExists("fnb_bottle_custody", "deposited_qty")).isTrue();
        assertThat(columnExists("fnb_bottle_custody", "customer_no")).isFalse();
        assertThat(tableExists("fnb_recipe")).isTrue();
        assertThat(tableExists("fnb_recipe_line")).isTrue();
        assertThat(tableExists("fnb_reservation_table")).isTrue();
        assertThat(tableExists("fnb_business_share_plan")).isTrue();
        assertThat(tableExists("fnb_catalog_sync_job")).isFalse();
        assertThat(tableExists("fnb_catalog_sync_item")).isFalse();
        assertThat(tableExists("flyway_schema_history")).isFalse();
    }

    @Test
    void similarlyNamedTablesCannotSupplyMissingColumns() {
        appliedFood();
        sql.execute("ALTER TABLE sys_idempotent DROP COLUMN request_hash");
        sql.execute("CREATE TABLE sysXidempotent(request_hash VARCHAR(64))");
        assertThat(
                        initialize(FoodProperties.MigrationMode.VALIDATE)
                                .missingCapabilities())
                .contains("sys_idempotent.request_hash");
    }

    @Test
    void validateDoesNotApplyCoreMigrations() {
        appliedFood();
        sql.execute("ALTER TABLE sys_idempotent DROP COLUMN request_hash");
        var history = sql.queryForList("SELECT * FROM fnb_flyway_history ORDER BY installed_rank");
        var result = initialize(FoodProperties.MigrationMode.VALIDATE);
        assertThat(result.validated()).isTrue();
        assertThat(result.ready()).isFalse();
        assertThat(result.missingCapabilities()).contains("sys_idempotent.request_hash");
        assertThat(sql.queryForList("SELECT * FROM fnb_flyway_history ORDER BY installed_rank"))
                .isEqualTo(history);
        assertThat(tableExists("flyway_schema_history")).isFalse();
        assertThat(columnExists("sys_idempotent", "request_hash")).isFalse();
    }

    @Test
    void foodDoesNotSuppressCoreFlyway() {
        appliedFood();
        sql.execute("ALTER TABLE sys_idempotent DROP COLUMN request_hash");
        withIndustryDatabase(runner()).withConfiguration(AutoConfigurations.of(FlywayAutoConfiguration.class))
                .withPropertyValues(
                        "spring.flyway.enabled=true",
                        "spring.flyway.locations=classpath:food-test-core-migration",
                        "spring.flyway.baseline-on-migrate=true",
                        "spring.flyway.baseline-version=0")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed().hasSingleBean(Flyway.class);
                            assertThat(context.getBean(Flyway.class).getConfiguration().getTable())
                                    .isEqualTo("flyway_schema_history");
                            assertThat(context.getBean(FoodSchemaReady.class).ready()).isTrue();
                            assertThat(tableExists("core_migration_probe")).isTrue();
                        });
    }

    @Test
    void bindFoodMapperToPlatformFactory() {
        appliedFood();
        withIndustryDatabase(runner()).run(
                        context -> {
                            assertThat(context)
                                    .hasNotFailed()
                                    // 行业句柄另绑一库，DataSource 有两个；餐饮 Mapper 认的是平台主库那个
                                    .hasBean("dataSource")
                                    .hasBean("sqlSessionFactory")
                                    .hasBean("transactionManager")
                                    .doesNotHaveBean(Flyway.class);
                            var factory = context.getBean("sqlSessionFactory", SqlSessionFactory.class);
                            assertThat(
                                            context.getBean(
                                                            "foodSqlSessionTemplate",
                                                            SqlSessionTemplate.class)
                                                    .getSqlSessionFactory())
                                    .isSameAs(factory);
                            var mapper = context.getBean(FoodMappers.TableAreaMapper.class);
                            var transaction =
                                    new TransactionTemplate(
                                            context.getBean(
                                                    ai.neargo.shop.common.config.ModuleDataSources.INDUSTRY_TX_MANAGER,
                                                    PlatformTransactionManager.class));
                            assertThatThrownBy(
                                            () ->
                                                    transaction.execute(
                                                            status -> {
                                                                mapper.insert(
                                                                        area("A", "rollback"));
                                                                throw new IllegalStateException(
                                                                        "rollback-probe");
                                                            }))
                                    .hasMessage("rollback-probe");
                            assertThat(
                                            new JdbcTemplate(industry()).queryForObject(
                                                    "SELECT COUNT(*) FROM fnb_table_area",
                                                    Integer.class))
                                    .isZero();
                            var a = area("A", "A1");
                            var b = area("B", "B1");
                            mapper.insert(a);
                            mapper.insert(b);
                            assertThat(a.getCreatedBy()).isEqualTo("SYSTEM");
                            a = mapper.selectById(a.getId());
                            assertThat(a.getTenantNo()).isEqualTo("MAIN");
                            DataScopeContext.set(DataScopeSpec.of(ScopeDim.MERCHANT, Set.of("A")));
                            assertThat(mapper.selectList(null))
                                    .extracting(FnbTableArea::getEntityNo)
                                    .containsExactly("A");
                            var stale = mapper.selectById(a.getId());
                            a.setName("changed");
                            assertThat(mapper.updateById(a)).isOne();
                            stale.setName("lost");
                            assertThat(mapper.updateById(stale)).isZero();
                            b.setName("cross-scope");
                            assertThat(mapper.updateById(b)).isZero();
                            assertThat(mapper.deleteById(a.getId())).isOne();
                            assertThat(mapper.selectById(a.getId())).isNull();
                        });
    }

    /** 赠菜、合并、按份拆跟业务操作一起装配：没有那份配置时餐饮照样起得来，有时各只有一个。 */
    @Test
    void giftAndRegroupFollowBusinessOperations() {
        appliedFood();
        var base = withIndustryDatabase(runner());
        base.run(context -> assertThat(context)
                .hasNotFailed()
                .hasSingleBean(ai.neargo.shop.food.service.support.LinePortions.class)
                .doesNotHaveBean(ai.neargo.shop.food.service.CheckGiftService.class)
                .doesNotHaveBean(ai.neargo.shop.food.service.CheckRegroupService.class));
        // 预点菜、加工单等开关一个都没打开
        base.withConfiguration(AutoConfigurations.of(
                        ai.neargo.shop.food.config.FoodBusinessOperationsConfiguration.class))
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(ai.neargo.shop.food.service.CheckGiftService.class)
                        .hasSingleBean(ai.neargo.shop.food.service.CheckRegroupService.class));
    }

    @Test
    void concurrentUpdatesHaveOneWinner() {
        appliedFood();
        withIndustryDatabase(runner()).run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            var mapper = context.getBean(FoodMappers.TableAreaMapper.class);
                            var original = area("A", "race");
                            mapper.insert(original);
                            var first = mapper.selectById(original.getId());
                            var second = mapper.selectById(original.getId());
                            var start = new CountDownLatch(1);
                            try (var pool = Executors.newFixedThreadPool(2)) {
                                var futures = new ArrayList<Future<Integer>>();
                                for (var row : List.of(first, second))
                                    futures.add(
                                            pool.submit(
                                                    () -> {
                                                        DataScopeContext.set(
                                                                DataScopeSpec.of(
                                                                        ScopeDim.MERCHANT,
                                                                        Set.of("A")));
                                                        try {
                                                            if (!start.await(5, TimeUnit.SECONDS))
                                                                throw new IllegalStateException(
                                                                        "race timeout");
                                                            return new TransactionTemplate(
                                                                            context.getBean(
                                                                                    PlatformTransactionManager
                                                                                            .class))
                                                                    .execute(
                                                                            status -> {
                                                                                row.setName(
                                                                                        "race-winner");
                                                                                return mapper
                                                                                        .updateById(
                                                                                                row);
                                                                            });
                                                        } finally {
                                                            DataScopeContext.clear();
                                                        }
                                                    }));
                                start.countDown();
                                assertThat(
                                                futures.get(0).get(10, TimeUnit.SECONDS)
                                                        + futures.get(1).get(10, TimeUnit.SECONDS))
                                        .isOne();
                            }
                            assertThat(mapper.selectById(original.getId()).getVersion())
                                    .isEqualTo(1);
                        });
    }

    @Test
    void missingOutboxUniquenessBlocksReadiness() {
        appliedFood();
        sql.execute("ALTER TABLE sys_outbox DROP INDEX uk_sys_outbox_source");
        assertThat(
                        initialize(FoodProperties.MigrationMode.VALIDATE)
                                .missingCapabilities())
                .contains("sys_outbox.unique(source_system,source_event_no)");
    }

    @Test
    void rejectUntrackedFoodTables() {
        sql.execute("CREATE TABLE fnb_table_area(id BIGINT)");
        assertThatThrownBy(() -> validator.initialize(source, FoodProperties.MigrationMode.MIGRATE))
                .hasMessageContaining("untracked");
        assertThat(tableExists("fnb_flyway_history")).isFalse();
    }

    @Test
    void validateNeverCreatesHistory() {
        assertThatThrownBy(
                        () -> validator.initialize(source, FoodProperties.MigrationMode.VALIDATE))
                .hasMessageContaining("missing fnb_flyway_history");
        assertThat(tableExists("fnb_flyway_history")).isFalse();
    }

    @Test
    void rejectPendingHistory() {
        appliedFood();
        sql.execute("DELETE FROM fnb_flyway_history WHERE version='1'");
        assertThatThrownBy(
                        () -> validator.initialize(source, FoodProperties.MigrationMode.VALIDATE))
                .isInstanceOf(RuntimeException.class);
        assertThat(
                        sql.queryForObject(
                                "SELECT COUNT(*) FROM fnb_flyway_history WHERE version='1'",
                                Integer.class))
                .isZero();
    }

    @Test
    void rejectChecksumDrift() {
        appliedFood();
        sql.execute("UPDATE fnb_flyway_history SET checksum=1 WHERE version='1'");
        assertThatThrownBy(
                        () -> validator.initialize(source, FoodProperties.MigrationMode.VALIDATE))
                .isInstanceOf(RuntimeException.class);
        assertThat(
                        sql.queryForObject(
                                "SELECT checksum FROM fnb_flyway_history WHERE version='1'",
                                Integer.class))
                .isOne();
    }

    @Test
    void rejectFailedHistory() {
        appliedFood();
        sql.execute("UPDATE fnb_flyway_history SET success=0 WHERE version='1'");
        assertThatThrownBy(
                        () -> validator.initialize(source, FoodProperties.MigrationMode.VALIDATE))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void rejectUnknownFutureHistory() {
        appliedFood();
        sql.execute("UPDATE fnb_flyway_history SET version='99' WHERE version='1'");
        assertThatThrownBy(
                        () -> validator.initialize(source, FoodProperties.MigrationMode.VALIDATE))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void rejectPhysicalColumnDrift() {
        appliedFood();
        sql.execute("ALTER TABLE fnb_table_area DROP COLUMN name");
        assertThatThrownBy(
                        () -> validator.initialize(source, FoodProperties.MigrationMode.VALIDATE))
                .hasMessageContaining("fnb_table_area.name");
    }

    @Test
    void channelTableMayBeAbsentButIsStillCheckedWhenPresent() {
        appliedFood();
        sql.execute("ALTER TABLE fnb_menu_channel_binding DROP COLUMN menu_no");
        assertThatThrownBy(() -> initialize(FoodProperties.MigrationMode.VALIDATE))
                .hasMessageContaining("fnb_menu_channel_binding.menu_no");
        sql.execute("DROP TABLE fnb_menu_channel_binding");
        assertThat(initialize(FoodProperties.MigrationMode.VALIDATE).validated()).isTrue();
    }

    /** 外卖平台打开后，渠道防重键在行业库上查；交易库只要结账与退菜那 8 张。 */
    @Test
    void rejectsChannelKeyDriftOnIndustryWhileTradeHoldsItsOwnTables() {
        appliedFood();
        String tradeDatabase = database + "_trade";
        var credentials = (DriverManagerDataSource) source;
        var trade = new DriverManagerDataSource(
                credentials.getUrl() + "_trade", credentials.getUsername(), credentials.getPassword());
        var tradeSql = new JdbcTemplate(trade);
        var adminSql = new JdbcTemplate(admin());
        adminSql.execute("CREATE DATABASE " + tradeDatabase);
        try {
            for (String table : List.of("prd_goods", "ord_pay_group")) {
                tradeSql.execute("CREATE TABLE " + table + " LIKE " + database + "." + table);
            }
            for (String table : FoodTradeTables.NAMES)
                tradeSql.execute("CREATE TABLE " + table + " LIKE " + database + "." + table);
            new JdbcTemplate(industry()).execute(
                    "ALTER TABLE fnb_channel_import_guard DROP INDEX uk_channel_import_guard_import");
            withIndustryDatabase(runnerWithTrade(trade))
                    .withPropertyValues("shop.food.channel.enabled=true")
                    .run(context -> {
                        assertThat(context).hasFailed();
                        assertThat(context.getStartupFailure())
                                .hasStackTraceContaining("fnb_channel_import_guard.unique(tenant_no,entity_no,store_no,import_no)")
                                .satisfies(failure -> assertThat(failure).hasStackTraceContaining("Food prerequisites missing"));
                    });
        } finally {
            adminSql.execute("DROP DATABASE " + tradeDatabase);
        }
    }

    /** 缺表时说清是哪个库的哪张；没打开的功能缺表不算。 */
    @Test
    void missingTablesNameTheirDatabaseAndClosedFeaturesDoNotCount() {
        appliedFood();
        var industry = industry();
        for (String table : List.of("fnb_fee_source_binding", "fnb_check"))
            new JdbcTemplate(industry).execute("DROP TABLE " + table);
        var closed = FoodFeatures.of(new MockEnvironment());
        assertThatThrownBy(() -> validator.initialize(
                        source, source, industry, FoodProperties.MigrationMode.VALIDATE, closed))
                .hasMessage("missing food tables or columns: [industry:fnb_check]");
        for (String one : List.of("fees", "order-fees")) {
            var fees = FoodFeatures.of(new MockEnvironment()
                    .withProperty("shop.food." + one + ".enabled", "true"));
            assertThatThrownBy(() -> validator.initialize(
                            source, source, industry, FoodProperties.MigrationMode.VALIDATE, fees))
                    .hasMessage("missing food tables or columns: [industry:fnb_check, industry:fnb_fee_source_binding]");
        }
        assertThatThrownBy(() -> initialize(FoodProperties.MigrationMode.VALIDATE))
                .hasMessage("missing food tables or columns: [industry:fnb_check, industry:fnb_fee_source_binding]");
    }

    /** 各库按建表脚本建：主库没有餐饮迁移历史，也一样按表核对。 */
    @Test
    void scriptedDatabasesNeedNoFoodMigrationHistory() {
        appliedFood();
        sql.execute("DROP TABLE fnb_flyway_history");
        var ready = initialize(FoodProperties.MigrationMode.VALIDATE);
        assertThat(ready.ready()).isTrue();
        assertThat(ready.version()).isEqualTo("scripted");
        assertThatThrownBy(() -> validator.initialize(source, FoodProperties.MigrationMode.VALIDATE))
                .hasMessageContaining("untracked food tables");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prd_goods", "ord_pay_group"})
    void rejectsMissingTradeFactEvenWhenPrimaryCopyExists(String missingFact) {
        String tradeDatabase = database + "_trade";
        var credentials = (DriverManagerDataSource) source;
        var trade = new DriverManagerDataSource(
                credentials.getUrl() + "_trade", credentials.getUsername(), credentials.getPassword());
        var adminSql = new JdbcTemplate(admin());
        adminSql.execute("CREATE DATABASE " + tradeDatabase);
        try {
            String existingFact = "prd_goods".equals(missingFact) ? "ord_pay_group" : "prd_goods";
            new JdbcTemplate(trade).execute("CREATE TABLE " + existingFact + " LIKE " + database + "." + existingFact);
            runnerWithTrade(trade).run(context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure()).hasRootCauseMessage("missing trade fact: " + missingFact);
            });
        } finally {
            adminSql.execute("DROP DATABASE " + tradeDatabase);
        }
    }

    private ApplicationContextRunner runnerWithTrade(DriverManagerDataSource trade) {
        return runner().withPropertyValues(
                "shop.datasources.trade-probe.url=" + trade.getUrl(),
                "shop.datasources.trade-probe.username=" + trade.getUsername(),
                "shop.datasources.trade-probe.password=" + trade.getPassword(),
                "shop.modules.trade.datasource=trade-probe");
    }

    /**
     * 行业表（{@code ind_store_policy}、{@code fnb_custody*}、{@code fnb_kitchen_event} 等）只在
     * {@code db/n_industry} 里，不在餐饮迁移里；部署也一律单独绑行业句柄。单库夹具不再自带它们，
     * 要就绪就得像部署那样另开一个行业库。
     */
    private DriverManagerDataSource industry() {
        var credentials = (DriverManagerDataSource) source;
        var industry = new DriverManagerDataSource(
                credentials.getUrl() + "_industry", credentials.getUsername(), credentials.getPassword());
        if (industryDatabase == null) {
            new JdbcTemplate(admin()).execute("CREATE DATABASE " + database + "_industry");
            industryDatabase = database + "_industry";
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
                        new ClassPathResource("db/n_industry/V12__fee_source_binding.sql"),
                        new ClassPathResource("db/n_industry/V13__delivery_and_channel.sql"))
                    .execute(industry);
        }
        return industry;
    }

    private FoodSchemaReady initialize(FoodProperties.MigrationMode mode) {
        return validator.initialize(source, source, industry(), mode, FoodFeatures.ALL);
    }

    private ApplicationContextRunner withIndustryDatabase(ApplicationContextRunner contextRunner) {
        var industry = industry();
        return contextRunner.withPropertyValues(
                "shop.datasources.industry-probe.url=" + industry.getUrl(),
                "shop.datasources.industry-probe.username=" + industry.getUsername(),
                "shop.datasources.industry-probe.password=" + industry.getPassword(),
                "shop.modules.industry.datasource=industry-probe");
    }

    @Test
    void missingCoreCapabilitiesBlockMappers() {
        appliedFood();
        sql.execute("DROP TABLE sys_outbox_delivery");
        withIndustryDatabase(runner()).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .hasRootCauseMessage("Food prerequisites missing: [sys_outbox_delivery]");
        });
        assertThat(tableExists("sys_outbox_delivery")).isFalse();
    }

    private boolean tableExists(String name) {
        return sql.queryForObject(
                        "SELECT COUNT(*) FROM information_schema.tables WHERE"
                                + " table_schema=DATABASE() AND table_name=?",
                        Integer.class,
                        name)
                > 0;
    }

    private boolean columnExists(String table, String field) {
        return sql.queryForObject(
                        "SELECT COUNT(*) FROM information_schema.columns WHERE"
                                + " table_schema=DATABASE() AND table_name=? AND column_name=?",
                        Integer.class,
                        table,
                        field)
                > 0;
    }

    private FnbTableArea area(String entity, String code) {
        var area = new FnbTableArea();
        area.setEntityNo(entity);
        area.setAreaNo(code);
        area.setStoreNo("S" + entity);
        area.setCode(code);
        area.setName(code);
        area.setStatus("ACTIVE");
        area.setSortNo(1);
        return area;
    }
}

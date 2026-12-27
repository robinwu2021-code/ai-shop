package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSourceRegistrar;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.PrimaryPersistenceConfiguration;
import ai.neargo.shop.food.config.FoodIndustryTables;
import ai.neargo.shop.food.dto.TableCommands.RecordList;
import ai.neargo.shop.food.dto.ClearCheckReq;
import ai.neargo.shop.food.dto.CombineTablesReq;
import ai.neargo.shop.food.dto.CreateCartReq;
import ai.neargo.shop.food.dto.CreatePolicyReq;
import ai.neargo.shop.food.dto.KitchenContracts.CourseReq;
import ai.neargo.shop.food.dto.RotateTableTokenReq;
import ai.neargo.shop.food.dto.StartDiningSessionReq;
import ai.neargo.shop.food.dto.CreateTableAreaReq;
import ai.neargo.shop.food.dto.CreateTableReq;
import ai.neargo.shop.food.dto.OpenCheckReq;
import ai.neargo.shop.food.dto.SaveCheckSeatsReq;
import ai.neargo.shop.food.dto.TableVO;
import ai.neargo.shop.food.dto.TableVersionReq;
import ai.neargo.shop.food.dto.TransferCheckReq;
import ai.neargo.shop.food.dto.ServiceSlotContracts.ClaimReq;
import ai.neargo.shop.food.dto.ServiceSlotContracts.CreateReq;
import ai.neargo.shop.food.dto.ServiceSlotContracts.SlotVO;
import ai.neargo.shop.food.dto.PublishConfigReq;
import ai.neargo.shop.food.service.BusinessCloseService;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.CheckService;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.ConfigRevisionService;
import ai.neargo.shop.food.service.RecipeService;
import ai.neargo.shop.food.service.ServiceSlotService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.TableService;
import ai.neargo.shop.food.service.impl.CheckServiceImpl;
import ai.neargo.shop.spi.inventory.MaterialCatalogFacts;
import ai.neargo.shop.spi.inventory.MaterialCatalogQueryPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;

import ai.neargo.shop.food.dto.CreateModifierReq;
import ai.neargo.shop.food.dto.ReplaceBundleDefinitionReq;
import ai.neargo.shop.food.dto.BundleGroupInput;
import ai.neargo.shop.food.dto.BundleChoiceInput;
import ai.neargo.shop.food.dto.CreateBundleReq;
import ai.neargo.shop.food.dto.CreateOptionGroupReq;
import ai.neargo.shop.food.dto.ReplaceOptionGroupItemsReq;
import ai.neargo.shop.food.dto.OptionItemInput;
import ai.neargo.shop.food.dto.SelectionRules;
import ai.neargo.shop.food.dto.SaveDishReq;
import ai.neargo.shop.food.dto.DishPresentation;
import ai.neargo.shop.food.dto.MeasurementPolicy;
import ai.neargo.shop.food.dto.CreateMenuReq;
import ai.neargo.shop.food.dto.ReplaceMenuCompositionReq;
import ai.neargo.shop.food.dto.MenuCategoryInput;
import ai.neargo.shop.food.dto.MenuItemInput;
import ai.neargo.shop.food.dto.ReplaceMenuContextsReq;
import ai.neargo.shop.food.dto.MenuContextInput;
import ai.neargo.shop.food.dto.ModifierComponentInput;
import ai.neargo.shop.food.service.BundleService;
import ai.neargo.shop.food.service.CheckBusinessGuardService;
import ai.neargo.shop.food.service.ModifierService;
import ai.neargo.shop.food.service.StationService;
import ai.neargo.shop.food.service.OptionGroupService;
import ai.neargo.shop.food.service.DishService;
import ai.neargo.shop.food.service.MenuService;
import ai.neargo.shop.food.dto.StationContracts.CreateStationReq;
import ai.neargo.shop.food.config.FoodTradeTables;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.Bean;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import tools.jackson.databind.ObjectMapper;

/**
 * 跨域流程的新库测试（TDD-餐饮域迁移新库 AC1）：交易句柄在主库，行业句柄绑到按 {@code db/n_industry} V1–V3
 * 新建的另一个库，两边是两个连接池、两个事务。开台补偿、开台超时扫描、清台补做、并台向前补做在真实分库下跑。
 */
@EnabledIfEnvironmentVariable(named = "FOOD_TEST_DISPOSABLE", matches = "true")
class FoodCrossDomainDatabaseTest {
    /** 随点餐一起搬到行业库的表（V3）。 */
    private static final List<String> ORDER_TABLES = List.of("fnb_table_token", "fnb_guest_session", "fnb_check_cart",
            "fnb_check_cart_item", "fnb_order_batch", "fnb_order_line", "fnb_order_component", "fnb_core_order_binding",
            "fnb_core_line_allocation", "fnb_check", "fnb_seat", "fnb_check_batch_membership",
            "fnb_check_line_membership", "fnb_check_freeze", "fnb_operation_receipt");
    private String base;
    private String user;
    private String password;
    private String primary;
    private String industry;
    private JdbcTemplate admin;
    private JdbcTemplate trade;
    private JdbcTemplate ind;
    /** 发事件是命令的最后一步：打开它，业务和行业库都写完之后才失败。 */
    private static final AtomicBoolean EVENT_DOWN = new AtomicBoolean();

    @BeforeEach
    void databases() {
        String url = System.getenv("FOOD_TEST_JDBC_URL");
        assertThat(url).matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/(?:mysql|information_schema)");
        user = System.getenv().getOrDefault("FOOD_TEST_DB_USER", "root");
        password = System.getenv().getOrDefault("FOOD_TEST_DB_PASSWORD", "");
        base = url.substring(0, url.lastIndexOf('/') + 1);
        primary = "food_xd_it_" + UUID.randomUUID().toString().replace("-", "");
        industry = primary + "_industry";
        admin = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        admin.execute("CREATE DATABASE " + primary);
        admin.execute("CREATE DATABASE " + industry);
        var primarySource = new DriverManagerDataSource(base + primary, user, password);
        var industrySource = new DriverManagerDataSource(base + industry, user, password);
        new ResourceDatabasePopulator(new ClassPathResource("food-primary-fixture.sql")).execute(primarySource);
        Flyway.configure().dataSource(primarySource).table("fnb_flyway_history")
                .locations("classpath:db/industry/food").baselineOnMigrate(true)
                .baselineVersion("0").load().migrate();
        trade = new JdbcTemplate(primarySource);
        for (String table : FoodIndustryTables.NAMES) trade.execute("DROP TABLE IF EXISTS " + table);
        for (String table : FoodIndustryTables.retired()) trade.execute("DROP TABLE IF EXISTS " + table);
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
                .execute(industrySource);
        ind = new JdbcTemplate(industrySource);
        // 主库不留同名表：有谁还从主库读写点餐表，这里就会报缺表。
        for (String table : ORDER_TABLES) trade.execute("DROP TABLE IF EXISTS " + table);
    }

    @AfterEach
    void drop() {
        EVENT_DOWN.set(false);
        admin.execute("DROP DATABASE IF EXISTS " + primary + "_trade");
        admin.execute("DROP DATABASE IF EXISTS " + industry);
        admin.execute("DROP DATABASE IF EXISTS " + primary);
    }

    /** 宿主提供的端口：这里的流程用不到，只为装配起来。 */
    private static final List<Class<?>> HOST_PORTS = List.of(
            ai.neargo.shop.spi.user.StoreCardQueryPort.class,
            ai.neargo.shop.spi.product.industry.SalesQuotaPort.class);

    @SuppressWarnings({"unchecked", "rawtypes"})
    private ApplicationContextRunner runner() {
        var runner = new ApplicationContextRunner();
        for (Class port : HOST_PORTS) runner = runner.withBean(port, () -> org.mockito.Mockito.mock(port));
        return runner
                .withConfiguration(AutoConfigurations.of(foodAutoConfigurations()))
                .withUserConfiguration(PrimaryWithModuleHandles.class)
                .withBean(AuditMetaObjectHandler.class)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withPropertyValues(
                        "shop.food.enabled=true",
                        // 占用补做要认到店单、预订预点和权益事件，这三项默认关
                        "shop.food.service-forms.enabled=true",
                        "shop.food.reservation-preorders.enabled=true",
                        "shop.food.service-entitlements.enabled=true",
                        "spring.datasource.url=" + base + primary,
                        "spring.datasource.username=" + user,
                        "spring.datasource.password=" + password,
                        "shop.modules.industry.datasource=foodIndustryTest",
                        "shop.datasources.foodIndustryTest.url=" + base + industry,
                        "shop.datasources.foodIndustryTest.username=" + user,
                        "shop.datasources.foodIndustryTest.password=" + password);
    }

    /** 餐饮登记的全部自动配置，与应用里装的一样。 */
    private static Class<?>[] foodAutoConfigurations() {
        try (var in = new ClassPathResource(
                "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports").getInputStream()) {
            var names = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).lines()
                    .map(String::trim).filter(line -> line.startsWith("ai.neargo.shop.food.")).toList();
            var classes = new java.util.ArrayList<Class<?>>();
            for (String name : names) classes.add(Class.forName(name));
            return classes.toArray(Class<?>[]::new);
        } catch (java.io.IOException | ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---------------- 场景 ----------------

    private record Store(CheckService checks, CheckServiceImpl impl, TableService tables) {
        TableVO table(String code) {
            return tables.createTable("E", "A", "actor", new CreateTableReq(AREA, code, code, 4, 0, null), code).table();
        }

        OpenCheckReq open(TableVO table, int party) {
            return new OpenCheckReq(List.of(table.tableNo()), party, "PREPAY", null,
                    List.of(new TableVersionReq(table.tableNo(), table.version())), "EXCLUSIVE", List.of(), null);
        }
    }

    private static String AREA;

    private Store store(AssertableApplicationContext c) {
        assertThat(c).hasNotFailed();
        c.getBean(StoreOperationService.class).createPolicy("E", "A", "actor",
                new CreatePolicyReq("UTC", 0, Instant.parse("2026-01-01T00:00:00Z"), "PREPAY", List.of(), null, 0L),
                "policy");
        var tables = c.getBean(TableService.class);
        AREA = tables.createTableArea("E", "A", "actor", new CreateTableAreaReq("H", "大厅", 0), "area").area().areaNo();
        CheckService checks = c.getBean(CheckService.class);
        CheckServiceImpl impl = AopTestUtils.getUltimateTargetObject(checks);
        return new Store(checks, impl, tables);
    }

    private long activeOccupancies(String checkNo) {
        return ind.queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy WHERE check_no=? AND ended_at IS NULL"
                + " AND deleted=0", Long.class, checkNo);
    }

    private String turnover(String tableNo) {
        return ind.queryForObject("SELECT turnover_state FROM fnb_table WHERE table_no=?", String.class, tableNo);
    }

    /** 让预点单这一步写不进去；占台是前一个事务，已经提交的不受影响。 */
    private void failCheckStep(String table, String event) {
        ind.execute("CREATE TRIGGER xd_fail BEFORE " + event + " ON " + table
                + " FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='injected check failure'");
    }

    private void healCheckStep() {
        ind.execute("DROP TRIGGER IF EXISTS xd_fail");
    }

    @Test
    void openingWritesCheckAndOccupancyToTheIndustryDatabaseOnly() {
        runner().run(c -> {
            var s = store(c);
            var t = s.table("T1");
            var check = s.checks().openCheck("E", "A", "actor", s.open(t, 2), "open").check();
            assertThat(ind.queryForObject("SELECT status FROM fnb_check WHERE check_no=?", String.class,
                    check.checkNo())).isEqualTo("OPEN");
            assertThat(activeOccupancies(check.checkNo())).isOne();
            assertThat(turnover(t.tableNo())).isEqualTo("IN_USE");
            assertThat(tableExists(primary, "fnb_table_occupancy")).isFalse();
            assertThat(tableExists(primary, "fnb_check")).isFalse();
        });
    }

    /** 操作记录写在行业库，整桌记录接口从那里读；主库没有这张表。 */
    @Test
    void tableRecordsReadTheReceiptsWrittenToTheIndustryDatabase() {
        runner().run(c -> {
            var s = store(c);
            var before = Instant.now().minusSeconds(5);
            var check = s.checks().openCheck("E", "A", "actor", s.open(s.table("T1"), 2), "open").check();
            assertThat(tableExists(primary, "fnb_operation_receipt")).isFalse();
            assertThat(s.tables().listRecords("E", "A", new RecordList(check.checkNo(), null, null, 1, 20)).records())
                    .singleElement().satisfies(row -> {
                        assertThat(row.action()).isEqualTo("OPEN_CHECK");
                        assertThat(row.actorNo()).isEqualTo("actor");
                        assertThat(row.occurredAt()).isBetween(before, Instant.now().plusSeconds(5));
                    });
        });
    }

    /** 预点单写不进去：先提交的占台被补偿结束，桌台复原；修好后同一请求重放能开成。 */
    @Test
    void openingEndsTheOccupancyWhenTheCheckStepFails() {
        runner().run(c -> {
            var s = store(c);
            var t = s.table("T1");
            var req = s.open(t, 2);
            failCheckStep("fnb_check", "INSERT");
            assertThatThrownBy(() -> s.checks().openCheck("E", "A", "actor", req, "open"));
            healCheckStep();
            assertThat(ind.queryForObject("SELECT COUNT(*) FROM fnb_check", Long.class)).isZero();
            assertThat(ind.queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy WHERE ended_at IS NULL",
                    Long.class)).isZero();
            assertThat(ind.queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy WHERE ended_at IS NOT NULL",
                    Long.class)).isOne();
            assertThat(turnover(t.tableNo())).isNotEqualTo("IN_USE");
            var current = s.tables().getTable("E", "A", t.tableNo()).table();
            var retried = s.checks().openCheck("E", "A", "actor", s.open(current, 2), "open-again").check();
            assertThat(activeOccupancies(retried.checkNo())).isOne();
            assertThat(turnover(t.tableNo())).isEqualTo("IN_USE");
        });
    }

    /** 开台超时扫描：有占台而没有预点单（写预点单前就崩了），超时后结束占台；有预点单的不动。 */
    @Test
    void openingRecoveryEndsOccupancyWhoseCheckWasNeverWritten() {
        runner().run(c -> {
            var s = store(c);
            var t1 = s.table("T1");
            var t2 = s.table("T2");
            var kept = s.checks().openCheck("E", "A", "actor", s.open(t1, 2), "kept").check();
            var lost = s.checks().openCheck("E", "A", "actor", s.open(t2, 2), "lost").check();
            for (String table : List.of("fnb_seat", "fnb_check"))
                ind.update("DELETE FROM " + table + " WHERE check_no=?", lost.checkNo());
            ind.update("UPDATE fnb_table_occupancy SET started_at=UTC_TIMESTAMP(3) - INTERVAL 10 MINUTE");
            assertThat(s.impl().recoverOpenings(Duration.ofMinutes(5), 100)).isOne();
            assertThat(activeOccupancies(lost.checkNo())).isZero();
            assertThat(activeOccupancies(kept.checkNo())).isOne();
            assertThat(turnover(t2.tableNo())).isNotEqualTo("IN_USE");
            assertThat(s.impl().recoverOpenings(Duration.ofMinutes(5), 100)).isZero();
        });
    }

    /** 全部清台以预点单为准：预点单已作废、占台没结束（后一步没做成），清台补做扫描结束它。 */
    @Test
    void closingRecoveryEndsOccupancyOfAVoidedCheck() {
        runner().run(c -> {
            var s = store(c);
            var t1 = s.table("T1");
            var t2 = s.table("T2");
            var open = s.checks().openCheck("E", "A", "actor", s.open(t1, 2), "open").check();
            var voided = s.checks().openCheck("E", "A", "actor", s.open(t2, 2), "void").check();
            ind.update("UPDATE fnb_check SET status='VOID' WHERE check_no=?", voided.checkNo());
            assertThat(s.impl().recoverClosings(100)).isOne();
            assertThat(activeOccupancies(voided.checkNo())).isZero();
            assertThat(activeOccupancies(open.checkNo())).isOne();
            assertThat(turnover(t2.tableNo())).isNotEqualTo("IN_USE");
            assertThat(s.impl().recoverClosings(100)).isZero();
        });
    }

    /** 配方草稿、发布修订、操作记录同在行业库：发布中途失败整笔退回，同一请求重试能做成；主库没有这几张表。 */
    @Test
    void publishingARecipeIsOneIndustryTransaction() {
        var goods = org.mockito.Mockito.mock(GoodsCatalogQueryPort.class);
        org.mockito.Mockito.when(goods.getSku("E", "A", "TEA")).thenReturn(
                new GoodsCatalogQueryPort.SkuIdentityFact("TEA", "G", "E", "A", 0));
        MaterialCatalogQueryPort materials = (entity, ids) -> List.of(new MaterialCatalogQueryPort.MaterialFact(
                "MILK", entity, "牛奶", "KG", 1, "OWN", "BASE_ONLY", "INTEGER_ONLY",
                MaterialCatalogFacts.definitionHash("MILK", entity, "牛奶", "KG", 1, "OWN")));
        runner().withBean(GoodsCatalogQueryPort.class, () -> goods)
                .withBean(MaterialCatalogQueryPort.class, () -> materials)
                .withPropertyValues("shop.food.recipe-publication-enabled=true").run(c -> {
            store(c);
            for (String table : List.of("fnb_recipe", "fnb_recipe_line", "fnb_recipe_adjustment", "fnb_action_log",
                    "fnb_operation_receipt")) assertThat(tableExists(primary, table)).as(table).isFalse();
            var recipes = c.getBean(RecipeService.class);
            String recipe = recipes.createRecipe("E", "A", "actor", RecipeServiceTest.create("TEA", "DEFAULT"),
                    "create").recipe().recipeNo();
            recipes.replaceDefinition("E", "A", recipe, "actor", RecipeServiceTest.definition(0,
                    RecipeServiceTest.line(null, "MILK", "0.1", "KG")), "define");
            var publications = c.getBean(ConfigRevisionService.class);
            var request = new PublishConfigReq(1L, java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC)
                    .truncatedTo(java.time.temporal.ChronoUnit.SECONDS), null);
            failCheckStep("fnb_operation_receipt", "INSERT");
            assertThatThrownBy(() -> publications.publishRecipe("E", "A", recipe, "actor", request, "publish"));
            healCheckStep();
            assertThat(recipes.getRecipe("E", "A", recipe).recipe().status()).isEqualTo("DRAFT");
            assertThat(ind.queryForObject("SELECT COUNT(*) FROM ind_config_revision WHERE config_kind='RECIPE'",
                    Long.class)).isZero();
            publications.publishRecipe("E", "A", recipe, "actor", request, "publish");
            assertThat(recipes.getRecipe("E", "A", recipe).recipe().status()).isEqualTo("ACTIVE");
            assertThat(actions("RECIPE")).containsExactly("CREATE_RECIPE", "REPLACE_RECIPE_DEFINITION",
                    "PUBLISH_RECIPE");
        });
    }

    private List<String> actions(String objectType) {
        return ind.queryForList("SELECT action FROM fnb_operation_receipt WHERE object_type=? ORDER BY id",
                String.class, objectType);
    }

    /** 正常的全部清台：预点单作废，占台结束。 */
    @Test
    void clearingVoidsTheCheckAndEndsTheOccupancy() {
        runner().run(c -> {
            var s = store(c);
            var t = s.table("T1");
            var check = s.checks().openCheck("E", "A", "actor", s.open(t, 2), "open").check();
            var occupancies = ind.queryForList("SELECT occupancy_no FROM fnb_table_occupancy WHERE check_no=?"
                    + " AND ended_at IS NULL", String.class, check.checkNo());
            s.checks().clearCheck("E", "A", check.checkNo(), "actor",
                    new ClearCheckReq(check.version(), "客人离开", null, occupancies), "clear");
            assertThat(ind.queryForObject("SELECT status FROM fnb_check WHERE check_no=?", String.class,
                    check.checkNo())).isNotEqualTo("OPEN");
            assertThat(activeOccupancies(check.checkNo())).isZero();
        });
    }

    /** 并台：占台先挪好；预点单这一步失败不补偿，修好后同一请求重放补上，占台不重复挪。 */
    @Test
    void combiningMovesOccupancyFirstAndTheSameRequestCompletesTheCheckStep() {
        runner().run(c -> {
            var s = store(c);
            var t1 = s.table("T1");
            var t2 = s.table("T2");
            var check = s.checks().openCheck("E", "A", "actor", s.open(t1, 2), "open").check();
            var req = new CombineTablesReq(check.version(),
                    List.of(new TableVersionReq(t2.tableNo(), t2.version())), "并台");
            failCheckStep("fnb_check", "UPDATE");
            assertThatThrownBy(() -> s.checks().combineTables("E", "A", check.checkNo(), "actor", req, "combine"));
            healCheckStep();
            assertThat(activeOccupancies(check.checkNo())).isEqualTo(2);
            assertThat(ind.queryForObject("SELECT version FROM fnb_check WHERE check_no=?", Long.class,
                    check.checkNo())).isEqualTo(check.version());
            var done = s.checks().combineTables("E", "A", check.checkNo(), "actor", req, "combine");
            assertThat(done.operation().status()).isEqualTo("SUCCEEDED");
            assertThat(activeOccupancies(check.checkNo())).isEqualTo(2);
            assertThat(ind.queryForObject("SELECT version FROM fnb_check WHERE check_no=?", Long.class,
                    check.checkNo())).isGreaterThan(check.version());
            assertThat(s.checks().combineTables("E", "A", check.checkNo(), "actor", req, "combine")
                    .operation().operationNo()).isEqualTo(done.operation().operationNo());
        });
    }

    private TableVersionReq version(String tableNo) {
        return new TableVersionReq(tableNo, ind.queryForObject(
                "SELECT version FROM fnb_table WHERE table_no=?", Long.class, tableNo));
    }

    private long checkVersion(String checkNo) {
        return ind.queryForObject("SELECT version FROM fnb_check WHERE check_no=?", Long.class, checkNo);
    }

    private List<String> occupiedTables(String checkNo) {
        return ind.queryForList("SELECT table_no FROM fnb_table_occupancy WHERE check_no=? AND ended_at IS NULL"
                + " AND deleted=0", String.class, checkNo);
    }

    /** 换台：先问预点单能不能动，再挪占台；重放答回原操作。 */
    @Test
    void transferringMovesTheOccupancyAndBumpsTheCheck() {
        runner().run(c -> {
            var s = store(c);
            var t1 = s.table("T1");
            var t2 = s.table("T2");
            var check = s.checks().openCheck("E", "A", "actor", s.open(t1, 2), "open").check();
            var req = new TransferCheckReq(check.version(), "换到窗边", null, List.of(t2.tableNo()),
                    List.of(version(t1.tableNo()), version(t2.tableNo())));
            var done = s.checks().transferCheck("E", "A", check.checkNo(), "actor", req, "transfer");
            assertThat(done.operation().status()).isEqualTo("SUCCEEDED");
            assertThat(occupiedTables(check.checkNo())).containsExactly(t2.tableNo());
            assertThat(checkVersion(check.checkNo())).isEqualTo(check.version() + 1);
            assertThat(s.checks().transferCheck("E", "A", check.checkNo(), "actor", req, "transfer")).isEqualTo(done);
        });
    }

    /** 改人数、部分清台也先问预点单能不能动。 */
    @Test
    void reseatingAndPartialClearingAskTheCheckFirst() {
        runner().run(c -> {
            var s = store(c);
            var t1 = s.table("T1");
            var t2 = s.table("T2");
            var check = s.checks().openCheck("E", "A", "actor", s.open(t1, 2), "open").check();
            var seated = s.checks().saveSeats("E", "A", check.checkNo(), "actor",
                    new SaveCheckSeatsReq(check.version(), 3, List.of(), "加人"), "seats").check();
            assertThat(seated.partySize()).isEqualTo(3);
            s.checks().combineTables("E", "A", check.checkNo(), "actor",
                    new CombineTablesReq(seated.version(), List.of(version(t2.tableNo())), "并台"), "combine");
            var occupancy = ind.queryForList("SELECT occupancy_no FROM fnb_table_occupancy WHERE check_no=?"
                    + " AND table_no=? AND ended_at IS NULL", String.class, check.checkNo(), t2.tableNo());
            s.checks().clearCheck("E", "A", check.checkNo(), "actor",
                    new ClearCheckReq(checkVersion(check.checkNo()), "撤一桌", null, occupancy), "clear");
            assertThat(occupiedTables(check.checkNo())).containsExactly(t1.tableNo());
            assertThat(ind.queryForObject("SELECT status FROM fnb_check WHERE check_no=?", String.class,
                    check.checkNo())).isEqualTo("OPEN");
        });
    }

    /** 预点单被冻结时，三种桌台改动都拒绝，且不留痕迹。 */
    @Test
    void frozenCheckRefusesEveryTableChange() {
        runner().run(c -> {
            var s = store(c);
            var t1 = s.table("T1");
            var t2 = s.table("T2");
            var check = s.checks().openCheck("E", "A", "actor", s.open(t1, 2), "open").check();
            freeze(check.checkNo());
            DiningSessionTest.code(() -> s.checks().transferCheck("E", "A", check.checkNo(), "actor",
                    new TransferCheckReq(check.version(), "换台", null, List.of(t2.tableNo()),
                            List.of(version(t1.tableNo()), version(t2.tableNo()))), "transfer"), ErrorCode.CONFLICT);
            DiningSessionTest.code(() -> s.checks().combineTables("E", "A", check.checkNo(), "actor",
                    new CombineTablesReq(check.version(), List.of(version(t2.tableNo())), "并台"), "combine"), ErrorCode.CONFLICT);
            DiningSessionTest.code(() -> s.checks().saveSeats("E", "A", check.checkNo(), "actor",
                    new SaveCheckSeatsReq(check.version(), 3, List.of(), "加人"), "seats"), ErrorCode.CONFLICT);
            assertThat(occupiedTables(check.checkNo())).containsExactly(t1.tableNo());
            assertThat(checkVersion(check.checkNo())).isEqualTo(check.version());
            assertThat(ind.queryForObject("SELECT COUNT(*) FROM fnb_table_operation", Long.class)).isZero();
        });
    }

    /** 问过「能动」之后才被冻结：桌台事务里再核对时拒绝，不留痕迹。 */
    @Test
    void checkFrozenAfterAskingRefusesEveryTableChange() {
        runner().run(c -> {
            var s = store(c);
            var t1 = s.table("T1");
            var t2 = s.table("T2");
            var check = s.checks().openCheck("E", "A", "actor", s.open(t1, 2), "open").check();
            var real = c.getBean(CheckBusinessGuardService.class);
            CheckServiceImpl impl = AopTestUtils.getUltimateTargetObject(s.checks());
            impl.setBusinessGuard((CheckBusinessGuardService) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {CheckBusinessGuardService.class}, (proxy, method, args) -> {
                        try {
                            var result = method.invoke(real, args);
                            if (method.getName().equals("admitTableChange")) freeze(check.checkNo());
                            return result;
                        } catch (InvocationTargetException refused) {
                            throw refused.getCause();
                        }
                    }));
            for (Runnable change : List.<Runnable>of(
                    () -> s.checks().transferCheck("E", "A", check.checkNo(), "actor",
                            new TransferCheckReq(check.version(), "换台", null, List.of(t2.tableNo()),
                                    List.of(version(t1.tableNo()), version(t2.tableNo()))), "transfer"),
                    () -> s.checks().combineTables("E", "A", check.checkNo(), "actor",
                            new CombineTablesReq(check.version(), List.of(version(t2.tableNo())), "并台"), "combine"),
                    () -> s.checks().saveSeats("E", "A", check.checkNo(), "actor",
                            new SaveCheckSeatsReq(check.version(), 3, List.of(), "加人"), "seats"))) {
                DiningSessionTest.code(change::run, ErrorCode.CONFLICT);
                assertThat(ind.update("DELETE FROM fnb_check_freeze")).isOne();
            }
            assertThat(occupiedTables(check.checkNo())).containsExactly(t1.tableNo());
            assertThat(checkVersion(check.checkNo())).isEqualTo(check.version());
            assertThat(ind.queryForObject("SELECT COUNT(*) FROM fnb_table_operation", Long.class)).isZero();
        });
    }

    private void freeze(String checkNo) {
        ind.update("INSERT INTO fnb_check_freeze(entity_no,created_at,created_by,updated_at,updated_by,store_no,"
                + "freeze_no,check_no,active_check_no,source_hash,status,reason)"
                + " VALUES('E',NOW(3),'actor',NOW(3),'actor','A','FREEZE',?,?,REPEAT('0',64),'ACTIVE','结帐')",
                checkNo, checkNo);
    }

    private SlotVO slot(AssertableApplicationContext c, TransactionTemplate tradeTx) {
        return tradeTx.execute(t -> c.getBean(ServiceSlotService.class).create("E", "A", "actor",
                new CreateReq(Instant.parse("2099-01-01T12:00:00Z"), Instant.parse("2099-01-01T13:00:00Z"),
                        Instant.parse("2099-01-01T10:00:00Z"), Instant.parse("2099-01-01T11:00:00Z"),
                        new BigDecimal("2.000000"), "PORTION"), "slot"));
    }

    /**
     * 时段预占先在行业库提交；调用方的订单事务回滚时由回滚补偿撤回（TDD §6「时段容量」已知缺口 ①）。
     * 两库分开时预占不会随订单事务一起回滚，留不留下预占全看补偿。
     */
    @Test
    void capacityReservationIsReleasedWhenTheTradeTransactionRollsBack() {
        runner().run(c -> {
            store(c);
            var tradeTx = new TransactionTemplate(
                    c.getBean("transactionManager", PlatformTransactionManager.class));
            var slots = c.getBean(ServiceSlotService.class);
            var slot = slot(c, tradeTx);
            assertThatThrownBy(() -> tradeTx.execute(t -> {
                slots.reserve("E", "A", "actor", new ClaimReq(slot.slotNo(), "CART-RB", BigDecimal.ONE), "rb");
                throw new IllegalStateException("order failed");
            })).hasMessage("order failed");
            assertThat(ind.queryForObject("SELECT COUNT(*) FROM fnb_capacity_claim WHERE source_no='CART-RB'"
                    + " AND status='RESERVED'", Long.class)).isZero();
            assertThat(ind.queryForObject("SELECT reserved_qty FROM fnb_service_slot WHERE slot_no=?",
                    BigDecimal.class, slot.slotNo())).isZero();
            // 反证：订单事务提交时预占留在行业库。
            tradeTx.execute(t -> slots.reserve("E", "A", "actor",
                    new ClaimReq(slot.slotNo(), "CART-OK", BigDecimal.ONE), "ok"));
            assertThat(ind.queryForObject("SELECT COUNT(*) FROM fnb_capacity_claim WHERE source_no='CART-OK'"
                    + " AND status='RESERVED'", Long.class)).isOne();
            assertThat(ind.queryForObject("SELECT reserved_qty FROM fnb_service_slot WHERE slot_no=?",
                    BigDecimal.class, slot.slotNo())).isEqualByComparingTo("1");
            assertThat(tableExists(primary, "fnb_capacity_claim")).isFalse();
        });
    }

    /** 一张已接单的批次（只填 NOT NULL 列）。 */
    private void acceptedBatch(String batch, String cart) {
        ind.update("INSERT INTO fnb_order_batch (entity_no,created_at,created_by,updated_at,updated_by,batch_no,store_no,"
                + "request_key,request_hash,source,operator_no,status,frozen_request,cart_no,cart_version,quote_ref,"
                + "quote_hash,business_date,policy_no,fulfillment,pay_mode,actor_realm,quota_claim_refs) VALUES ('E',"
                + "UTC_TIMESTAMP(3),'actor',UTC_TIMESTAMP(3),'actor',?,'A',?,REPEAT('h',64),'STAFF','actor','ACCEPTED',"
                + "'{}',?,0,'Q',REPEAT('q',64),'2099-01-01','P','PICKUP','PREPAY','MERCHANT','[]')", batch, batch, cart);
    }

    private String claimState(String cart) {
        return ind.queryForObject("SELECT CONCAT(status,'/',COALESCE(batch_no,'-')) FROM fnb_capacity_claim"
                + " WHERE source_no=?", String.class, cart);
    }

    /**
     * 接单后在行业库确认消耗、绑批次、建定时出品单，三步同库：要么都成、要么都不成。中途失败（这里让建出品单失败）时
     * 容量须仍是「预占、未绑批次」，下一轮 {@code recoverBindings} 才认得出来补做；
     * 原来消耗先单独提交，失败后停在「已消耗、未绑批次」，补做扫描只看预占，定时单永远不下厨。
     */
    @Test
    void bindingRecoveryIsAtomicAcrossConsumeBindAndScheduledDispatch() {
        runner().run(c -> {
            store(c);
            var tradeTx = new TransactionTemplate(
                    c.getBean("transactionManager", PlatformTransactionManager.class));
            var slots = c.getBean(ServiceSlotService.class);
            var slot = slot(c, tradeTx);
            tradeTx.execute(t -> slots.reserve("E", "A", "actor",
                    new ClaimReq(slot.slotNo(), "CART-B", BigDecimal.ONE), "bind"));
            ind.update("UPDATE fnb_capacity_claim SET created_at=created_at - INTERVAL 10 MINUTE WHERE source_no='CART-B'");
            acceptedBatch("BATCH-B", "CART-B");
            var impl = (ai.neargo.shop.food.service.impl.ServiceSlotServiceImpl) AopTestUtils.getUltimateTargetObject(slots);
            ind.execute("CREATE TRIGGER xd_kitchen_fail BEFORE INSERT ON fnb_kitchen_ticket FOR EACH ROW"
                    + " SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='injected kitchen failure'");
            impl.recoverBindings(10);
            assertThat(claimState("CART-B")).isEqualTo("RESERVED/-");
            assertThat(ind.queryForObject("SELECT consumed_qty FROM fnb_service_slot WHERE slot_no=?",
                    BigDecimal.class, slot.slotNo())).isZero();
            ind.execute("DROP TRIGGER xd_kitchen_fail");
            assertThat(impl.recoverBindings(10)).isOne();
            assertThat(claimState("CART-B")).isEqualTo("CONSUMED/BATCH-B");
            assertThat(ind.queryForObject("SELECT COUNT(*) FROM fnb_kitchen_ticket WHERE batch_no='BATCH-B'"
                    + " AND status='SCHEDULED'", Long.class)).isOne();
        });
    }

    private void cart(String cart, String status) {
        ind.update("INSERT INTO fnb_check_cart (entity_no,created_at,created_by,updated_at,updated_by,cart_no,store_no,"
                + "status,order_source,fulfillment) VALUES ('E',UTC_TIMESTAMP(3),'actor',UTC_TIMESTAMP(3),'actor',?,'A',?,"
                + "'WAITER','PICKUP')", cart, status);
    }

    /**
     * 按来源释放预占（TDD「已知缺口 ②」，含审查方案 3.3 的 RESERVED 回收）：订单域那边来源已结束、或建来源的订单事务
     * 回滚了而回滚补偿没跑到的预占，补做扫描按来源判断后释放；来源还活着的、店员手工按任意来源号预占的不动。
     */
    @Test
    void reservationRecoveryReleasesClaimsWhoseSourceEndedOrNeverCommitted() {
        runner().run(c -> {
            store(c);
            var tradeTx = new TransactionTemplate(
                    c.getBean("transactionManager", PlatformTransactionManager.class));
            var slots = c.getBean(ServiceSlotService.class);
            var slot = tradeTx.execute(t -> slots.create("E", "A", "actor",
                    new CreateReq(Instant.parse("2099-01-01T12:00:00Z"), Instant.parse("2099-01-01T13:00:00Z"),
                            Instant.parse("2099-01-01T10:00:00Z"), Instant.parse("2099-01-01T11:00:00Z"),
                            new BigDecimal("20.000000"), "ORDER"), "big"));
            var sources = List.of("FCRTMISSING", "FCRTCLOSED", "FCRTOPEN", "FCRTPREORDER", "FCRTORDERED",
                    "FSFMCANCELLED", "FSFMBOOKED", "FSEEKNOEVENT", "FSEEKEXTENDED", "MANUAL-1");
            for (String source : sources)
                tradeTx.execute(t -> slots.reserve("E", "A", "actor",
                        new ClaimReq(slot.slotNo(), source, BigDecimal.ONE), "k-" + source));
            cart("FCRTCLOSED", "CLOSED");
            cart("FCRTOPEN", "OPEN");
            cart("FCRTPREORDER", "OPEN");
            cart("FCRTORDERED", "CLOSED");
            acceptedBatch("BATCH-O", "FCRTORDERED");
            ind.update("INSERT INTO fnb_reservation_preorder (entity_no,created_at,created_by,updated_at,updated_by,"
                    + "store_no,preorder_no,reservation_no,status,cutoff_at,selection_snapshot,cart_no) VALUES ('E',"
                    + "UTC_TIMESTAMP(3),'actor',UTC_TIMESTAMP(3),'actor','A','FRPO1','RSV1','CANCELLED','2099-01-01',"
                    + "'[]','FCRTPREORDER')");
            for (var form : List.of(List.of("FSFMCANCELLED", "CANCELLED"), List.of("FSFMBOOKED", "BOOKED"),
                    List.of("FSFMEXTENDED", "LEFT")))
                trade.update("INSERT INTO fnb_service_form (entity_no,store_no,created_at,updated_at,created_by,updated_by,"
                        + "form_no,kind,status,guaranteed_persons,starts_at,ends_at,max_entries_per_person) VALUES ('E','A',"
                        + "UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),'actor','actor',?,'NORMAL',?,2,'2099-01-01 12:00:00',"
                        + "'2099-01-01 13:00:00',1)", form.get(0), form.get(1));
            // 延长已提交：到店单已延到时段末、行业库有延长事件 → 确认消耗。
            ind.update("INSERT INTO fnb_service_entitlement_event (tenant_no,entity_no,store_no,event_no,form_no,event_kind,"
                    + "quantity,quote_no,quote_hash,evidence_snapshot,actor_no,reason,created_at) VALUES ('MAIN','E','A',"
                    + "'FSEEKEXTENDED','FSFMEXTENDED','EXTEND',2,'Q','h','[]','actor','extend',UTC_TIMESTAMP(3))");
            var impl = (ai.neargo.shop.food.service.impl.ServiceSlotServiceImpl) AopTestUtils.getUltimateTargetObject(slots);
            // 宽限期内的不动（建来源的订单事务可能还没提交）。
            assertThat(impl.recoverReservations(Duration.ofMinutes(5), 50)).isZero();
            ind.update("UPDATE fnb_capacity_claim SET updated_at=updated_at - INTERVAL 10 MINUTE");
            assertThat(impl.recoverReservations(Duration.ofMinutes(5), 50)).isEqualTo(6);
            var released = ind.queryForList("SELECT source_no FROM fnb_capacity_claim WHERE status='RELEASED'"
                    + " ORDER BY source_no", String.class);
            assertThat(released).containsExactly("FCRTCLOSED", "FCRTMISSING", "FCRTPREORDER", "FSEEKNOEVENT",
                    "FSFMCANCELLED");
            assertThat(ind.queryForObject("SELECT reserved_qty FROM fnb_service_slot WHERE slot_no=?",
                    BigDecimal.class, slot.slotNo())).isEqualByComparingTo("4");
            assertThat(ind.queryForObject("SELECT status FROM fnb_capacity_claim WHERE source_no='FSEEKEXTENDED'",
                    String.class)).isEqualTo("CONSUMED");
            assertThat(ind.queryForObject("SELECT consumed_qty FROM fnb_service_slot WHERE slot_no=?",
                    BigDecimal.class, slot.slotNo())).isEqualByComparingTo("1");
            assertThat(impl.recoverReservations(Duration.ofMinutes(5), 50)).isZero();
        });
    }

    /**
     * 已消耗、批次已取消、未到下达时刻的容量（TDD「跨库拆步收尾」第 7 项余下的一条）：取消在订单域先提交，
     * 释放已消耗容量挂在提交后，那一步没跑到时容量一直算已消耗。补做扫描按订单域批次状态释放；
     * 已过下达时刻的（出品窗口已用掉）、批次还活着的不动。
     */
    /**
     * Q3 方案 A：订单侧（主库事务）不再锁行业库的门店策略行。行业库分库后那把锁跨库、本来就串不住，
     * 还会让订单侧去等行业事务；改为只靠限售规则行与认领行的锁。
     */
    @Test
    void orderSideQuotaTransitionDoesNotWaitForTheIndustryStorePolicyLock() throws Exception {
        runner().run(c -> {
            store(c);
            var mainTx = new TransactionTemplate(c.getBean("transactionManager", PlatformTransactionManager.class));
            var quotas = c.getBean(ai.neargo.shop.food.service.SalesQuotaClaimService.class);
            try (var holder = new DriverManagerDataSource(base + industry, user, password).getConnection()) {
                holder.setAutoCommit(false);
                try (var lock = holder.prepareStatement(
                        "SELECT id FROM ind_store_policy WHERE entity_no='E' AND store_no='A' FOR UPDATE")) {
                    assertThat(lock.executeQuery().next()).isTrue();
                }
                var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
                try {
                    var released = pool.submit(() -> mainTx.execute(t -> quotas.release("E", "A", "BATCH-Q3")));
                    assertThat(released.get(5, java.util.concurrent.TimeUnit.SECONDS)).isEmpty();
                } finally {
                    holder.rollback();
                    pool.shutdownNow();
                }
            }
        });
    }

    @Test
    void cancelledBatchRecoveryReleasesConsumedCapacityBeforeDispatch() {
        runner().run(c -> {
            store(c);
            var tradeTx = new TransactionTemplate(
                    c.getBean("transactionManager", PlatformTransactionManager.class));
            var slots = c.getBean(ServiceSlotService.class);
            var future = slot(c, tradeTx);
            var past = tradeTx.execute(t -> slots.create("E", "A", "actor",
                    new CreateReq(Instant.parse("2099-01-02T12:00:00Z"), Instant.parse("2099-01-02T13:00:00Z"),
                            Instant.parse("2099-01-02T10:00:00Z"), Instant.parse("2099-01-02T11:00:00Z"),
                            new BigDecimal("2.000000"), "PORTION"), "slot-past"));
            for (var claim : List.of(List.of(future.slotNo(), "CART-X"), List.of(future.slotNo(), "CART-L"),
                    List.of(past.slotNo(), "CART-P")))
                tradeTx.execute(t -> slots.reserve("E", "A", "actor",
                        new ClaimReq(claim.get(0), claim.get(1), BigDecimal.ONE), "k-" + claim.get(1)));
            ind.update("UPDATE fnb_capacity_claim SET created_at=created_at - INTERVAL 10 MINUTE");
            acceptedBatch("BATCH-X", "CART-X");
            acceptedBatch("BATCH-L", "CART-L");
            acceptedBatch("BATCH-P", "CART-P");
            var impl = (ai.neargo.shop.food.service.impl.ServiceSlotServiceImpl) AopTestUtils.getUltimateTargetObject(slots);
            assertThat(impl.recoverBindings(10)).isEqualTo(3);
            // 取消在订单域提交了，提交后的释放没跑到；CART-P 的时段已过下达时刻。
            ind.update("UPDATE fnb_order_batch SET status='CANCELLED' WHERE batch_no IN ('BATCH-X','BATCH-P')");
            ind.update("UPDATE fnb_service_slot SET order_cutoff_at='2000-01-01 10:00:00',dispatch_at='2000-01-01 11:00:00',"
                    + "starts_at='2000-01-01 12:00:00',ends_at='2000-01-01 13:00:00' WHERE slot_no=?", past.slotNo());
            // 宽限期内的不动（取消提交后的释放可能正在跑）。
            assertThat(impl.recoverCancelledConsumptions(Duration.ofMinutes(5), 50)).isZero();
            ind.update("UPDATE fnb_capacity_claim SET updated_at=updated_at - INTERVAL 10 MINUTE");
            assertThat(impl.recoverCancelledConsumptions(Duration.ofMinutes(5), 50)).isOne();
            assertThat(claimState("CART-X")).isEqualTo("RELEASED/BATCH-X");
            assertThat(claimState("CART-L")).isEqualTo("CONSUMED/BATCH-L");
            assertThat(claimState("CART-P")).isEqualTo("CONSUMED/BATCH-P");
            assertThat(ind.queryForObject("SELECT consumed_qty FROM fnb_service_slot WHERE slot_no=?",
                    BigDecimal.class, future.slotNo())).isEqualByComparingTo("1");
            assertThat(impl.recoverCancelledConsumptions(Duration.ofMinutes(5), 50)).isZero();
        });
    }

    // ---------------- 三个库分开时的配置发布 ----------------

    private record Draft(String table, String key, String number, long version) {}

    /** 商品与交易表搬到第三个库，主库、行业库都不留。 */
    private JdbcTemplate splitTrade() {
        String database = primary + "_trade";
        admin.execute("CREATE DATABASE " + database);
        var split = new JdbcTemplate(new DriverManagerDataSource(base + database, user, password));
        var tables = new java.util.TreeSet<>(FoodTradeTables.NAMES);
        tables.addAll(FoodIndustryTables.OPTIONAL);
        tables.add("ord_pay_group");
        for (String table : tables) {
            split.execute("CREATE TABLE " + table + " LIKE " + primary + "." + table);
            trade.execute("DROP TABLE " + table);
        }
        trade.execute("DROP TABLE prd_goods");
        ProductTables.create(split);
        ProductTables.goods(split, "E", "G");
        return split;
    }

    private ApplicationContextRunner splitRunner() {
        var json = new ObjectMapper();
        var goods = org.mockito.Mockito.mock(GoodsCatalogQueryPort.class);
        org.mockito.Mockito.when(goods.getSku(org.mockito.ArgumentMatchers.eq("E"),
                org.mockito.ArgumentMatchers.eq("A"), org.mockito.ArgumentMatchers.anyString())).thenAnswer(call ->
                new GoodsCatalogQueryPort.SkuIdentityFact(call.getArgument(2), "G", "E", "A", 0));
        org.mockito.Mockito.when(goods.getGoods("E", "A", "G")).thenReturn(json.readValue("""
                {"goodsNo":"G","entityNo":"E","storeNo":"A","title":"茶","cover":"cover","baseOnSale":true,
                 "auditStatus":"APPROVED","version":0,"skus":[{"skuNo":"TEA","spec":"杯","version":0}]}
                """, GoodsCatalogQueryPort.GoodsFact.class));
        return runner().withBean(GoodsCatalogQueryPort.class, () -> goods).withUserConfiguration(TradePorts.class)
                .withPropertyValues(
                        "shop.food.bundle-publication-enabled=true",
                        "shop.food.menu-publication-enabled=true",
                        "shop.food.station-publication-enabled=true",
                        "shop.modules.trade.datasource=foodTradeTest",
                        "shop.modules.product.datasource=foodTradeTest",
                        "shop.datasources.foodTradeTest.url=" + base + primary + "_trade",
                        "shop.datasources.foodTradeTest.username=" + user,
                        "shop.datasources.foodTradeTest.password=" + password);
    }

    private static PublishConfigReq now(long version) {
        return new PublishConfigReq(version, java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC)
                .truncatedTo(java.time.temporal.ChronoUnit.SECONDS), null);
    }

    private static Object publish(ConfigRevisionService service, String kind, String number, PublishConfigReq req,
            String key) {
        return switch (kind) {
            case "MENU" -> service.publishMenu("E", "A", number, "actor", req, key);
            case "OPTION_GROUP" -> service.publishOptionGroup("E", "A", number, "actor", req, key);
            case "STATION" -> service.publishStation("E", "A", number, "actor", req, key);
            case "BUNDLE" -> service.publishBundle("E", "A", number, "actor", req, key);
            case "MODIFIER" -> service.publishModifier("E", "A", number, "actor", req, key);
            default -> throw new IllegalArgumentException(kind);
        };
    }

    private static String modifier(AssertableApplicationContext c, String key) {
        return c.getBean(ModifierService.class).createModifier("E", "A", "actor",
                new CreateModifierReq("珍珠", "ADDON", "PEARL", List.of()), key).configNo();
    }

    private static ReplaceBundleDefinitionReq bundle(long version, String name) {
        return new ReplaceBundleDefinitionReq(version,
                List.of(new BundleGroupInput("G1", name, BigDecimal.ONE, BigDecimal.TEN, "BASE", 0)),
                List.of(new BundleChoiceInput("C1", "G1", "SIDE", BigDecimal.ONE, "DIFF_BASE", BigDecimal.ZERO,
                        BigDecimal.ZERO, BigDecimal.TEN, 0)));
    }

    private static Draft draft(AssertableApplicationContext c, String kind) {
        switch (kind) {
            case "MODIFIER" -> {
                return new Draft("prd_spec_dim", "dim_no", modifier(c, "new"), 0);
            }
            case "BUNDLE" -> {
                var bundles = c.getBean(BundleService.class);
                bundles.createBundle("E", "A", "actor", new CreateBundleReq("MEAL"), "new");
                bundles.replaceDefinition("E", "A", "MEAL", "actor", bundle(0, "配餐"), "define");
                return new Draft("prd_spec_dim", "dim_no", "MEAL", 1);
            }
            case "STATION" -> {
                return new Draft("fnb_station", "station_no", c.getBean(StationService.class).createStation("E", "A",
                        "actor", new CreateStationReq("水吧", "BAR"), "new").configNo(), 0);
            }
            case "OPTION_GROUP" -> {
                String addon = modifier(c, "addon");
                publish(c.getBean(ConfigRevisionService.class), "MODIFIER", addon, now(0), "addon-publish");
                var options = c.getBean(OptionGroupService.class);
                String group = options.createOptionGroup("E", "A", "actor",
                        new CreateOptionGroupReq("小料", BigDecimal.ZERO, BigDecimal.ONE), "new").configNo();
                options.replaceOptionGroupItems("E", "A", group, "actor", new ReplaceOptionGroupItemsReq(0L,
                        List.of(new OptionItemInput("I", "MODIFIER", null, addon, BigDecimal.ZERO, BigDecimal.ONE,
                                BigDecimal.ZERO, 0)), List.of(), new SelectionRules(List.of(), List.of())), "items");
                return new Draft("prd_spec_dim", "dim_no", group, 1);
            }
            case "MENU" -> {
                c.getBean(DishService.class).saveDish("E", "A", "G", "actor", new SaveDishReq("SINGLE", 0,
                        new DishPresentation("茶", List.of(), List.of(), List.of(), List.of()),
                        new MeasurementPolicy("EA", "COUNT", 0, null), null), "dish");
                var menus = c.getBean(MenuService.class);
                String menu = menus.createMenu("E", "A", "actor",
                        new CreateMenuReq("午餐", "TIME", "UTC", 0, null), "new").configNo();
                menus.replaceComposition("E", "A", menu, "actor", new ReplaceMenuCompositionReq("COMPOSITION", 0L,
                        List.of(new MenuCategoryInput(null, "茶", 0, List.of(new MenuItemInput(null, "G", 0, true,
                                "EXPLICIT", List.of("TEA"), "INHERIT", List.of(), List.of()))))), "items");
                menus.replaceContexts("E", "A", menu, "actor", new ReplaceMenuContextsReq("CONTEXT", 1L,
                        List.of(new MenuContextInput("POS", "DINE_IN", null, null))), "contexts");
                return new Draft("prd_store_catalog", "catalog_no", menu, 2);
            }
            default -> throw new IllegalArgumentException(kind);
        }
    }

    private List<String> revisions(String kind, String number) {
        return ind.queryForList("SELECT CONCAT(revision_index,':',status) FROM ind_config_revision "
                + "WHERE config_kind=? AND policy_no=? ORDER BY revision_index", String.class, kind, number);
    }

    private long publishReceipts(String kind, String number) {
        return ind.queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt WHERE object_type=? AND object_no=? "
                + "AND action=?", Long.class, kind, number, "PUBLISH_" + kind);
    }

    /** 五类配置各走一遍：最后一步失败，草稿、修订、记录都退回，同一请求重试能做成。 */
    @ParameterizedTest
    @ValueSource(strings = {"MENU", "OPTION_GROUP", "STATION", "BUNDLE", "MODIFIER"})
    void aFailedPublicationLeavesNoRevisionAndTheSameRequestCanRetry(String kind) {
        var split = splitTrade();
        splitRunner().run(c -> {
            store(c);
            var draft = draft(c, kind);
            var drafts = "STATION".equals(kind) ? ind : split;
            String version = "SELECT MAX(version) FROM " + draft.table() + " WHERE " + draft.key() + "=?";
            long before = drafts.queryForObject(version, Long.class, draft.number());
            var service = c.getBean(ConfigRevisionService.class);
            var request = now(draft.version());

            EVENT_DOWN.set(true);
            assertThatThrownBy(() -> publish(service, kind, draft.number(), request, "publish"))
                    .hasMessage("injected event failure");
            EVENT_DOWN.set(false);
            assertThat(drafts.queryForObject(version, Long.class, draft.number())).isEqualTo(before);
            assertThat(revisions(kind, draft.number())).isEmpty();
            assertThat(publishReceipts(kind, draft.number())).isZero();

            failCheckStep("fnb_operation_receipt", "INSERT");
            assertThatThrownBy(() -> publish(service, kind, draft.number(), request, "publish"));
            healCheckStep();
            assertThat(drafts.queryForObject(version, Long.class, draft.number())).isEqualTo(before);
            assertThat(revisions(kind, draft.number())).isEmpty();

            publish(service, kind, draft.number(), request, "publish");
            assertThat(drafts.queryForObject(version, Long.class, draft.number())).isGreaterThan(before);
            assertThat(revisions(kind, draft.number())).containsExactly("1:EFFECTIVE");
            assertThat(publishReceipts(kind, draft.number())).isOne();
        });
    }

    /** 进程在修订提交后、草稿提交前断掉：下一次发布取消那条修订，正常往下排号。 */
    @ParameterizedTest
    @ValueSource(strings = {"MENU", "OPTION_GROUP", "BUNDLE", "MODIFIER"})
    void theNextPublicationCancelsTheRevisionLeftByAnInterruptedOne(String kind) {
        var split = splitTrade();
        splitRunner().run(c -> {
            store(c);
            var draft = draft(c, kind);
            var service = c.getBean(ConfigRevisionService.class);
            var rows = split.queryForList("SELECT * FROM " + draft.table() + " WHERE " + draft.key() + "=?",
                    draft.number());
            publish(service, kind, draft.number(), now(draft.version()), "interrupted");
            // 草稿退回发布前的样子，就是交易库那一半没提交的结果
            for (var row : rows) {
                var columns = row.keySet().stream().filter(name -> !"id".equals(name)).toList();
                var values = new java.util.ArrayList<>(columns.stream().map(row::get).toList());
                values.add(row.get("id"));
                split.update("UPDATE " + draft.table() + " SET " + columns.stream().map(name -> name + "=?")
                        .collect(java.util.stream.Collectors.joining(",")) + " WHERE id=?", values.toArray());
            }
            publish(service, kind, draft.number(), now(draft.version()), "again");
            assertThat(revisions(kind, draft.number())).containsExactly("1:CANCELLED", "2:EFFECTIVE");
            assertThat(publishReceipts(kind, draft.number())).isOne();
            assertThat(ind.queryForObject("SELECT previous_revision_no FROM ind_config_revision "
                    + "WHERE config_kind=? AND policy_no=? AND revision_index=2", String.class, kind, draft.number()))
                    .isNull();
            // 做成的发布不受影响：再发一次，上一条照样有效
            publish(service, kind, draft.number(), now(draft.version() + 1), "next");
            assertThat(revisions(kind, draft.number())).containsExactly("1:CANCELLED", "2:EFFECTIVE", "3:EFFECTIVE");
        });
    }

    /** 丙8 重现：业务库在提交那一下失败，数据退回；同一请求重试应当补写，不能回「成功」却没写。 */
    @ParameterizedTest
    @ValueSource(strings = {"DISH", "MENU", "OPTION_GROUP", "BUNDLE", "MODIFIER", "STATION", "AREA", "PUBLISH_MODIFIER"})
    void aCommandLostAtCommitIsWrittenByTheSameRequest(String kind) {
        var split = splitTrade();
        splitRunner().run(c -> {
            store(c);
            String addon = "PUBLISH_MODIFIER".equals(kind) ? modifier(c, "addon") : null;
            var request = now(0);
            var industryKind = java.util.Set.of("STATION", "AREA").contains(kind);
            var db = industryKind ? ind : split;
            String count = switch (kind) {
                case "DISH" -> "SELECT COUNT(*) FROM fnb_operation_receipt WHERE action='CREATE_DISH'";
                case "MENU" -> "SELECT COUNT(*) FROM prd_store_catalog";
                case "OPTION_GROUP" -> "SELECT COUNT(*) FROM prd_spec_dim WHERE scope='MCH_OPTION'";
                case "BUNDLE" -> "SELECT COUNT(*) FROM prd_spec_dim WHERE scope='MCH_BUNDLE'";
                case "MODIFIER" -> "SELECT COUNT(*) FROM prd_spec_dim WHERE scope='MCH_MODIFIER'";
                case "PUBLISH_MODIFIER" -> "SELECT COUNT(*) FROM prd_spec_dim WHERE scope='MCH_MODIFIER' AND version>0";
                case "STATION" -> "SELECT COUNT(*) FROM fnb_station";
                default -> "SELECT COUNT(*) FROM fnb_table_area WHERE name='露台'";
            };
            var target = "DISH".equals(kind) ? ind : db;
            Runnable command = () -> {
                switch (kind) {
                    case "DISH" -> c.getBean(DishService.class).saveDish("E", "A", "G", "actor",
                            new SaveDishReq("SINGLE", 0, new DishPresentation("茶", List.of(), List.of(), List.of(),
                                    List.of()), new MeasurementPolicy("EA", "COUNT", 0, null), null), "lost");
                    case "MENU" -> c.getBean(MenuService.class).createMenu("E", "A", "actor",
                            new CreateMenuReq("午餐", "TIME", "UTC", 0, null), "lost");
                    case "OPTION_GROUP" -> c.getBean(OptionGroupService.class).createOptionGroup("E", "A", "actor",
                            new CreateOptionGroupReq("小料", BigDecimal.ZERO, BigDecimal.ONE), "lost");
                    case "BUNDLE" -> c.getBean(BundleService.class).createBundle("E", "A", "actor",
                            new CreateBundleReq("MEAL"), "lost");
                    case "MODIFIER" -> modifier(c, "lost");
                    case "PUBLISH_MODIFIER" -> publish(c.getBean(ConfigRevisionService.class), "MODIFIER", addon,
                            request, "lost");
                    case "STATION" -> c.getBean(StationService.class).createStation("E", "A", "actor",
                            new CreateStationReq("水吧", "BAR"), "lost");
                    default -> c.getBean(TableService.class).createTableArea("E", "A", "actor",
                            new CreateTableAreaReq("LOST", "露台", 0), "lost");
                }
            };
            loseCommit(c, industryKind ? ModuleDataSources.INDUSTRY_TX_MANAGER : ModuleDataSources.PRODUCT_TX_MANAGER,
                    false);
            assertThatThrownBy(command::run).hasMessage("commit lost");
            assertThat(target.queryForObject(count, Long.class)).as("提交失败后").isZero();
            command.run();
            assertThat(target.queryForObject(count, Long.class)).as("同一请求重试回了成功").isOne();
            if ("DISH".equals(kind)) {
                assertThat(new ObjectMapper().readTree(split.queryForObject(
                        "SELECT industry_ext FROM prd_goods WHERE goods_no='G'", String.class))
                        .path("profile").path("presentation").path("displayName").asString()).isEqualTo("茶");
            }
        });
    }

    /** 发布时真的断线：Spring 判成「结果不明」，回滚补偿不会跑，留下的修订与记录由重试收拾。 */
    @Test
    void aPublicationWhoseConnectionDiesAtCommitIsCancelledByTheSameRequest() {
        var split = splitTrade();
        splitRunner().run(c -> {
            store(c);
            String addon = modifier(c, "addon");
            var request = now(0);
            Runnable command = () -> publish(c.getBean(ConfigRevisionService.class), "MODIFIER", addon, request, "lost");
            String count = "SELECT COUNT(*) FROM prd_spec_dim WHERE scope='MCH_MODIFIER' AND version>0";
            killAtCommit(c, ModuleDataSources.PRODUCT_TX_MANAGER, false);
            assertThatThrownBy(command::run).isNotInstanceOf(ai.neargo.shop.common.BizException.class);
            assertThat(split.queryForObject(count, Long.class)).as("断线后").isZero();
            assertThat(revisions("MODIFIER", addon)).as("断线留下的修订").containsExactly("1:EFFECTIVE");
            command.run();
            assertThat(split.queryForObject(count, Long.class)).as("重试写上了").isOne();
            assertThat(revisions("MODIFIER", addon)).containsExactly("1:CANCELLED", "2:EFFECTIVE");
            assertThat(publishReceipts("MODIFIER", addon)).isOne();
        });
    }

    /** 新建时真的断线，两种结果各走一遍：没写成的重试补上，其实写成的重试回冲突；数据与操作记录都只有一条。 */
    @ParameterizedTest
    @ValueSource(strings = {"MENU", "OPTION_GROUP", "MODIFIER", "BINDING", "RESTRICTION"})
    void aCreationWhoseConnectionDiesAtCommitExistsOnce(String kind) {
        var split = splitTrade();
        splitRunner().withUserConfiguration(RealQuotas.class).run(c -> {
            store(c);
            var menus = c.getBean(MenuService.class);
            var lunch = new CreateMenuReq("午餐", "TIME", "UTC", 0, null);
            String menu = "BINDING".equals(kind) ? menus.createMenu("E", "A", "actor", lunch, "menu").configNo() : null;
            String numbers = switch (kind) {
                case "MENU" -> "SELECT catalog_no FROM prd_store_catalog";
                case "OPTION_GROUP" -> "SELECT dim_no FROM prd_spec_dim WHERE scope='MCH_OPTION'";
                case "MODIFIER" -> "SELECT dim_no FROM prd_spec_dim WHERE scope='MCH_MODIFIER'";
                case "BINDING" -> "SELECT binding_no FROM fnb_menu_channel_binding";
                default -> "SELECT restriction_no FROM prd_sales_quota";
            };
            String action = switch (kind) {
                case "BINDING" -> "CREATE_MENU_CHANNEL_BINDING";
                case "RESTRICTION" -> "CREATE";
                default -> "CREATE_" + kind;
            };
            java.util.function.Consumer<String> command = key -> {
                switch (kind) {
                    case "MENU" -> menus.createMenu("E", "A", "actor", lunch, key);
                    case "OPTION_GROUP" -> c.getBean(OptionGroupService.class).createOptionGroup("E", "A", "actor",
                            new CreateOptionGroupReq("小料", BigDecimal.ZERO, BigDecimal.ONE), key);
                    case "MODIFIER" -> modifier(c, key);
                    case "BINDING" -> c.getBean(ai.neargo.shop.food.service.MenuChannelBindingService.class)
                            .createBinding("E", "A", "actor", new ai.neargo.shop.food.dto.CreateMenuChannelBindingReq(
                                    menu, "DELIVEROO", "ACCOUNT", key), key);
                    default -> c.getBean(ai.neargo.shop.food.service.SalesRestrictionService.class).manage("E", "A",
                            "actor", new ai.neargo.shop.food.dto.SalesRestrictionReq("TEA", "SOLD_OUT", null, null,
                                    null, null, null, null, "sold out", null, null), key);
                }
            };
            killAtCommit(c, ModuleDataSources.PRODUCT_TX_MANAGER, false);
            assertThatThrownBy(() -> command.accept("lost")).isNotInstanceOf(ai.neargo.shop.common.BizException.class);
            assertThat(split.queryForList(numbers, String.class)).as("断线后").isEmpty();
            command.accept("lost");
            var created = split.queryForList(numbers, String.class);
            assertThat(created).as("重试写上了").hasSize(1);
            assertThat(created(action)).as("操作记录").isEqualTo(created);

            split.update("DELETE FROM " + switch (kind) {
                case "MENU" -> "prd_store_catalog";
                case "OPTION_GROUP", "MODIFIER" -> "prd_spec_dim";
                case "BINDING" -> "fnb_menu_channel_binding";
                default -> "prd_sales_quota";
            });
            ind.update("DELETE FROM fnb_operation_receipt WHERE action=?", action);
            killAtCommit(c, ModuleDataSources.PRODUCT_TX_MANAGER, true);
            assertThatThrownBy(() -> command.accept("kept")).isNotInstanceOf(ai.neargo.shop.common.BizException.class);
            var kept = split.queryForList(numbers, String.class);
            assertThat(kept).as("其实写成了").hasSize(1);
            assertThatThrownBy(() -> command.accept("kept"))
                    .isInstanceOfSatisfying(ai.neargo.shop.common.BizException.class, failure ->
                            assertThat(failure.errorCode()).isEqualTo(ai.neargo.shop.common.ErrorCode.CONFLICT));
            assertThat(split.queryForList(numbers, String.class)).isEqualTo(kept);
            assertThat(created(action)).as("真的那条记录还在").isEqualTo(kept);
        });
    }

    private List<String> created(String action) {
        return ind.queryForList("SELECT object_no FROM fnb_operation_receipt WHERE action=?", String.class, action);
    }

    /** 下一次写事务提交前杀掉它那条数据库连接；{@code written} 为真时先真的提交，只是结果回不来。 */
    private void killAtCommit(AssertableApplicationContext c, String manager, boolean written) {
        var alive = new AtomicBoolean(true);
        var transactions = (org.springframework.jdbc.datasource.DataSourceTransactionManager) c.getBean(manager);
        var source = transactions.getDataSource();
        transactions.addListener(new org.springframework.transaction.TransactionExecutionListener() {
            @Override public void beforeCommit(org.springframework.transaction.TransactionExecution tx) {
                if (tx.isReadOnly() || !alive.getAndSet(false)) return;
                Long connection = new JdbcTemplate(source).queryForObject("SELECT CONNECTION_ID()", Long.class);
                if (written) {
                    try {
                        org.springframework.jdbc.datasource.DataSourceUtils.getConnection(source).commit();
                    } catch (java.sql.SQLException failure) {
                        throw new IllegalStateException(failure);
                    }
                }
                admin.execute("KILL " + connection);
            }
        });
    }

    /** 下一次写事务在提交那一下出事：{@code written} 为真是已经提交、只是没等到结果，为假是没提交成。 */
    private static void loseCommit(AssertableApplicationContext c, String manager, boolean written) {
        var down = new AtomicBoolean(true);
        ((org.springframework.transaction.ConfigurableTransactionManager) c.getBean(manager))
                .addListener(new org.springframework.transaction.TransactionExecutionListener() {
                    @Override public void beforeCommit(org.springframework.transaction.TransactionExecution tx) {
                        if (!written) lose(tx);
                    }

                    @Override public void afterCommit(org.springframework.transaction.TransactionExecution tx,
                            Throwable failure) {
                        if (written) lose(tx);
                    }

                    private void lose(org.springframework.transaction.TransactionExecution tx) {
                        if (!tx.isReadOnly() && down.getAndSet(false)) throw new IllegalStateException("commit lost");
                    }
                });
    }

    /** 丙8 第二批：购物车、后厨、扫码入座、日结同样要能补写；分帐见 {@code BusinessShareServiceTest}。 */
    @ParameterizedTest
    @ValueSource(strings = {"CART", "COURSE", "TABLE_CODE", "BUSINESS_DAY"})
    void aServiceCommandLostAtCommitIsWrittenByTheSameRequest(String kind) {
        runner().withPropertyValues("shop.food.business-close.enabled=true").run(c -> {
            var s = store(c);
            org.mockito.Mockito.when(c.getBean(ai.neargo.shop.spi.user.StoreCardQueryPort.class)
                    .cards(org.mockito.ArgumentMatchers.any())).thenReturn(java.util.Map.of("A",
                            new ai.neargo.shop.spi.user.StoreDirectoryPort.StoreCard("A", "Store", "E", null, "ACTIVE",
                                    true, null, null, null, null, 0, 0)));
            var table = s.table("T1");
            var check = "COURSE".equals(kind)
                    ? s.checks().openCheck("E", "A", "actor", s.open(table, 2), "open").check().checkNo() : null;
            String count = "SELECT COUNT(*) FROM " + switch (kind) {
                case "CART" -> "fnb_check_cart";
                case "COURSE" -> "fnb_course";
                case "TABLE_CODE" -> "fnb_table_token";
                default -> "fnb_business_day";
            };
            Runnable command = () -> {
                switch (kind) {
                    case "CART" -> pickupCart(c, "lost");
                    case "COURSE" -> c.getBean(KitchenTaskService.class).createCourse("E", "A", "actor", check,
                            new CourseReq("前菜", 1), "lost");
                    case "TABLE_CODE" -> code(c, table, "lost");
                    default -> c.getBean(BusinessCloseService.class).open("E", "A", "actor",
                            java.time.LocalDate.of(2026, 6, 1), "lost");
                }
            };
            loseCommit(c, ModuleDataSources.INDUSTRY_TX_MANAGER, false);
            assertThatThrownBy(command::run).hasMessage("commit lost");
            assertThat(ind.queryForObject(count, Long.class)).as("提交失败后").isZero();
            command.run();
            assertThat(ind.queryForObject(count, Long.class)).as("同一请求重试回了成功").isOne();
        });
    }

    private static String pickupCart(AssertableApplicationContext c, String key) {
        return c.getBean(CheckCartService.class).createCart("E", "A", "staff",
                new CreateCartReq(null, null, null, "POS", "PICKUP", null), key).cart().cartNo();
    }

    private static String code(AssertableApplicationContext c, TableVO table, String key) {
        return c.getBean(DiningSessionService.class).rotateTableToken("E", "A", table.tableNo(), "actor",
                new RotateTableTokenReq(Instant.now().plusSeconds(3600), table.version()), key).token();
    }

    /** 搬人其实提交了、只是没等到结果：同号重做不能把刚搬过去的客人撤掉；原来在新桌的人仍然被撤。 */
    @Test
    void movingGuestsAgainAfterAnUnknownCommitKeepsThemAtTheNewTable() {
        runner().run(c -> {
            var s = store(c);
            var from = s.table("T1");
            var to = s.table("T2");
            var sessions = c.getBean(DiningSessionService.class);
            var moved = sessions.startSession("E", "A", null, new StartDiningSessionReq(code(c, from, "c1"), null), "g1");
            String target = code(c, to, "c2");
            var stranger = sessions.startSession("E", "A", null, new StartDiningSessionReq(target, null), "g2");
            Runnable move = () -> sessions.moveUnseatedSessions("E", "A", from.tableNo(), to.tableNo(), "actor", "FOPR1");
            loseCommit(c, ModuleDataSources.INDUSTRY_TX_MANAGER, true);
            assertThatThrownBy(move::run).hasMessage("commit lost");
            assertThat(liveAt(to)).as("已经搬成").containsExactly(moved.sessionNo());
            move.run();
            assertThat(liveAt(to)).as("同号重做").containsExactly(moved.sessionNo());
            assertThat(liveAt(from)).isEmpty();
            assertThat(ind.queryForObject("SELECT revoked_at IS NOT NULL FROM fnb_guest_session WHERE session_no=?",
                    Boolean.class, stranger.sessionNo())).isTrue();
        });
    }

    private List<String> liveAt(TableVO table) {
        return ind.queryForList("SELECT session_no FROM fnb_guest_session WHERE table_no=? AND revoked_at IS NULL",
                String.class, table.tableNo());
    }

    /** 锁车其实提交了、只是没等到结果：同一个请求认作已锁，别的请求照旧冲突。 */
    @Test
    void lockingACartAgainAfterAnUnknownCommitBelongsToTheSameRequestOnly() {
        runner().run(c -> {
            store(c);
            var carts = c.getBean(CheckCartService.class);
            String cart = pickupCart(c, "cart");
            loseCommit(c, ModuleDataSources.INDUSTRY_TX_MANAGER, true);
            assertThatThrownBy(() -> carts.lockForPlacement("E", "A", cart, 0L, "staff", "place-1"))
                    .hasMessage("commit lost");
            carts.lockForPlacement("E", "A", cart, 0L, "staff", "place-1");
            assertThat(ind.queryForObject("SELECT CONCAT(status,':',submit_request_key,':',version) FROM fnb_check_cart",
                    String.class)).isEqualTo("SUBMITTING:place-1:0");
            assertThatThrownBy(() -> carts.lockForPlacement("E", "A", cart, 0L, "staff", "place-2"))
                    .isInstanceOf(ai.neargo.shop.common.BizException.class);
            assertThatThrownBy(() -> carts.lockForPlacement("E", "A", cart, 1L, "staff", "place-1"))
                    .isInstanceOf(ai.neargo.shop.common.BizException.class);
            // 没等到结果、又超时放开了：同一个请求照样能再锁上
            String reopened = pickupCart(c, "reopened");
            loseCommit(c, ModuleDataSources.INDUSTRY_TX_MANAGER, true);
            assertThatThrownBy(() -> carts.lockForPlacement("E", "A", reopened, 0L, "staff", "place-3"))
                    .hasMessage("commit lost");
            assertThat(carts.unlockPlacement("E", "A", reopened, "SYSTEM")).isOne();
            carts.lockForPlacement("E", "A", reopened, 0L, "staff", "place-3");
            assertThat(ind.queryForObject("SELECT status FROM fnb_check_cart WHERE cart_no=?", String.class, reopened))
                    .isEqualTo("SUBMITTING");
        });
    }

    // ---------------- 丙15：离线点单回放（TDD-餐饮设定保存假成功 §8） ----------------

    private static final java.util.Map<String, Long> OFFLINE_PRICE = java.util.Map.of("NOODLE", 1500L, "TEA", 500L);

    /** 放菜前核对餐牌的那一刻要插进来做的事。 */
    private static final java.util.concurrent.atomic.AtomicReference<Runnable> WHILE_CHECKING =
            new java.util.concurrent.atomic.AtomicReference<>();

    private ApplicationContextRunner offlineRunner() {
        return runner().withPropertyValues("shop.food.offline-drafts.enabled=true")
                .withBean("catalogService", ai.neargo.shop.food.service.CatalogService.class, () -> {
                    var catalog = org.mockito.Mockito.mock(ai.neargo.shop.food.service.CatalogService.class);
                    org.mockito.Mockito.when(catalog.read(org.mockito.ArgumentMatchers.any(),
                            org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenAnswer(call -> {
                                var during = WHILE_CHECKING.getAndSet(null);
                                if (during != null) during.run();
                                return offlineCatalog();
                            });
                    return catalog;
                });
    }

    private static ai.neargo.shop.food.dto.CatalogVO offlineCatalog() {
        var items = OFFLINE_PRICE.entrySet().stream().map(dish -> new ai.neargo.shop.food.dto.CatalogItemVO("MENU",
                "I-" + dish.getKey(), "CAT", "菜", "G-" + dish.getKey(), dish.getKey(), null,
                new ai.neargo.shop.food.dto.DishVO("G-" + dish.getKey(), "SINGLE", 0,
                        new ai.neargo.shop.food.dto.DishPresentation(null, List.of(), List.of(), List.of(), List.of()),
                        new ai.neargo.shop.food.dto.MeasurementPolicy("EA", "COUNT", 0, null), 0, 0),
                List.of(), List.of(new ai.neargo.shop.food.dto.CatalogSkuVO(dish.getKey(), "份", null, dish.getValue(),
                        "CNY", "KNOWN", 10, "KNOWN", true, false, null, true, false, null)))).toList();
        return new ai.neargo.shop.food.dto.CatalogVO("A", "KIOSK", "PICKUP", Instant.now(),
                List.of(new ai.neargo.shop.food.dto.CatalogMenuVO("MENU", "REV", 1L, "餐牌", 0, null, List.of())), items);
    }

    /** 一台设备、它的会话和一张收下来还没回放的草稿：面一份、茶一份。 */
    private record Offline(ai.neargo.shop.food.service.OfflineDraftService service,
            ai.neargo.shop.food.dto.CartAccess access, String draftNo) {
        ai.neargo.shop.food.dto.OfflineDraftContracts.Receipt replay() {
            return service.replay("E", "A", "D1",
                    new ai.neargo.shop.food.dto.OfflineDraftContracts.Replay(draftNo, access));
        }
    }

    private static ai.neargo.shop.food.dto.OrderLineInput offlineLine(String dish, long qty) {
        return new ai.neargo.shop.food.dto.OrderLineInput("L-" + dish, "MENU", "I-" + dish, "REV", "G-" + dish, dish,
                BigDecimal.valueOf(qty), null, null, List.of(), List.of());
    }

    /** {@code together}：离线表与购物车放同一个库、同一个事务；否则照现在的装配，离线表在主库。 */
    private Offline offline(AssertableApplicationContext c, boolean together) throws Exception {
        assertThat(c).hasNotFailed();
        var identities = c.getBean(ai.neargo.shop.food.service.DiningIdentityService.class);
        var service = c.getBean(ai.neargo.shop.food.service.OfflineDraftService.class);
        if (together) {
            var source = c.getBean(ModuleDataSources.INDUSTRY_DATA_SOURCE, javax.sql.DataSource.class);
            new ResourceDatabasePopulator(
                    new ClassPathResource("db/industry/food/V31__food_offline_draft_evidence.sql")).execute(source);
            service = new ai.neargo.shop.food.service.impl.OfflineDraftServiceImpl(
                    new ai.neargo.shop.food.mapper.OfflineDraftMapper(source), identities,
                    c.getBean(CheckCartService.class), c.getBean(ObjectMapper.class), java.time.Clock.systemUTC(),
                    c.getBean(ModuleDataSources.INDUSTRY_TX_MANAGER, PlatformTransactionManager.class));
        }
        var device = identities.registerDevice("E", "A", "actor",
                new ai.neargo.shop.food.dto.DiningIdentityContracts.RegisterDeviceReq("D1", 0L, "点餐机"), "device");
        var pair = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var challenge = service.challenge("E", "A", "D1",
                new ai.neargo.shop.food.dto.OfflineDraftContracts.ChallengeRequest(
                        java.util.Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()),
                        device.rawCredential()));
        var signer = service.enroll("E", "A", "D1", new ai.neargo.shop.food.dto.OfflineDraftContracts.Enroll(
                challenge.challengeNo(), sign(pair, "FOOD_OFFLINE_CHALLENGE_V1", challenge), device.rawCredential()));
        var session = identities.createDeviceSession("E", "A", "D1", device.rawCredential(),
                new ai.neargo.shop.food.dto.DiningIdentityContracts.DeviceSessionReq(3600), "session");
        var proof = new ai.neargo.shop.food.dto.OfflineDraftContracts.LeaseProof("E", "A", "D1",
                signer.deviceGeneration(), signer.keyNo(), 0, 900, "lease");
        var lease = service.acquire("E", "A", "D1", new ai.neargo.shop.food.dto.OfflineDraftContracts.LeaseRequest(
                signer.keyNo(), 0, 900, "lease", sign(pair, "FOOD_OFFLINE_LEASE_V1", proof)));
        var envelope = new ai.neargo.shop.food.dto.OfflineDraftContracts.Envelope("E", "A", "D1",
                signer.deviceGeneration(), signer.keyNo(), lease.leaseNo(), lease.fence(), 1, "PICKUP",
                List.of(offlineLine("NOODLE", 1), offlineLine("TEA", 1)));
        var draft = service.capture("E", "A", "D1", new ai.neargo.shop.food.dto.OfflineDraftContracts.Upload(envelope,
                sign(pair, "FOOD_OFFLINE_DRAFT_V1", envelope)));
        return new Offline(service, new ai.neargo.shop.food.dto.CartAccess(session.party().sessionNo(),
                session.accessToken(), null), draft.draftNo());
    }

    private static String sign(java.security.KeyPair pair, String domain, Object value) throws Exception {
        var signature = java.security.Signature.getInstance("Ed25519");
        signature.initSign(pair.getPrivate());
        signature.update(ai.neargo.shop.food.policy.OfflineDraftSignatures.message(domain, value));
        return java.util.Base64.getEncoder().encodeToString(signature.sign());
    }

    /** 第一个提交前看得到这种行的写事务，到提交那一下真的没提交成。 */
    private static void loseCommitWriting(AssertableApplicationContext c, String manager, String table) {
        var down = new AtomicBoolean(true);
        var transactions = (org.springframework.jdbc.datasource.DataSourceTransactionManager) c.getBean(manager);
        var source = transactions.getDataSource();
        transactions.addListener(new org.springframework.transaction.TransactionExecutionListener() {
            @Override public void beforeCommit(org.springframework.transaction.TransactionExecution tx) {
                if (tx.isReadOnly() || !down.get()) return;
                if (new JdbcTemplate(source).queryForObject("SELECT COUNT(*) FROM " + table, Long.class) == 0) return;
                down.set(false);
                throw new IllegalStateException("commit lost");
            }
        });
    }

    /** 车里的菜、份数，和按菜价算出来的合计。 */
    private String offlineCart() {
        var rows = ind.queryForList("SELECT i.sku_no,i.qty FROM fnb_check_cart_item i JOIN fnb_check_cart c"
                + " ON c.cart_no=i.cart_no WHERE i.deleted=0 ORDER BY i.sku_no");
        long total = 0;
        var text = new StringBuilder();
        for (var row : rows) {
            long qty = ((BigDecimal) row.get("qty")).longValueExact();
            total += qty * OFFLINE_PRICE.get((String) row.get("sku_no"));
            text.append(row.get("sku_no")).append('x').append(qty).append(' ');
        }
        return text + "= " + total;
    }

    private void assertReplayed(ai.neargo.shop.food.dto.OfflineDraftContracts.Receipt receipt, String cart) {
        assertThat(receipt.status() + ":" + receipt.reason() + ":" + receipt.appliedLines() + " " + offlineCart())
                .isEqualTo("COMPLETE:null:2 " + cart);
        assertThat(ind.queryForObject("SELECT COUNT(*) FROM fnb_check_cart", Long.class)).isOne();
    }

    /** 菜已放进去、进度没提交成，再重放：不漏不多。两种库的摆法都要对。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anOfflineReplayWhoseProgressIsLostAtCommitNeitherDropsNorDoublesADish(boolean together) {
        offlineRunner().run(c -> {
            var offline = offline(c, together);
            loseCommitWriting(c, together ? ModuleDataSources.INDUSTRY_TX_MANAGER : "transactionManager",
                    "fnb_offline_line");
            assertThatThrownBy(offline::replay).hasMessage("commit lost");
            assertReplayed(offline.replay(), "NOODLEx1 TEAx1 = 2000");
            assertReplayed(offline.replay(), "NOODLEx1 TEAx1 = 2000");
        });
    }

    /** 车建好了车号没记上、菜放完了「完成」没记上：重放接着做，不多一辆车、不多一份菜。 */
    @ParameterizedTest
    @ValueSource(strings = {"cart_no IS NOT NULL AND applied_lines=0", "status='COMPLETE'"})
    void anOfflineReplayPicksUpWhereItsOwnRecordWasLost(String lost) {
        offlineRunner().run(c -> {
            var offline = offline(c, false);
            loseCommitWriting(c, "transactionManager", "fnb_offline_draft WHERE " + lost);
            assertThatThrownBy(offline::replay).hasMessage("commit lost");
            assertReplayed(offline.replay(), "NOODLEx1 TEAx1 = 2000");
        });
    }

    @Test
    void anOfflineReplayWhoseCartStepIsLostAtCommitPutsTheDishInNextTime() {
        offlineRunner().run(c -> {
            var offline = offline(c, false);
            loseCommitWriting(c, ModuleDataSources.INDUSTRY_TX_MANAGER, "fnb_check_cart_item");
            assertThatThrownBy(offline::replay).hasMessage("commit lost");
            assertThat(offlineCart()).isEqualTo("= 0");
            assertReplayed(offline.replay(), "NOODLEx1 TEAx1 = 2000");
        });
    }

    /** 菜已在车里、进度没记上，顾客先改了份数：重放不能盖回去。 */
    @Test
    void anOfflineReplayKeepsWhatTheCustomerChangedInBetween() {
        offlineRunner().run(c -> {
            var offline = offline(c, false);
            loseCommitWriting(c, "transactionManager", "fnb_offline_line");
            assertThatThrownBy(offline::replay).hasMessage("commit lost");
            var carts = c.getBean(CheckCartService.class);
            String cart = ind.queryForObject("SELECT cart_no FROM fnb_check_cart", String.class);
            carts.customerReplaceLine(cart, "L-NOODLE", offline.access(),
                    new ai.neargo.shop.food.dto.ReplaceCartLineReq(offlineLine("NOODLE", 3),
                            carts.customerGetCart(cart, offline.access()).cart().version()), "customer");
            assertReplayed(offline.replay(), "NOODLEx3 TEAx1 = 5000");
        });
    }

    @Test
    void theSameOfflineDraftReplayedTwiceAtOncePutsEachDishInOnce() {
        offlineRunner().run(c -> {
            var offline = offline(c, false);
            var gate = new java.util.concurrent.CyclicBarrier(2);
            var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
            try {
                java.util.concurrent.Callable<ai.neargo.shop.food.dto.OfflineDraftContracts.Receipt> once = () -> {
                    gate.await(30, java.util.concurrent.TimeUnit.SECONDS);
                    return offline.replay();
                };
                for (var one : List.of(pool.submit(once), pool.submit(once)))
                    assertThat(one.get(60, java.util.concurrent.TimeUnit.SECONDS).status()).isEqualTo("COMPLETE");
            } finally {
                pool.shutdownNow();
            }
            assertReplayed(offline.replay(), "NOODLEx1 TEAx1 = 2000");
            assertThat(trade.queryForList("SELECT owner_key FROM fnb_offline_line ORDER BY line_index", String.class))
                    .as("请求号带主体、门店与草稿号").containsExactly("OFFLINE_LINE:E:A:" + offline.draftNo() + ":0",
                            "OFFLINE_LINE:E:A:" + offline.draftNo() + ":1");
        });
    }

    /** 核对完租约、菜还没放进去时，另一台设备接手了这家店：这道菜只进自己会话那辆车一次，后面的不再放。 */
    @Test
    void aLeaseTakenOverWhileADishGoesInStopsAfterThatDish() {
        offlineRunner().run(c -> {
            var offline = offline(c, false);
            WHILE_CHECKING.set(() -> trade.update("UPDATE fnb_offline_writer SET device_no='D2',lease_no='OTHER',"
                    + "fence=fence+1"));
            for (int i = 0; i < 2; i++) {
                var receipt = offline.replay();
                assertThat(receipt.status() + ":" + receipt.reason() + ":" + receipt.appliedLines() + " "
                        + offlineCart()).isEqualTo("REVIEW_REQUIRED:EXPIRED_OR_STALE_FENCE:1 NOODLEx1 = 1500");
            }
            assertThat(ind.queryForObject("SELECT COUNT(*) FROM fnb_check_cart", Long.class)).isOne();
        });
    }

    /** 顺带：桌区、桌台、门店参数没包「失败释放」，业务拒绝后同一请求一直回处理中。 */
    @Test
    void aRefusedAreaKeepsItsRealAnswerOnRetry() {
        runner().run(c -> {
            var s = store(c);
            var again = new CreateTableAreaReq("H", "又一个大厅", 0);
            for (int i = 0; i < 2; i++) assertThatThrownBy(() -> s.tables().createTableArea("E", "A", "actor", again,
                    "dup")).isInstanceOf(ai.neargo.shop.common.BizException.class);
        });
    }

    /** 套餐、加料的草稿在商品表：编辑到最后一步失败，主表与明细一起退回，同一请求重试能做成。 */
    @Test
    void aFailedBundleOrModifierEditRollsBackInTheProductTables() {
        var split = splitTrade();
        splitRunner().run(c -> {
            store(c);
            var bundles = c.getBean(BundleService.class);
            var modifiers = c.getBean(ModifierService.class);
            draft(c, "BUNDLE");
            String addon = modifier(c, "addon");
            var combo = new CreateModifierReq("双拼", "COMBO", "COMBO",
                    List.of(new ModifierComponentInput(addon, BigDecimal.ONE)));

            failCheckStep("fnb_operation_receipt", "INSERT");
            assertThatThrownBy(() -> bundles.replaceDefinition("E", "A", "MEAL", "actor", bundle(1, "改名"), "edit"));
            assertThatThrownBy(() -> modifiers.createModifier("E", "A", "actor", combo, "combo"));
            healCheckStep();
            assertThat(split.queryForObject("SELECT version FROM prd_spec_dim WHERE scope='MCH_BUNDLE'", Long.class)).isOne();
            assertThat(split.queryForObject("SELECT name FROM prd_bundle_group", String.class)).isEqualTo("配餐");
            assertThat(split.queryForObject("SELECT COUNT(*) FROM prd_bundle_choice", Long.class)).isOne();
            assertThat(split.queryForObject("SELECT COUNT(*) FROM prd_spec_dim WHERE scope='MCH_MODIFIER'", Long.class)).isOne();
            assertThat(split.queryForObject("SELECT COUNT(*) FROM prd_spec_value", Long.class)).isZero();

            bundles.replaceDefinition("E", "A", "MEAL", "actor", bundle(1, "改名"), "edit");
            modifiers.createModifier("E", "A", "actor", combo, "combo");
            assertThat(split.queryForObject("SELECT name FROM prd_bundle_group", String.class)).isEqualTo("改名");
            assertThat(split.queryForObject("SELECT COUNT(*) FROM prd_spec_value", Long.class)).isOne();
        });
    }

    /** 停售平时用替身；要看它真的落表时换上真实实现。 */
    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    static class RealQuotas {
        @Bean @org.springframework.context.annotation.Primary
        ai.neargo.shop.spi.product.industry.SalesQuotaPort realSalesQuotaPort(
                @Qualifier("foodTradeSqlSessionTemplate") SqlSessionTemplate template) {
            return ProductTables.quotas(template);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class TradePorts {
        @Bean static org.springframework.beans.factory.config.BeanPostProcessor failingEvents() {
            return new org.springframework.beans.factory.config.BeanPostProcessor() {
                @Override public Object postProcessAfterInitialization(Object bean, String name) {
                    if (!"foodOutboxPublisher".equals(name)) return bean;
                    var real = (ai.neargo.shop.event.outbox.OutboxPublisher) bean;
                    return (ai.neargo.shop.event.outbox.OutboxPublisher) (event, options) -> {
                        if (EVENT_DOWN.get()) throw new IllegalStateException("injected event failure");
                        return real.publish(event, options);
                    };
                }
            };
        }

        @Bean ai.neargo.shop.spi.product.industry.OptionSpecPort optionSpecPort(
                @Qualifier("foodTradeSqlSessionTemplate") SqlSessionTemplate template, ObjectMapper json) {
            return ProductTables.options(template, json);
        }

        @Bean ai.neargo.shop.spi.product.industry.IndustryGoodsPort industryGoodsPort(
                @Qualifier("foodTradeSqlSessionTemplate") SqlSessionTemplate template, ObjectMapper json) {
            return ProductTables.goods(template, json);
        }

        @Bean ai.neargo.shop.spi.product.industry.StationRoutePort stationRoutePort(
                @Qualifier("foodTradeSqlSessionTemplate") SqlSessionTemplate template) {
            return ProductTables.routes(template);
        }

        @Bean ai.neargo.shop.spi.product.industry.StoreMenuPort storeMenuPort(
                @Qualifier("foodTradeSqlSessionTemplate") SqlSessionTemplate template, ObjectMapper json) {
            return ProductTables.menus(template, json);
        }

        @Bean ai.neargo.shop.spi.product.industry.BundlePort bundlePort(
                @Qualifier("foodTradeSqlSessionTemplate") SqlSessionTemplate template, ObjectMapper json) {
            return ProductTables.bundles(template, json);
        }

        @Bean ai.neargo.shop.spi.product.industry.ModifierPort modifierPort(
                @Qualifier("foodTradeSqlSessionTemplate") SqlSessionTemplate template, ObjectMapper json) {
            return ProductTables.modifiers(template, json);
        }
    }

    private boolean tableExists(String schema, String table) {
        return admin.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=?"
                + " AND table_name=?", Long.class, schema, table) > 0;
    }

    /** 声明式事务与应用一样开着：少了它，守卫的 MANDATORY 不生效，跨库用错事务的地方测不出来。 */
    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement(proxyTargetClass = true)
    @Import({PrimaryPersistenceConfiguration.class, ModuleDataSourceRegistrar.class})
    static class PrimaryWithModuleHandles {
        /** 平台发件箱在主库（与应用一致），餐饮事件照常入箱。 */
        @org.springframework.context.annotation.Bean
        ai.neargo.shop.event.outbox.runtime.UnifiedOutboxFacade foodProducer(
                @Qualifier("dataSource") javax.sql.DataSource dataSource,
                @Qualifier(ModuleDataSources.INDUSTRY_DATA_SOURCE) javax.sql.DataSource industry,
                @Qualifier("transactionManager") PlatformTransactionManager transactionManager,
                @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager industryTransactions,
                @Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) javax.sql.DataSource trade,
                @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager tradeTransactions,
                @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager productTransactions,
                ObjectMapper json) {
            // 与 OutboxConfiguration 一致：行业、交易、商品事务里也能写主库的发件箱
            for (var manager : List.of(industryTransactions, tradeTransactions, productTransactions)) {
                ai.neargo.shop.event.outbox.runtime.OutboxTransactions.register(manager);
            }
            var facade = new ai.neargo.shop.event.outbox.runtime.UnifiedOutboxFacade(json);
            facade.setArchiveOnly(ai.neargo.shop.spi.food.FoodOutboxRouting.ARCHIVE_ONLY);
            facade.registerProducer(
                    ai.neargo.shop.event.outbox.runtime.JdbcOutboxStore.platformOnSameMysqlInstance(
                            dataSource, dataSource, transactionManager, json, List.of(industry, trade)),
                    ai.neargo.shop.spi.food.FoodOutboxRouting.DELIVERY_TARGETS);
            return facade;
        }
    }
}

package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.ShopApplication;
import ai.neargo.shop.idem.SysIdempotentMapper;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.List;

/**
 * Real embedded host startup against a disposable native database; never uses deployment
 * credentials.
 */
@EnabledIfEnvironmentVariable(named = "FOOD_HOST_SMOKE_DISPOSABLE", matches = "true")
@ActiveProfiles({"api", "ops", "testcfg"})
@SpringBootTest(
        classes = ShopApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "shop.food.enabled=true",
            "shop.food.deployment=embedded",
            "shop.food.migration.mode=migrate",
            "shop.seed.enabled=false",
            "shop.job.enabled=false",
            "shop.outbox.enabled=false",
            "shop.pay.deployment=standalone",
            // 同 application-test.yml：网关登记要求 PAY 有地址；没有 near-pay 进程，支付由 support/FakeNearPay* 顶替
            "shop.services.targets.PAY=http://127.0.0.1:9",
            // 商城只经库存服务（TDD-进销存独立服务与多业态 §2.36）：起宿主只需服务地址，端口照样装配，不连 <root>_inv。
            // 写在这里而不是 @DynamicPropertySource：要真账的子类用后者换成真服务的地址
            "shop.inventory.service.base-url=http://127.0.0.1:9",
            "shop.inventory.service.app-key=food-smoke",
            "shop.inventory.service.app-secret=food-smoke",
            // 同 application-test.yml：登录桩回显 code 当 openid，场景靠它建会员；生产默认关
            "shop.wx.enabled=true",
            "spring.sql.init.mode=never",
            // 主库迁移已从部署配置删除（2026-11-27）：主库按设计结构建，同 SHOP_TEST_DB=mysql 的测试（见 resetPrimary）
            "spring.flyway.enabled=false",
            "spring.flyway.placeholder-replacement=false"
        })
class FoodEmbeddedStartupIT {
    /** 应用连测试库的参数；{@code FOOD_CHAIN_WATCH} 见 {@code FoodSplitDatabases} */
    static final String OPTIONS = "?allowPublicKeyRetrieval=true&useSSL=false"
            + (System.getenv("FOOD_CHAIN_WATCH") == null
            ? "" : "&queryInterceptors=ai.neargo.shop.scenario.AbsentTableWatch");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String root = System.getenv("FOOD_HOST_SMOKE_JDBC_URL");
        if (root == null || !root.matches("jdbc:mysql://127[.]0[.]0[.]1:[0-9]+/food_host_smoke(?:_[a-z0-9_]{1,32})?")) {
            throw new IllegalArgumentException("Disposable loopback database required");
        }
        resetPrimary(root);
        registry.add(
                "spring.datasource.url", () -> root + OPTIONS);
        registry.add("spring.datasource.username", () -> databaseUser());
        registry.add("spring.datasource.password", () -> databasePassword());
        registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        // 778f7bc4a 起会员营销句柄必须显式绑定（主应用不连支付库）：与主库同址同账号，同 application-h2db.yml 的做法
        // 整套放三库跑时换个主机名写法：地址相同会与主库合成同一组句柄，而正式环境的会员营销库是单独的库、自己提交
        String member = "true".equals(System.getenv("FOOD_CHAIN_SPLIT")) ? root.replace("127.0.0.1", "localhost") : root;
        // 照正式表清单跑时会员营销库单独开一个，见 FoodSplitDatabases
        String owned = System.getenv("FOOD_CHAIN_PROD_TABLES") != null ? member + "_mbr" : member;
        registry.add("shop.datasources.food-smoke-member.url",
                () -> owned + OPTIONS);
        registry.add("shop.datasources.food-smoke-member.username", () -> databaseUser());
        registry.add("shop.datasources.food-smoke-member.password", () -> databasePassword());
        registry.add("shop.modules.member-marketing.datasource", () -> "food-smoke-member");
        // 发票的平台服务库（9daee99fe 起必配）：餐饮原生冒烟不验发票，同 application-h2db.yml 用内存库建表
        registry.add("shop.datasources.service.url", () ->
                "jdbc:h2:mem:food_smoke_svc;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;"
                        + "INIT=RUNSCRIPT FROM 'classpath:schema-service-test.sql'");
        registry.add("shop.datasources.service.username", () -> "sa");
        registry.add("shop.datasources.service.password", () -> "");
        registry.add("shop.datasources.service.driver-class-name", () -> "org.h2.Driver");
        // 餐饮表在独立行业库（ADR-068）：同 food-core 测试，另开 <root>_ind 并按 n_industry 设计 DDL 建表
        String industry = root + "_ind";
        resetIndustry(root, industry);
        registry.add("shop.datasources.food-smoke-industry.url", () -> industry + "?allowPublicKeyRetrieval=true&useSSL=false");
        registry.add("shop.datasources.food-smoke-industry.username", () -> databaseUser());
        registry.add("shop.datasources.food-smoke-industry.password", () -> databasePassword());
        registry.add("shop.modules.industry.datasource", () -> "food-smoke-industry");
    }

    /**
     * 主库（平台、商品、交易等设计表，如 {@code ops_staff}）按 {@code schema-mysql-test.sql} 重建 —— 与
     * {@code MysqlTestDatabaseContextCustomizerFactory} 同一份脚本。旧的主库 Flyway 只建得出改名前的表（{@code sys_ops_staff}），
     * 宿主启动灌种子就会缺表。
     */
    static void resetPrimary(String root) {
        var source = new org.springframework.jdbc.datasource.SingleConnectionDataSource(
                root + "?allowPublicKeyRetrieval=true&useSSL=false", databaseUser(), databasePassword(), true);
        try {
            var sql = new JdbcTemplate(source);
            sql.execute("SET FOREIGN_KEY_CHECKS=0");
            for (String view : sql.queryForList(
                    "SELECT table_name FROM information_schema.views WHERE table_schema=DATABASE()", String.class))
                sql.execute("DROP VIEW `" + view + "`");
            for (String table : sql.queryForList(
                    "SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE() AND table_type='BASE TABLE'", String.class))
                sql.execute("DROP TABLE `" + table + "`");
            // DROP TABLE 不带走存储过程 / 函数：上一个用例建过的要先删，否则重跑脚本报「already exists」
            for (var routine : sql.queryForList(
                    "SELECT routine_type, routine_name FROM information_schema.routines WHERE routine_schema=DATABASE()"))
                sql.execute("DROP " + routine.get("routine_type") + " `" + routine.get("routine_name") + "`");
            sql.execute("SET FOREIGN_KEY_CHECKS=1");
            // 脚本用 $$ 分隔（触发器与存储过程体里有分号）
            org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(source.getConnection(),
                    new org.springframework.core.io.support.EncodedResource(
                            new org.springframework.core.io.ClassPathResource("schema-mysql-test.sql"),
                            java.nio.charset.StandardCharsets.UTF_8),
                    false, false, "--", "$$", "/*", "*/");
            counterCampaignFence(sql, source.getConnection());
            // 建表脚本带着旧迁移链的这几张，正式库从来没有；代码谁还在用，当场报缺表
            for (String table : List.of("ord_industry_amendment", "ord_industry_amendment_line",
                    "ord_industry_fee_line_adjustment", "ord_industry_fulfillment", "ord_industry_fulfillment_progress",
                    "ord_industry_receivable_adjustment"))
                sql.execute("DROP TABLE `" + table + "`");
        } catch (java.sql.SQLException | java.io.IOException e) {
            throw new IllegalStateException("主库建表失败：" + e.getMessage(), e);
        } finally {
            source.destroy();
        }
    }

    /**
     * 测试建表脚本由 H2 版转换，不带柜台活动围栏的 MySQL 触发器；本类要验 {@code CounterCampaignFence.validateSchema()}，
     * 这里按它唯一的出处 V603（由 gen-counter-campaign-owner-fence-schema.mjs 生成）重建围栏表与 21 个触发器。
     */
    private static void counterCampaignFence(JdbcTemplate sql, java.sql.Connection c) throws java.io.IOException {
        String text = new org.springframework.core.io.ClassPathResource(
                "db/migration/V603__counter_campaign_owner_fence.sql").getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        int open = text.indexOf("DELIMITER $$"), close = text.lastIndexOf("DELIMITER ;");
        sql.execute("DROP TABLE IF EXISTS mkt_counter_campaign_fence");
        // 先去注释再按分号切：文件头注释里自带分号
        String head = text.substring(0, open).lines().filter(l -> !l.strip().startsWith("--"))
                .collect(java.util.stream.Collectors.joining("\n"));
        for (String statement : head.split(";")) if (!statement.isBlank()) sql.execute(statement.strip());
        org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(c,
                new org.springframework.core.io.support.EncodedResource(new org.springframework.core.io.ByteArrayResource(
                        text.substring(open + "DELIMITER $$".length(), close).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                        java.nio.charset.StandardCharsets.UTF_8),
                false, false, "--", "$$", "/*", "*/");
    }

    /** 行业库表的全名（同一 MySQL 实例上的 {@code <root>_ind}），供原生 IT 直接查行业库的表、与主库表连查。 */
    static String ind(String table) {
        String root = System.getenv("FOOD_HOST_SMOKE_JDBC_URL");
        return "`" + root.substring(root.lastIndexOf('/') + 1) + "_ind`." + table;
    }

    private static void resetIndustry(String root, String url) {
        // 库账号只授权到 food_host_smoke* 时也能建；建不了就请预先建好 <root>_ind（同 _inv）
        new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(
                        root + "?allowPublicKeyRetrieval=true&useSSL=false", databaseUser(), databasePassword()))
                .execute("CREATE DATABASE IF NOT EXISTS `" + url.substring(url.lastIndexOf('/') + 1) + "`");
        var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(
                url + "?allowPublicKeyRetrieval=true&useSSL=false", databaseUser(), databasePassword());
        var sql = new JdbcTemplate(source);
        for (String table : sql.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE()", String.class))
            sql.execute("DROP TABLE `" + table + "`");
        new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                        new org.springframework.core.io.ClassPathResource("db/n_industry/V1__industry_design.sql"),
                        new org.springframework.core.io.ClassPathResource("db/n_industry/V2__industry_supplement.sql"),
                        new org.springframework.core.io.ClassPathResource("db/n_industry/V3__order_tables.sql"),
                        new org.springframework.core.io.ClassPathResource("db/n_industry/V4__order_exception.sql"),
                        new org.springframework.core.io.ClassPathResource("db/n_industry/V5__order_batch_stock.sql"),
                        new org.springframework.core.io.ClassPathResource("db/n_industry/V6__day_close.sql"),
                        new org.springframework.core.io.ClassPathResource("db/n_industry/V7__recipe.sql"),
                        new org.springframework.core.io.ClassPathResource("db/n_industry/V8__line_portion_and_gift.sql"),
                        new org.springframework.core.io.ClassPathResource("db/n_industry/V9__queue_short_no.sql"),
                        new org.springframework.core.io.ClassPathResource("db/n_industry/V11__reservation_preorder.sql"),
                        new org.springframework.core.io.ClassPathResource("db/n_industry/V12__fee_source_binding.sql"))
                .execute(source);
    }

    // Local persistent MySQL uses a schema-scoped account; disposable containers retain
    // their existing root/empty-password fixture. Never read deployment credentials.
    static String databaseUser() {
        return System.getenv().getOrDefault("FOOD_HOST_SMOKE_DB_USER", "root");
    }

    static String databasePassword() {
        String password = System.getenv("FOOD_HOST_SMOKE_DB_PASSWORD");
        if (!"root".equals(databaseUser()) && (password == null || password.isBlank())) {
            throw new IllegalArgumentException("Local MySQL test account requires a password");
        }
        return password == null ? "" : password;
    }

    @Autowired ApplicationContext context;
    JdbcTemplate sql;

    /** 用例直接查库用的；三库分开跑时换成「交易表改查交易库」的那一个（见 FoodSplitDatabases）。 */
    @Autowired
    void fixtureSql(JdbcTemplate main) {
        sql = fixtureTemplate(main);
    }

    JdbcTemplate fixtureTemplate(JdbcTemplate main) {
        return main;
    }

    @Test
    void nativeMigrationsAndRealHostStartTogether() throws ReflectiveOperationException {
        assertThat(context.getBeansOfType(ai.neargo.shop.svc.ConfigServiceLocator.class)).hasSize(1);
        assertThat(context.getBean("foodMpCatalogController")).isNotNull();
        assertThat(context.getBean("mpCatalogController")).isNotNull();
        assertThat(context.getBeansOfType(SysIdempotentMapper.class)).hasSize(1);
        assertThat(context.getBeansOfType(InventoryDemandPlanPort.class)).hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                Class.forName(
                                        "ai.neargo.shop.food.service.CheckBusinessGuardService")))
                .hasSize(1);
        assertThat(
                        context.getBeansOfType(
                                Class.forName(
                                        "ai.neargo.shop.food.service.DiningOrderAuthorityService")))
                .hasSize(1);
        context.getBean(ai.neargo.shop.marketing.campaign.CounterCampaignFence.class).validateSchema();
        assertThat(context.getBean(IndustryOrderAmendmentMapper.class).pending(1)).hasSizeLessThanOrEqualTo(1);
        assertThat(
                        sql.queryForObject(
                                "SELECT MAX(CAST(version AS UNSIGNED)) FROM fnb_flyway_history"
                                        + " WHERE success=1",
                                Integer.class))
                .isEqualTo(Integer.parseInt((String) Class.forName("ai.neargo.shop.food.config.FoodSchemaReady")
                        .getMethod("version").invoke(context.getBean("foodSchemaReady"))));
    }
}

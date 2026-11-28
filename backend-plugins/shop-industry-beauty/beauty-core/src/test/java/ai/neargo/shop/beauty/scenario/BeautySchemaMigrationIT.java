package ai.neargo.shop.beauty.scenario;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ai.neargo.shop.beauty.policy.ServiceExecutionSchemaVerifier;
import com.mysql.cj.jdbc.MysqlDataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.lang.reflect.InvocationTargetException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import java.util.stream.Collectors;

import javax.sql.DataSource;

/** Explicitly selected by the disposable MySQL runner; never consumes application DB settings. */
class BeautySchemaMigrationIT {
    /**
     * 行业句柄连哪：{@code separate}（默认）连按 {@code db/n_industry} 新建的独立库，分库后会断的写法在测试里直接暴露
     * （TDD-美业域迁移新库 B-5a）；{@code shared} 与主库同一个库，行业表来自旧私有迁移的结构，状态改短值后不再兼容，
     * 只留作对照。{@code -Dbeauty.test.industry-db=shared}。
     */
    static final boolean SEPARATE_INDUSTRY =
            !"shared".equals(System.getProperty("beauty.test.industry-db", "separate"));
    MysqlDataSource source;
    /**
     * 本进程建过的一次性库，测试进程退出时统一删掉（原来不删，本机曾积到 7600 多个、五十多 G，把磁盘占满）。
     * 放在建库的唯一入口这里，所有美业集成测试都覆盖到。
     */
    private static final java.util.Set<String> CREATED = java.util.concurrent.ConcurrentHashMap.newKeySet();
    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            String url = System.getProperty("beauty.test.admin-url");
            if (url == null || CREATED.isEmpty()) return;
            var admin = new MysqlDataSource();
            admin.setUrl(url);
            admin.setUser("root");
            admin.setPassword(System.getenv().getOrDefault("BEAUTY_NATIVE_MYSQL_PASSWORD", ""));
            try (Connection connection = admin.getConnection(); var statement = connection.createStatement()) {
                for (String database : CREATED) statement.execute("DROP DATABASE IF EXISTS `" + database + "`");
            } catch (SQLException ignored) {
                // 清理失败不影响测试结果；下次手工清
            }
        }, "beauty-test-database-cleanup"));
    }
    /** 独立行业库；共用模式下为 null。 */
    MysqlDataSource industrySource;

    @BeforeEach
    void isolatedDatabase() throws SQLException {
        String url = System.getProperty("beauty.test.admin-url");
        assertNotNull(
                url,
                "Run scripts/verify-beauty-persistence.mjs, which owns the disposable database");
        assertTrue(url.startsWith("jdbc:mysql://127.0.0.1:"));
        var admin = new MysqlDataSource();
        admin.setUrl(url);
        admin.setUser("root");
        admin.setPassword(System.getenv().getOrDefault("BEAUTY_NATIVE_MYSQL_PASSWORD", ""));
        String database = "beauty_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection connection = admin.getConnection(); var statement = connection.createStatement()) {
            statement.execute(
                    "CREATE DATABASE `" + database + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_bin");
        }
        CREATED.add(database);
        source = new MysqlDataSource();
        source.setUrl(url.replace("/mysql?", "/" + database + "?"));
        source.setUser("root");
        source.setPassword(System.getenv().getOrDefault("BEAUTY_NATIVE_MYSQL_PASSWORD", ""));
        industrySource = null;
        if (SEPARATE_INDUSTRY) {
            try (Connection connection = admin.getConnection(); var statement = connection.createStatement()) {
                statement.execute("CREATE DATABASE `" + database + "_ind` CHARACTER SET utf8mb4 "
                        + "COLLATE utf8mb4_0900_ai_ci"); // 与 .61 的 n_industry 一致
            }
            CREATED.add(database + "_ind");
            industrySource = new MysqlDataSource();
            industrySource.setUrl(url.replace("/mysql?", "/" + database + "_ind?"));
            industrySource.setUser("root");
            industrySource.setPassword(source.getPassword());
        }
    }

    /** 行业句柄所指的库。 */
    DataSource industryHandle() {
        return industrySource == null ? source : industrySource;
    }

    /** 测试直接读写表用：独立行业库时按表名分到两个库。 */
    org.springframework.jdbc.core.JdbcTemplate sql() {
        return new org.springframework.jdbc.core.JdbcTemplate(
                industrySource == null ? source : new IndustryRoutingDataSource(source, industrySource));
    }

    /** 应用上下文的数据源配置：主库，加上（独立模式下）行业句柄的绑定。 */
    String[] dataSourceProperties() {
        var properties = new java.util.ArrayList<>(java.util.List.of("spring.datasource.url=" + source.getUrl(),
                "spring.datasource.username=root", "spring.datasource.password=" + source.getPassword()));
        if (industrySource != null)
            properties.addAll(java.util.List.of("shop.datasources.n_industry.url=" + industrySource.getUrl(),
                    "shop.datasources.n_industry.username=root",
                    "shop.datasources.n_industry.password=" + industrySource.getPassword(),
                    "shop.modules.industry.datasource=n_industry"));
        return properties.toArray(String[]::new);
    }

    /**
     * 美业私有迁移已退役（TDD-美业域迁移新库第 15 项）。{@code migrate}：按各库的设计脚本建表——主库只有预约操作
     * （{@code db/main}），交易表按 {@code db/n_trade}，行业表按 {@code db/n_industry}；{@code validate}：跑启动时的
     * {@link ai.neargo.shop.beauty.config.BeautySchemaCheck}（测试里交易句柄与主库同库）。
     */
    void initialize(String mode) {
        if ("migrate".equals(mode)) {
            primaryTables();
            if (industrySource == null) industrySharedTables();
            else industryDatabase();
            tradeTables();
        } else {
            ai.neargo.shop.beauty.config.BeautySchemaCheck.verify(source, source, industryHandle());
        }
    }

    /** 主库：美业仍在用的预约操作表（已建过就跳过）。 */
    void primaryTables() {
        try {
            if (count("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() "
                    + "AND table_name='bty_appointment_operation'") > 0) return;
            for (String statement : BeautyIndustryDatabaseIT.statements("db/main/V1__beauty_appointment_operation.sql"))
                execute(statement);
        } catch (java.io.IOException | SQLException ex) {
            throw new AssertionError(ex);
        }
    }

    /** 独立行业库：按 {@code db/n_industry} 的 V1、V2 建（已建过就跳过）。 */
    /** 行业表：独立模式建独立库，共用模式补到主库上；交易表（交易句柄测试里仍是主库）一并建。 */
    void industryTables() {
        if (industrySource == null) industrySharedTables();
        else industryDatabase();
        tradeTables();
    }

    /** 美业搬到门店交易库定稿表的那几张（TDD §2.6 第 1～3 项），按交易库设计 DDL 建在主库上（交易句柄测试里未单独绑定）。 */
    static final java.util.List<String> TRADE_TABLES =
            java.util.List.of("ord_appointment", "ord_appointment_item", "ord_appointment_revision", "ord_appointment_command",
                    // 服务定义归商品域（TDD §2.8 P5）：测试版端口 TestServiceDefinitionPort 读写这两张
                    "prd_service_definition", "prd_fulfillment_requirement");

    void tradeTables() {
        try {
            for (String statement : BeautyIndustryDatabaseIT.statements("db/n_trade/V1__trade_design.sql"))
                for (String table : TRADE_TABLES)
                    if (statement.startsWith("CREATE TABLE `" + table + "`"))
                        execute(statement.replaceFirst("CREATE TABLE", "CREATE TABLE IF NOT EXISTS"));
        } catch (java.io.IOException | SQLException ex) {
            throw new AssertionError(ex);
        }
    }

    void industryDatabase() {
        try (var connection = industrySource.getConnection(); var statement = connection.createStatement()) {
            try (var rows = statement.executeQuery("SELECT COUNT(*) FROM information_schema.tables "
                    + "WHERE table_schema=DATABASE() AND table_name='ind_store_policy'")) {
                rows.next();
                if (rows.getInt(1) > 0) return;
            }
            for (String script : java.util.List.of("db/n_industry/V1__industry_design.sql",
                    "db/n_industry/V2__beauty_supplement.sql"))
                for (String sql : BeautyIndustryDatabaseIT.statements(script)) statement.execute(sql);
        } catch (java.io.IOException | SQLException ex) {
            throw new AssertionError(ex);
        }
    }

    /**
     * 测试里三条句柄都指向同一个库，这里把它补成行业库的样子：美业用到的行业共用表（门店策略头与修订，
     * TDD-美业域迁移新库 B-2）按行业库设计稿建；工单补上并入的上下文列（B-3）。生产上它们在 {@code n_industry}，
     * 不进美业的私有 Flyway（主库的校验也不再管已迁的表）。
     */
    void industrySharedTables() {
        // 对照模式（-Dbeauty.test.industry-db=shared）：行业库的设计脚本建到主库上（已建过就跳过）
        try {
            if (count("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() "
                    + "AND table_name='ind_store_policy'") > 0) return;
            for (String script : java.util.List.of("db/n_industry/V1__industry_design.sql",
                    "db/n_industry/V2__beauty_supplement.sql"))
                for (String sql : BeautyIndustryDatabaseIT.statements(script)) execute(sql);
        } catch (java.io.IOException | SQLException ex) {
            throw new AssertionError(ex);
        }
    }

    private void execute(String sql) throws SQLException {
        try (var connection = source.getConnection(); var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private int count(String sql) throws SQLException {
        try (var connection = source.getConnection(); var statement = connection.createStatement();
                var rows = statement.executeQuery(sql)) {
            assertTrue(rows.next());
            return rows.getInt(1);
        }
    }

    /** 测试历史上建到「私有迁移 V9.1」的库：私有迁移退役后等同于按设计脚本建库。 */
    void baseNine() {
        initialize("migrate");
    }

    @Test
    void designTablesPassTheStartupCheckAndPrimaryHoldsOnlyTheOperationTable() throws SQLException {
        initialize("migrate");
        initialize("validate");
        initialize("migrate");
        initialize("validate");
        assertEquals(1, count("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()"
                + " AND table_name LIKE 'bty\\_%'" + (SEPARATE_INDUSTRY ? "" : " AND table_name='bty_appointment_operation'")));
        assertEquals(0, count("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()"
                + " AND table_name IN ('bty_flyway_history','flyway_schema_history')"));
    }

    @Test
    void missingTradeColumnIsRefused() throws SQLException {
        initialize("migrate");
        execute("ALTER TABLE ord_appointment_revision DROP COLUMN change_no");
        var failure = assertThrows(IllegalStateException.class, () -> initialize("validate"));
        assertTrue(failure.getMessage().contains("trade") && failure.getMessage().contains("ord_appointment_revision"),
                failure.getMessage());
    }

    @Test
    void missingOperationTableOnPrimaryIsRefused() throws SQLException {
        initialize("migrate");
        execute("DROP TABLE bty_appointment_operation");
        var failure = assertThrows(IllegalStateException.class, () -> initialize("validate"));
        assertTrue(failure.getMessage().contains("primary") && failure.getMessage().contains("bty_appointment_operation"),
                failure.getMessage());
    }

    @Test
    void missingIndustryColumnIsRefused() throws SQLException {
        initialize("migrate");
        try (var connection = industryHandle().getConnection(); var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE bty_work_order DROP COLUMN frozen_scope");
        }
        var failure = assertThrows(IllegalStateException.class, () -> initialize("validate"));
        assertTrue(failure.getMessage().contains("bty_work_order"), failure.getMessage());
    }

    @Test
    void industryFenceStructureDamageIsCorrupt() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(SEPARATE_INDUSTRY, "结构只在独立的行业库核对");
        for (String damage : new String[] {
                "ALTER TABLE bty_service_execution_fence DROP INDEX uk_bsef_task",
                "ALTER TABLE bty_service_execution_fence DROP CHECK ck_bsef_unit",
                "ALTER TABLE bty_service_execution_fence DROP CHECK ck_bsef_json_execution_no,"
                        + " ADD CONSTRAINT ck_bsef_json_execution_no CHECK (execution_no IS NOT NULL)",
                "DROP TRIGGER trg_bsef_immutable",
                "ALTER TABLE bty_service_execution_fence MODIFY intent_state varchar(32) CHARACTER SET utf8mb4"
                        + " COLLATE utf8mb4_bin NOT NULL",
                "ALTER TABLE bty_service_execution_fence MODIFY binding_json LONGTEXT CHARACTER SET utf8mb4"
                        + " COLLATE utf8mb4_unicode_ci NOT NULL"}) {
            isolatedDatabase();
            initialize("migrate");
            assertEquals(ServiceExecutionSchemaVerifier.Installation.INSTALLED,
                    new ServiceExecutionSchemaVerifier(industrySource).installation(), damage);
            try (var connection = industrySource.getConnection(); var statement = connection.createStatement()) {
                statement.execute(damage);
            }
            assertEquals(ServiceExecutionSchemaVerifier.Installation.CORRUPT,
                    new ServiceExecutionSchemaVerifier(industrySource).installation(), damage);
        }
    }
}

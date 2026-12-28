package ai.neargo.shop.beauty.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ai.neargo.shop.beauty.config.BeautyProperties;
import ai.neargo.shop.beauty.config.BeautySchemaCheck;
import com.mysql.cj.jdbc.MysqlDataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;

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
     * 本进程建过、还没删掉的一次性库。正常由 {@link #dropDatabases()} 在每个用例结束时删；
     * 这里的退出钩子只兜底，不能指望它删几百个：surefire 在测试进程退出 30 秒后会强制终止（halt），
     * 2026-12-23 查明本机残留 1500 多个库就是这样来的。
     */
    private static final java.util.Set<String> CREATED = java.util.concurrent.ConcurrentHashMap.newKeySet();
    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> drop(CREATED), "beauty-test-database-cleanup"));
    }
    /** 本实例建过的库。 */
    private final java.util.Set<String> own = new java.util.LinkedHashSet<>();

    /** 删掉本实例建的库。组合使用本类（不继承）的测试要在自己的 {@code @AfterEach} 里调。 */
    @AfterEach
    void dropDatabases() {
        drop(own);
        own.clear();
    }

    /** 逐个删，一个失败不影响其余；清理失败不影响测试结果，没删掉的留给退出钩子再试。 */
    private static void drop(java.util.Set<String> databases) {
        if (databases.isEmpty()) return;
        var admin = new MysqlDataSource();
        admin.setUrl(System.getProperty("beauty.test.admin-url"));
        admin.setUser("root");
        admin.setPassword(System.getenv().getOrDefault("BEAUTY_NATIVE_MYSQL_PASSWORD", ""));
        try (Connection connection = admin.getConnection(); var statement = connection.createStatement()) {
            for (String database : java.util.List.copyOf(databases)) {
                try {
                    statement.execute("DROP DATABASE IF EXISTS `" + database + "`");
                    CREATED.remove(database);
                } catch (SQLException failure) {
                    System.err.println("测试库没删掉：" + database + "，" + failure.getMessage());
                }
            }
        } catch (SQLException failure) {
            System.err.println("清理测试库时连不上 MySQL：" + failure.getMessage());
        }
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
        own.add(database);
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
            own.add(database + "_ind");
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
     * 美业私有迁移已退役（TDD-美业域迁移新库第 15 项）。{@code migrate}：按各库的设计脚本建表——交易表
     * 按 {@code db/n_trade}，行业表（含预约三表与资源预约，TDD-美业预约收口行业库 B3）按 {@code db/n_industry}；{@code validate}：跑启动时的
     * {@link ai.neargo.shop.beauty.config.BeautySchemaCheck}（只核对行业库，清单 M1）。
     */
    void initialize(String mode) {
        if ("migrate".equals(mode)) {
            if (industrySource == null) industrySharedTables();
            else industryDatabase();
            tradeTables();
        } else {
            ai.neargo.shop.beauty.config.BeautySchemaCheck.verify(industryHandle());
        }
    }

    /** 独立行业库：按 {@code db/n_industry} 建（已建过就跳过）。 */
    /** 行业表：独立模式建独立库，共用模式补到主库上；交易表（交易句柄测试里仍是主库）一并建。 */
    void industryTables() {
        if (industrySource == null) industrySharedTables();
        else industryDatabase();
        tradeTables();
    }

    /** 测试仍要的交易库表，按交易库设计 DDL 建在主库上（交易句柄测试里未单独绑定）。 */
    static final java.util.List<String> TRADE_TABLES =
            java.util.List.of(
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
            for (String sql : BeautyIndustryDatabaseIT.statements("db/n_industry/V1__industry_design.sql")) statement.execute(sql);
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
            for (String sql : BeautyIndustryDatabaseIT.statements("db/n_industry/V1__industry_design.sql")) execute(sql);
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
    void designTablesPassTheStartupCheckAndNoBeautyTableIsOnTrade() throws SQLException {
        initialize("migrate");
        initialize("validate");
        initialize("migrate");
        initialize("validate");
        // 预约三表与防重收进行业库后（TDD-美业预约收口行业库 B3），交易库上没有任何 bty_ 表
        if (SEPARATE_INDUSTRY)
            assertEquals(0, count("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()"
                    + " AND table_name LIKE 'bty\\_%'"));
        assertEquals(0, count("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()"
                + " AND table_name IN ('bty_flyway_history','flyway_schema_history','ord_appointment')"));
    }

    /** 行业库里不归美业序列的表（餐饮、行业共用 ind_*），按设计脚本建；美业表与散客登记（V11）留给美业 Flyway。 */
    void industryTablesWithoutBeauty() {
        try (var connection = industrySource.getConnection(); var statement = connection.createStatement()) {
            for (String sql : BeautyIndustryDatabaseIT.statements("db/n_industry/V1__industry_design.sql"))
                if (!sql.startsWith("CREATE TABLE `bty_") && !sql.startsWith("CREATE TABLE `rsv_")
                        && !sql.startsWith("CREATE TRIGGER bty_")
                        && !sql.startsWith("CREATE PROCEDURE bty_")
                        && !sql.startsWith("CREATE TABLE `ind_guest_registration`")) statement.execute(sql);
        } catch (java.io.IOException | SQLException ex) {
            throw new AssertionError(ex);
        }
    }

    /** 美业序列的 Flyway，停在 {@code target}（模拟只到某一版的库）。 */
    Flyway beautyFlyway(String target) {
        return Flyway.configure().dataSource(industrySource).locations(BeautySchemaCheck.LOCATION)
                .table(BeautySchemaCheck.HISTORY).baselineOnMigrate(true).baselineVersion("0")
                .placeholderReplacement(false).target(target).load();
    }

    private java.util.List<String> history() {
        return new JdbcTemplate(industrySource).queryForList("SELECT CONCAT(version,':',type,':',success) FROM "
                + BeautySchemaCheck.HISTORY + " WHERE version IS NOT NULL ORDER BY installed_rank", String.class);
    }

    /** 美业序列建的表（bty_*、rsv_*、散客登记）的列、索引、约束、触发器，用来比对两个库是不是同一个形态。 */
    static java.util.Map<String, java.util.List<String>> beautyShape(DataSource source) {
        var sql = new JdbcTemplate(source);
        String beauty = " AND (table_name LIKE 'bty\\_%' OR table_name LIKE 'rsv\\_%' OR table_name='ind_guest_registration') AND table_name<>'"
                + BeautySchemaCheck.HISTORY + "'";
        var shape = new java.util.LinkedHashMap<String, java.util.List<String>>();
        shape.put("columns", sql.queryForList("SELECT CONCAT_WS('|',table_name,ordinal_position,column_name,column_type,"
                + "is_nullable,IFNULL(column_default,'~'),IFNULL(collation_name,'~'),column_comment) FROM information_schema.columns "
                + "WHERE table_schema=DATABASE()" + beauty + " ORDER BY table_name,ordinal_position", String.class));
        shape.put("indexes", sql.queryForList("SELECT CONCAT_WS('|',table_name,index_name,non_unique,seq_in_index,column_name,expression,collation,is_visible) "
                + "FROM information_schema.statistics WHERE table_schema=DATABASE()" + beauty
                + " ORDER BY table_name,index_name,seq_in_index", String.class));
        // MySQL 重建 ASCII 状态列时会给 CHECK 内的字符串字面量补 _ascii 前缀。
        shape.put("checks", sql.queryForList("SELECT CONCAT_WS('|',t.table_name,c.constraint_name,REPLACE(REPLACE(REPLACE("
                + "c.check_clause,'_latin1',''),'_utf8mb4',''),'_ascii','')) FROM information_schema.check_constraints c "
                + "JOIN information_schema.table_constraints t ON t.constraint_schema=c.constraint_schema "
                + "AND t.constraint_name=c.constraint_name WHERE c.constraint_schema=DATABASE()"
                + beauty.replace("table_name", "t.table_name") + " ORDER BY 1", String.class));
        shape.put("triggers", sql.queryForList("SELECT CONCAT_WS('|',trigger_name,event_object_table,action_timing,"
                + "event_manipulation) FROM information_schema.triggers WHERE trigger_schema=DATABASE() ORDER BY 1",
                String.class));
        shape.put("routines", sql.queryForList("SELECT CONCAT_WS('|',routine_name,security_type,sql_data_access)"
                + " FROM information_schema.routines WHERE routine_schema=DATABASE() AND routine_name LIKE 'bty_%'"
                + " ORDER BY 1", String.class));
        return shape;
    }

    @Test
    void beautyFlywayBuildsTheDesignShapeOnAnIndustryDatabaseWithoutBeautyTables() throws SQLException {
        org.junit.jupiter.api.Assumptions.assumeTrue(SEPARATE_INDUSTRY, "美业序列建在独立的行业库上");
        industryTablesWithoutBeauty();
        var ready = BeautySchemaCheck.initialize(industrySource, BeautyProperties.MigrationMode.MIGRATE);
        assertEquals(BeautySchemaCheck.LATEST, ready.version());
        assertEquals(java.util.List.of("0:BASELINE:1", "1:SQL:1", "2:SQL:1", "3:SQL:1", "4:SQL:1", "5:SQL:1", "6:SQL:1",
                "7:SQL:1", "8:SQL:1", "9:SQL:1", "10:SQL:1", "11:SQL:1",
                "12:SQL:1", "13:SQL:1", "14:SQL:1", "15:SQL:1", "16:SQL:1", "17:SQL:1", "18:SQL:1", "19:SQL:1",
                "20:SQL:1", "21:SQL:1"), history());
        // 再跑一次是空操作；只核对也通过
        BeautySchemaCheck.initialize(industrySource, BeautyProperties.MigrationMode.MIGRATE);
        assertEquals(BeautySchemaCheck.LATEST, BeautySchemaCheck.verify(industrySource).version());
        assertEquals(22, history().size());
        // 与按设计 DDL（测试夹具）建的库同一形态：设计 DDL 只是目标文档，形态以迁移为准、两者不许漂移
        var flywayShape = beautyShape(industrySource);
        isolatedDatabase();
        industryDatabase();
        var designShape = beautyShape(industrySource);
        for (var part : flywayShape.keySet())
            assertEquals(designShape.get(part), flywayShape.get(part), part + " drift between beauty Flyway and design DDL");
        assertTrue(flywayShape.get("triggers").size() == 8 && flywayShape.get("columns").size() > 400);
    }

    @Test
    void readColumnsBackfillFromSixteenWithoutChangingAudit() {
        org.junit.jupiter.api.Assumptions.assumeTrue(SEPARATE_INDUSTRY);
        industryTablesWithoutBeauty();
        beautyFlyway("16").migrate();
        var db = new JdbcTemplate(industrySource);
        db.update("""
                INSERT INTO bty_work_order (entity_no,work_order_no,appointment_no,store_no,customer_ref,
                  status,scope_revision,scope_frozen,created_at) VALUES ('E','W','AP','S','C','OPEN',1,0,'2026-01-01')
                """);
        db.update("""
                INSERT INTO bty_service_submission (entity_no,submission_no,store_no,work_order_no,appointment_no,
                  action,request_key_hash,payload_hash,status,frozen_command,updated_at,version)
                VALUES ('E','1','S','W',NULL,'STORE_SALE',REPEAT('1',64),REPEAT('2',64),'BOUND','{}','2026-01-02',3),
                  ('E','2','S',NULL,'AP','APPOINTMENT_PREPAY',REPEAT('3',64),REPEAT('4',64),'BOUND','{}','2026-01-02',3)
                """);
        BookingSeed.staff(db, 1);
        db.update("""
                INSERT INTO rsv_booking (entity_no,hold_no,store_no,source_type,source_no,status)
                VALUES ('E','HOLD','S','APPOINTMENT','AP','CONFIRMED')
                """);
        db.update("""
                INSERT INTO rsv_booking_segment (entity_no,segment_no,occupation_no,logical_demand_no,resource_no,
                  source_group_ref,role_slot,qty,qualification_json,actual_start_at,expected_end_at,updated_at,version)
                VALUES ('E','1','HOLD','L','R1','I:1','MAIN',1,'{}','2026-01-01','2026-01-02','2026-01-02',2)
                """);
        db.update("""
                INSERT INTO rsv_booking_unit (entity_no,unit_no,hold_no,store_no,resource_no,bucket_no,
                  start_at,end_at,qty,source_line_ref,status,updated_at,version)
                VALUES ('E','1','HOLD','S','R1','1','2026-01-01','2026-01-02',1,'I:1','HELD','2026-01-02',2)
                """);
        beautyFlyway("18").migrate();
        assertEquals(1, count(industrySource, "SELECT COUNT(*) FROM rsv_booking_unit WHERE source_appointment_no='AP'"));
        assertEquals(2, count(industrySource, "SELECT COUNT(*) FROM bty_service_submission"
                + " WHERE order_store_no='S' AND paid_opened_at='2026-01-01' AND prepay_confirmed=0"));
        BeautySchemaCheck.initialize(industrySource, BeautyProperties.MigrationMode.MIGRATE);
        assertEquals(0, count(industrySource, """
                SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()
                AND ((table_name='rsv_booking_unit' AND column_name='source_appointment_no')
                OR (table_name='bty_service_submission' AND column_name IN ('order_store_no','paid_opened_at','prepay_confirmed')))
                """));
        assertEquals(1, count(industrySource, "SELECT COUNT(*) FROM rsv_booking_unit"
                + " WHERE hold_no='HOLD' AND updated_at='2026-01-02' AND version=2"));
        assertEquals(2, count(industrySource, "SELECT COUNT(*) FROM bty_service_submission"
                + " WHERE updated_at='2026-01-02' AND version=3"));
        assertEquals(1, count(industrySource, """
                SELECT COUNT(*) FROM rsv_booking_segment WHERE source_appointment_no='AP' AND resource_personnel_no='P1'
                  AND updated_at='2026-01-02' AND version=2
                """));
    }

    @Test
    void existingUntrackedBeautyTablesAreAdoptedAtBaselineOne() throws SQLException {
        org.junit.jupiter.api.Assumptions.assumeTrue(SEPARATE_INDUSTRY, "美业序列建在独立的行业库上");
        industryTablesWithoutBeauty();
        beautyFlyway("1").migrate();
        new JdbcTemplate(industrySource).execute("DROP TABLE " + BeautySchemaCheck.HISTORY); // .61 的样子：表在、没有历史
        // 只核对：没有历史表时按实体列核对，缺本期新列就拒绝启动
        var refused = assertThrows(IllegalStateException.class, () -> BeautySchemaCheck.verify(industrySource));
        assertTrue(refused.getMessage().contains("bty_service_submission"), refused.getMessage());
        var ready = BeautySchemaCheck.initialize(industrySource, BeautyProperties.MigrationMode.MIGRATE);
        assertEquals(BeautySchemaCheck.LATEST, ready.version());
        assertEquals(java.util.List.of("1:BASELINE:1", "2:SQL:1", "3:SQL:1", "4:SQL:1", "5:SQL:1", "6:SQL:1",
                "7:SQL:1", "8:SQL:1", "9:SQL:1", "10:SQL:1", "11:SQL:1",
                "12:SQL:1", "13:SQL:1", "14:SQL:1", "15:SQL:1", "16:SQL:1", "17:SQL:1", "18:SQL:1", "19:SQL:1",
                "20:SQL:1", "21:SQL:1"), history());
        assertEquals(1, count(industrySource, "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE()"
                + " AND table_name='bty_service_submission' AND column_name='trade_state'"));
    }

    @Test
    void validateRefusesAPendingBeautyMigration() {
        org.junit.jupiter.api.Assumptions.assumeTrue(SEPARATE_INDUSTRY, "美业序列建在独立的行业库上");
        industryTablesWithoutBeauty();
        beautyFlyway("1").migrate();
        assertThrows(RuntimeException.class, () -> BeautySchemaCheck.verify(industrySource));
        BeautySchemaCheck.initialize(industrySource, BeautyProperties.MigrationMode.MIGRATE);
        assertEquals(BeautySchemaCheck.LATEST, BeautySchemaCheck.verify(industrySource).version());
    }

    private static int count(DataSource source, String sql) {
        return new JdbcTemplate(source).queryForObject(sql, Integer.class);
    }

    @Test
    void missingAppointmentRevisionColumnOnIndustryIsRefused() throws SQLException {
        initialize("migrate");
        try (var connection = industryHandle().getConnection(); var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE bty_appointment_revision DROP COLUMN request_key_hash");
        }
        var failure = assertThrows(IllegalStateException.class, () -> initialize("validate"));
        assertTrue(failure.getMessage().contains("bty_appointment_revision"), failure.getMessage());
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

    /** 手工执行一份脚本，不经 Flyway，正式库就是这样做的。 */
    private static void byHand(JdbcTemplate sql, String script) {
        try {
            for (String statement : BeautyIndustryDatabaseIT.statements("db/industry/beauty/" + script))
                sql.execute(statement);
        } catch (java.io.IOException ex) {
            throw new AssertionError(ex);
        }
    }

    /**
     * 新包在第二批脚本执行前后都能启动（没有历史表时只按实体列核对）：.61 是 root 手工执行、先换包后删列，
     * 停在 V7、V8、V9 的库都要过得去。旧列删掉之前新列已补齐，之后仍在。
     * 散客登记的 V11 先于 V10（甚至先于 V8）手工执行也成立；V12（补做排的预约）、V13（过敏提醒）、V14（服务单码）、V15（待确认的加项）同样。
     * 少执行其中一份，新包都拒绝启动。
     */
    @Test
    void untrackedDatabasePassesTheStartupCheckAtEveryStepOfTheSecondBatch() {
        org.junit.jupiter.api.Assumptions.assumeTrue(SEPARATE_INDUSTRY, "美业序列建在独立的行业库上");
        industryTablesWithoutBeauty();
        var sql = new JdbcTemplate(industrySource);
        beautyFlyway("7").migrate();
        sql.update("INSERT INTO bty_service_submission (entity_no,submission_no,store_no,work_order_no,action,"
                + "request_key_hash,payload_hash,status,frozen_command,next_retry_at,trade_state,trade_paid_minor)"
                + " VALUES ('E','OLD','S','W','STORE_SALE',REPEAT('a',64),REPEAT('b',64),'BOUND','{}',NOW(3),'PAID',70)");
        sql.execute("RENAME TABLE " + BeautySchemaCheck.HISTORY + " TO kept_history");
        var refused = assertThrows(IllegalStateException.class, () -> BeautySchemaCheck.verify(industrySource));
        assertTrue(refused.getMessage().contains("ind_guest_registration"), refused.getMessage());
        byHand(sql, "V11__guest_registration.sql");
        byHand(sql, "V11__guest_registration.sql"); // 可以重跑
        refused = assertThrows(IllegalStateException.class, () -> BeautySchemaCheck.verify(industrySource));
        assertTrue(refused.getMessage().contains("redo_appointment_no"), refused.getMessage());
        byHand(sql, "V12__redo_appointment.sql");
        refused = assertThrows(IllegalStateException.class, () -> BeautySchemaCheck.verify(industrySource));
        assertTrue(refused.getMessage().contains("bty_customer_allergy"), refused.getMessage());
        byHand(sql, "V13__customer_allergy.sql");
        byHand(sql, "V13__customer_allergy.sql"); // 可以重跑
        refused = assertThrows(IllegalStateException.class, () -> BeautySchemaCheck.verify(industrySource));
        assertTrue(refused.getMessage().contains("bty_work_order_pass"), refused.getMessage());
        byHand(sql, "V14__work_order_pass.sql");
        byHand(sql, "V14__work_order_pass.sql"); // 可以重跑
        refused = assertThrows(IllegalStateException.class, () -> BeautySchemaCheck.verify(industrySource));
        assertTrue(refused.getMessage().contains("bty_item_proposal"), refused.getMessage());
        byHand(sql, "V15__item_proposal.sql");
        byHand(sql, "V15__item_proposal.sql"); // 可以重跑
        refused = assertThrows(IllegalStateException.class, () -> BeautySchemaCheck.verify(industrySource));
        assertTrue(refused.getMessage().contains("source_appointment_no"), refused.getMessage());
        byHand(sql, "V17__submission_scope.sql");
        refused = assertThrows(IllegalStateException.class, () -> BeautySchemaCheck.verify(industrySource));
        assertTrue(refused.getMessage().contains("source_appointment_no"), refused.getMessage());
        byHand(sql, "V18__overdue_scope.sql");
        refused = assertThrows(IllegalStateException.class, () -> BeautySchemaCheck.verify(industrySource));
        assertTrue(refused.getMessage().contains("bty_due"), refused.getMessage());
        byHand(sql, "V19__reduce_booking_writes.sql");
        refused = assertThrows(IllegalStateException.class, () -> BeautySchemaCheck.verify(industrySource));
        assertTrue(refused.getMessage().contains("idx_rcs_overdue"), refused.getMessage());
        byHand(sql, "V20__overdue_access.sql");
        refused = assertThrows(IllegalStateException.class, () -> BeautySchemaCheck.verify(industrySource));
        assertTrue(refused.getMessage().contains("idx_rcs_busy"), refused.getMessage());
        byHand(sql, "V21__segment_usage.sql");
        sql.execute("RENAME TABLE kept_history TO " + BeautySchemaCheck.HISTORY);
        for (String version : java.util.List.of("7", "8", "9", "10")) {
            beautyFlyway(version).migrate();
            sql.execute("RENAME TABLE " + BeautySchemaCheck.HISTORY + " TO kept_history");
            BeautySchemaCheck.verify(industrySource);
            sql.execute("RENAME TABLE kept_history TO " + BeautySchemaCheck.HISTORY);
            assertEquals("7".equals(version) ? null : 70L, sql.queryForObject(
                    "SELECT trade_paid_amount FROM bty_service_submission", Long.class));
        }
        assertEquals(0, count(industrySource, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()"
                + " AND table_name IN ('bty_service_execution_fence','bty_service_execution_stock_intent',"
                + "'bty_source_observation')"));
    }
}

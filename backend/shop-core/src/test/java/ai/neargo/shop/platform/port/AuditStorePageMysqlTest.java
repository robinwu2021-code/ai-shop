package ai.neargo.shop.platform.port;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.platform.mapper.PlatformMappers;
import ai.neargo.shop.spi.platform.AuditLogPort.StoreEntry;
import ai.neargo.shop.spi.platform.AuditLogPort.StoreQuery;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 按快照里的主体与门店查审计（TDD-店内操作记录查询）：两种表结构都在真 MySQL 上跑，H2 没有 JSON_EXTRACT。 */
@EnabledIfEnvironmentVariable(named = "SHOP_TEST_DB", matches = "(?i)mysql")
class AuditStorePageMysqlTest {
    private static final String SCHEMA = "shopt_audit_"
            + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    private static final Instant T0 = Instant.parse("2026-12-20T00:00:00Z");
    private static final List<String> ACTIONS = List.of("BEAUTY_TASK_ASSIGN", "BEAUTY_WORK_ORDER_CANCEL");

    private JdbcTemplate jdbc;

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static DriverManagerDataSource mysql(String database) {
        return new DriverManagerDataSource(env("SHOP_TEST_MYSQL_URL", "jdbc:mysql://127.0.0.1:"
                + env("SHOP_TEST_MYSQL_PORT", "3499")) + "/" + database
                + "?useSSL=false&allowPublicKeyRetrieval=true&connectionTimeZone=UTC",
                env("SHOP_TEST_MYSQL_USER", "root"), env("SHOP_TEST_MYSQL_PASSWORD", "shoptest"));
    }

    @BeforeEach
    void createSchema() {
        new JdbcTemplate(mysql("")).execute("CREATE DATABASE IF NOT EXISTS " + SCHEMA + " CHARACTER SET utf8mb4");
        jdbc = new JdbcTemplate(mysql(SCHEMA));
        jdbc.execute("DROP TABLE IF EXISTS sys_audit_log");
    }

    @AfterAll
    static void dropSchema() {
        new JdbcTemplate(mysql("")).execute("DROP DATABASE IF EXISTS " + SCHEMA);
    }

    private AuditLogPortImpl port(String shape) throws Exception {
        if ("design".equals(shape)) {
            String ddl = Files.readString(Path.of("../../docs/technical/design/schema/ddl-target/02-n_common.sql"));
            int start = ddl.indexOf("CREATE TABLE `sys_audit_log`");
            jdbc.execute(ddl.substring(start, ddl.indexOf(";\n", start)));
        } else {
            jdbc.execute("CREATE TABLE sys_audit_log (id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_no VARCHAR(32),"
                    + " staff_no VARCHAR(64), staff_name VARCHAR(64), op_action VARCHAR(64), target VARCHAR(128),"
                    + " detail VARCHAR(500), at BIGINT, created_at DATETIME DEFAULT CURRENT_TIMESTAMP, ip VARCHAR(64),"
                    + " client_type VARCHAR(16), critical TINYINT, before_json TEXT, after_json TEXT)");
        }
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(PlatformMappers.AuditLogMapper.class);
        config.addMapper(PlatformMappers.AuditRecordMapper.class);
        var global = new GlobalConfig();
        global.setBanner(false);
        var interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor());
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(jdbc.getDataSource());
        factory.setConfiguration(config);
        factory.setGlobalConfig(global);
        factory.setPlugins(interceptor);
        var session = new SqlSessionTemplate(factory.getObject());
        return new AuditLogPortImpl(session.getMapper(PlatformMappers.AuditLogMapper.class),
                session.getMapper(PlatformMappers.AuditRecordMapper.class), shape, true);
    }

    private void row(String shape, String source, String action, String target, String after, Instant at) {
        if ("design".equals(shape)) {
            jdbc.update("INSERT INTO sys_audit_log(tenant_no,source_system,resource_type,action,resource_no,reason,"
                    + "critical,operator_ref,operator_name,after_masked,occurred_at)"
                    + " VALUES ('MAIN',?,'SHOP_TARGET',?,?,'說明',1,'U1','小美',?,?)",
                    source, action, target, after, LocalDateTime.ofInstant(at, ZoneOffset.UTC));
        } else if ("SHOP".equals(source)) {
            jdbc.update("INSERT INTO sys_audit_log(tenant_no,op_action,target,detail,critical,staff_no,staff_name,"
                    + "after_json,at) VALUES ('MAIN',?,?,'說明',1,'U1','小美',?,?)",
                    action, target, after, at.toEpochMilli());
        }
    }

    private static String snapshot(String entity, String store, String more) {
        return "{\"entityNo\":\"" + entity + "\",\"storeNo\":\"" + store + "\"" + more + "}";
    }

    private static StoreQuery query(List<String> actions, String refNo, Instant from, Instant to, long page,
            long size) {
        return new StoreQuery("E1", "S1", actions, refNo, List.of("workOrderNo", "appointmentNo"), from, to, page,
                size);
    }

    /** 别的商家、别的店、支付写的、没点名的动作、没有快照的，都不出来。 */
    @ParameterizedTest
    @ValueSource(strings = {"design", "legacy"})
    void onlyThisStoreAndTheNamedActions(String shape) throws Exception {
        var port = port(shape);
        row(shape, "SHOP", "BEAUTY_TASK_ASSIGN", "W1", snapshot("E1", "S1", ""), T0);
        row(shape, "SHOP", "BEAUTY_TASK_ASSIGN", "W2", snapshot("E2", "S1", ""), T0);
        row(shape, "SHOP", "BEAUTY_TASK_ASSIGN", "W3", snapshot("E1", "S2", ""), T0);
        row(shape, "SHOP", "BEAUTY_TASK_ASSIGN", "W4", snapshot("e1", "s1", ""), T0);
        row(shape, "SHOP", "MERCHANT_AUDIT", "W5", snapshot("E1", "S1", ""), T0);
        row(shape, "PAY", "BEAUTY_TASK_ASSIGN", "W6", snapshot("E1", "S1", ""), T0);
        row(shape, "SHOP", "BEAUTY_TASK_ASSIGN", "W7", null, T0);
        row(shape, "SHOP", "BEAUTY_TASK_ASSIGN", "W8", "\"不是對象\"", T0);

        var page = port.storePage(query(ACTIONS, null, T0, T0.plusSeconds(1), 1, 20));
        assertThat(page.total()).isEqualTo(1);
        assertThat(page.records()).singleElement().satisfies(entry -> {
            assertThat(entry.target()).isEqualTo("W1");
            assertThat(entry.action()).isEqualTo("BEAUTY_TASK_ASSIGN");
            assertThat(entry.detail()).isEqualTo("說明");
            assertThat(entry.critical()).isTrue();
            assertThat(entry.operatorNo()).isEqualTo("U1");
            assertThat(entry.operatorName()).isEqualTo("小美");
            assertThat(entry.afterJson()).contains("\"E1\"");
            assertThat(entry.at()).isEqualTo(T0);
        });
    }

    /** 单号对审计对象，也对快照里的号；时间左闭右开；从新到旧分页。 */
    @ParameterizedTest
    @ValueSource(strings = {"design", "legacy"})
    void filtersAndPages(String shape) throws Exception {
        var port = port(shape);
        row(shape, "SHOP", "BEAUTY_TASK_ASSIGN", "W1", snapshot("E1", "S1", ",\"appointmentNo\":\"A1\""), T0);
        row(shape, "SHOP", "BEAUTY_WORK_ORDER_CANCEL", "A1", snapshot("E1", "S1", ""), T0.plusSeconds(60));
        row(shape, "SHOP", "BEAUTY_TASK_ASSIGN", "W2", snapshot("E1", "S1", ",\"note\":\"A1\""),
                T0.plusSeconds(120));
        row(shape, "SHOP", "BEAUTY_TASK_ASSIGN", "A1", snapshot("E1", "S2", ""), T0.plusSeconds(60));
        Instant end = T0.plusSeconds(121);

        assertThat(port.storePage(query(ACTIONS, "A1", T0, end, 1, 20)).records()).extracting(StoreEntry::target)
                .containsExactly("A1", "W1");
        assertThat(port.storePage(query(List.of("BEAUTY_WORK_ORDER_CANCEL"), null, T0, end, 1, 20)).records())
                .extracting(StoreEntry::target).containsExactly("A1");
        assertThat(port.storePage(query(ACTIONS, null, T0, T0.plusSeconds(120), 1, 20)).total()).isEqualTo(2);
        assertThat(port.storePage(query(ACTIONS, "x' OR '1'='1", T0, end, 1, 20)).total()).isZero();
        var second = port.storePage(query(ACTIONS, null, T0, end, 2, 2));
        assertThat(second.total()).isEqualTo(3);
        assertThat(second.records()).extracting(StoreEntry::target).containsExactly("W1");
    }

    /** 旧表的快照是文本列：写坏的行跳过，不让整个查询报错。 */
    @Test
    void brokenLegacySnapshotIsSkipped() throws Exception {
        var port = port("legacy");
        row("legacy", "SHOP", "BEAUTY_TASK_ASSIGN", "W1", "{broken", T0);
        row("legacy", "SHOP", "BEAUTY_TASK_ASSIGN", "W2", snapshot("E1", "S1", ""), T0);
        assertThat(port.storePage(query(ACTIONS, null, T0, T0.plusSeconds(1), 1, 20)).records())
                .extracting(StoreEntry::target).containsExactly("W2");
    }

    /** 真写真读：经 record 落下的行查得到，时刻不偏时区。 */
    @Test
    void readsBackWhatRecordWrote() throws Exception {
        var port = port("design");
        Instant before = Instant.now().minusSeconds(5);
        port.record("BEAUTY_TASK_ASSIGN", "W1", "換技師", false, null, snapshot("E1", "S1", ""));
        assertThat(port.storePage(query(ACTIONS, "W1", before, Instant.now().plusSeconds(5), 1, 20)).records())
                .singleElement().satisfies(entry -> assertThat(entry.detail()).isEqualTo("換技師"));
    }
}

package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 会员营销库 V13 起（库-14）：在 V12 的存量结构和存量数据上补约束、改金额列名。 */
@EnabledIfEnvironmentVariable(named = "COMMERCE_MYSQL_URL", matches = "jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*")
class MemberTargetSchemaMysqlTest {
    private static final String CHECK = "-- 核对：";

    private final String schema = "member_target_" + UUID.randomUUID().toString().replace("-", "");
    private JdbcTemplate root;
    private DriverManagerDataSource source;
    private JdbcTemplate db;

    @BeforeEach
    void databaseBeforeV13() {
        String url = System.getenv("COMMERCE_MYSQL_URL");
        String user = System.getenv("COMMERCE_MYSQL_USER");
        String password = System.getenv("COMMERCE_MYSQL_PASSWORD");
        root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        root.execute("CREATE DATABASE " + schema);
        source = new DriverManagerDataSource(url.replace("/?", "/" + schema + "?"), user, password);
        db = new JdbcTemplate(source);
        migrateTo("12");
    }

    private int migrateTo(String version) {
        return Flyway.configure().dataSource(source)
                .locations(MemberSchemaConfig.LOCATION).table(MemberSchemaConfig.HISTORY_TABLE)
                .target(version).load().migrate().migrationsExecuted;
    }

    @AfterEach
    void drop() {
        root.execute("DROP DATABASE IF EXISTS " + schema);
    }

    @Test
    void stockRowsAreKeptAndNullsAreFilled() {
        db.update("INSERT INTO pmt_quota (quota_no, target_type, target_no, quota_dimension, updated_at)"
                + " VALUES ('Q1', 'ACTIVITY', 'A1', 'TOTAL', '2026-12-01 08:00:00')");
        db.update("INSERT INTO pmt_quota (quota_no, target_type, target_no, quota_dimension, user_no, activity_no)"
                + " VALUES ('Q2', 'ACTIVITY', 'A1', 'PER_USER', 'U1', 'A1'),"
                + " ('Q3', 'ACTIVITY', 'A1', 'PER_USER', 'U2', 'A1')");
        db.update("INSERT INTO ent_template (template_no, version_no) VALUES ('T1', 'V1'), ('T1', 'V2')");
        db.update("INSERT INTO mbr_reach_log (task_no, member_no) VALUES ('R1', 'M1'), ('R1', 'M2')");
        assertThat(hits()).as("干净的数据，核对语句都没有结果").isEmpty();

        assertThat(migrateTo("13")).isOne();

        assertThat(db.queryForMap("SELECT tenant_no, user_no, CAST(updated_at AS CHAR) AS updated FROM pmt_quota"
                + " WHERE quota_no = 'Q1'")).as("空值补齐，更新时间不动")
                .containsEntry("tenant_no", "MAIN").containsEntry("user_no", "")
                .containsEntry("updated", "2026-12-01 08:00:00.000");
        assertThat(count("pmt_quota")).isEqualTo(3);
        assertThat(count("ent_template")).isEqualTo(2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = ?"
                + " AND column_name = 'updated_at' AND data_type = 'timestamp'", Integer.class, schema)).isZero();
    }

    @Test
    void newKeysRejectDuplicatesAndStillAllowWhatTheCodeWrites() {
        migrateTo("13");

        accepts("INSERT INTO ent_template (template_no, version_no) VALUES ('T1', 'V1')");
        accepts("INSERT INTO ent_template (template_no, version_no) VALUES ('T1', 'V2')");
        rejects("INSERT INTO ent_template (template_no, version_no) VALUES ('T2', 'V2')", "uk_template_version");

        String quota = "INSERT INTO pmt_quota"
                + " (quota_no, target_type, target_no, quota_dimension, user_no, activity_no) VALUES ";
        accepts(quota + "('Q1', 'ACTIVITY', 'A1', 'TOTAL', '', 'A1')");
        accepts(quota + "('Q2', 'ACTIVITY', 'A1', 'PER_USER', 'U1', 'A1')");
        accepts(quota + "('Q3', 'ACTIVITY', 'A1', 'PER_USER', 'U2', 'A1')");
        rejects(quota + "('Q4', 'ACTIVITY', 'A1', 'PER_USER', 'U2', 'A1')", "uk_quota_target");
        rejects(quota + "('Q1', 'ACTIVITY', 'A2', 'TOTAL', '', 'A2')", "uk_quota_no");

        String reach = "INSERT INTO mbr_reach_log (task_no, member_no, reach_no) VALUES ";
        accepts(reach + "('R1', 'M1', NULL)");
        accepts(reach + "('R1', 'M2', NULL)");
        rejects(reach + "('R1', 'M2', NULL)", "uk_mbr_reach_task_member");

        accepts("INSERT INTO mbr_setting (entity_no) VALUES ('E1')");
        rejects("INSERT INTO mbr_setting (entity_no) VALUES ('E1')", "uk_mbr_setting_entity");
    }

    @Test
    void amountColumnsAreRenamedAndValuesStay() {
        db.update("INSERT INTO ent_usage (usage_no, amount_minor) VALUES ('US1', 1234)");
        db.update("INSERT INTO ent_ledger (entry_no, instance_no, asset_seq, principal_delta)"
                + " VALUES ('L1', 'I1', 1, -5)");
        migrateTo("13");

        assertThat(migrateTo("14")).isOne();

        assertThat(db.queryForObject("SELECT amount FROM ent_usage", Long.class)).isEqualTo(1234L);
        assertThat(db.queryForObject("SELECT principal_delta_amount FROM ent_ledger", Long.class)).isEqualTo(-5L);
        assertThat(db.queryForList("SELECT CONCAT(table_name, '.', column_name) FROM information_schema.columns"
                + " WHERE table_schema = ? AND column_name LIKE '%\\_minor'", String.class, schema)).isEmpty();
    }

    @Test
    void millisecondColumnsBecomeUtcTimes() {
        migrateTo("14");
        db.update("INSERT INTO mbr_member (member_no, scope_no, entity_no, person_no, joined_at, updated_at)"
                + " VALUES ('M1', 'E1', 'E1', 'P1', 1767225600123, '2026-12-01')");
        db.update("INSERT INTO mbr_member (member_no, scope_no, entity_no, person_no)"
                + " VALUES ('M2', 'E1', 'E1', 'P2')");

        assertThat(migrateTo("15")).isOne();

        assertThat(db.queryForMap("SELECT CAST(joined_at AS CHAR) AS joined, last_order_at,"
                + " CAST(updated_at AS CHAR) AS updated FROM mbr_member WHERE member_no = 'M1'"))
                .containsEntry("joined", "2026-01-01 00:00:00.123").containsEntry("last_order_at", null)
                .containsEntry("updated", "2026-12-01 00:00:00.000");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM mbr_member WHERE joined_at IS NULL", Integer.class)).isOne();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = ?"
                + " AND column_name LIKE '%\\_ms'", Integer.class, schema)).isZero();
    }

    @ParameterizedTest(name = "{0}: {2}")
    @CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
            pmt_activity | activity_no | ('A1'), ('A1')
            pmt_activity | activity_no | (NULL)
            pmt_activity_version | tenant_no, version_no, activity_no, version_index | \
                (NULL,'V1','A1',1), ('MAIN','V1','A1',2)
            pmt_activity_version | tenant_no, version_no, activity_no, version_index | \
                (NULL,'V1','A1',1), ('MAIN','V2','A1',1)
            pmt_reservation | reservation_no, reservation_type, source_key | \
                ('R1','SV_ISSUE','K1'), ('R1','SV_ISSUE','K2')
            pmt_reservation | reservation_no, reservation_type, source_key | \
                ('R1','SV_ISSUE','K1'), ('R2','SV_ISSUE','K1')
            pmt_quota | quota_no, target_type, target_no, quota_dimension, user_no | \
                ('Q1','ACTIVITY','A1','TOTAL',NULL), ('Q2','ACTIVITY','A1','TOTAL','')
            pmt_quota | quota_no, target_type, target_no, quota_dimension, user_no | \
                ('Q1','ACTIVITY','A1','PER_USER',NULL)
            ent_template | template_no, version_no | ('T1','V1'), ('T2','V1')
            ent_issue_batch | batch_no | ('B1'), ('B1')
            ent_grant | tenant_no, grant_no | (NULL,'G1'), ('MAIN','G1')
            ent_instance | instance_no, grant_no, unit_index | ('I1','G1',1), ('I1','G1',2)
            ent_instance | instance_no, grant_no, unit_index | ('I1','G1',1), ('I2','G1',1)
            ent_ledger | entry_no, instance_no, asset_seq | ('L1','I1',1), ('L1','I1',2)
            ent_ledger | entry_no, instance_no, asset_seq | ('L1','I1',1), ('L2','I1',1)
            ent_usage | usage_no | (NULL)
            mbr_level_rule | rule_no, version_no | ('R1','V1'), ('R2','V1')
            mbr_setting | entity_no | ('E1'), ('E1')
            mbr_reach_log | reach_no, task_no, member_no | ('N1','T1','M1'), ('N1','T1','M2')
            mbr_reach_log | reach_no, task_no, member_no | (NULL,'T1','M1'), (NULL,'T1','M1')
            sv_issuer | issuer_no, version_no | ('S1','V1'), ('S2','V1')
            """)
    void dirtyRowsAreFoundByTheCheckAndStopTheMigration(String table, String columns, String rows) {
        db.update("INSERT INTO " + table + " (" + columns + ") VALUES " + rows);
        int before = count(table);

        assertThat(hits()).as("执行前的核对语句能查出来").isNotEmpty()
                .allMatch(sql -> sql.contains(" FROM " + table + " "));
        assertThatThrownBy(() -> migrateTo("13")).isInstanceOf(FlywayException.class)
                .hasStackTraceContaining(table);

        assertThat(count(table)).as("一行不丢").isEqualTo(before);
    }

    /** 有结果的核对语句。 */
    private List<String> hits() {
        List<String> checks = MemberSchemaMysqlTest.script("V13__target_constraints.sql").lines()
                .filter(line -> line.startsWith(CHECK))
                .map(line -> line.substring(CHECK.length(), line.length() - 1)).toList();
        assertThat(checks).isNotEmpty();
        return checks.stream().filter(sql -> !db.queryForList(sql).isEmpty()).toList();
    }

    private void accepts(String sql) {
        assertThatCode(() -> db.update(sql)).doesNotThrowAnyException();
    }

    private void rejects(String sql, String key) {
        assertThatThrownBy(() -> db.update(sql)).isInstanceOf(DuplicateKeyException.class).hasMessageContaining(key);
    }

    private int count(String table) {
        return db.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }
}

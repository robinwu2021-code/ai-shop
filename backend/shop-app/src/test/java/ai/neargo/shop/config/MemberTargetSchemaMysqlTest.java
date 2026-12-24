package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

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
                + " AND column_name = 'updated_at' AND data_type = 'timestamp' AND table_name NOT LIKE 'rvw\\_%'",
                Integer.class, schema)).as("评价三张表待迁出，设计里不改").isZero();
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

    /** V14、V15 动到的每张表放一行、每一列都有值，两份一起执行：金额只换列名，时间换成同一刻，其余一格不变。 */
    @Test
    void everyTouchedColumnKeepsItsValueThroughV14AndV15() {
        migrateTo("13");
        var renames = new TreeMap<String, Map<String, String>>();
        String table = null;
        for (String line : MemberSchemaMysqlTest.script("V14__amount_columns.sql").lines().toList()) {
            var alter = Pattern.compile("^ALTER TABLE `(\\w+)`").matcher(line);
            if (alter.find()) table = alter.group(1);
            var rename = Pattern.compile("(?:RENAME|CHANGE) COLUMN `(\\w+)`(?: TO)? `(\\w+)`").matcher(line);
            while (rename.find()) {
                renames.computeIfAbsent(table, t -> new TreeMap<>()).put(rename.group(1), rename.group(2));
            }
        }
        var times = new TreeSet<String>();
        MemberSchemaMysqlTest.script("V15__time_columns.sql").lines().filter(line -> line.startsWith(CHECK))
                .map(line -> line.split("'")[1]).forEach(times::add);
        assertThat(renames.values().stream().mapToInt(Map::size).sum()).isEqualTo(41);
        assertThat(times).hasSize(24);

        var tables = new TreeSet<>(renames.keySet());
        times.forEach(column -> tables.add(column.substring(0, column.indexOf('.'))));
        var expected = new TreeMap<String, Map<String, String>>();
        for (String name : tables) {
            fillOneRow(name);
            var row = new TreeMap<String, String>();
            row(name).forEach((column, value) -> {
                assertThat(value).as(name + "." + column + " 有值").isNotNull();
                row.put(renames.getOrDefault(name, Map.of()).getOrDefault(column, column),
                        times.contains(name + "." + column) ? utc(Long.parseLong(value)) : value);
            });
            expected.put(name, row);
        }

        assertThat(migrateTo("15")).isEqualTo(2);

        for (String name : tables) {
            assertThat(row(name)).as(name).containsExactlyInAnyOrderEntriesOf(expected.get(name));
        }
    }

    /** 每列一个不同的值；数字当毫秒看是 2026 年里各不相同的时刻。 */
    private void fillOneRow(String table) {
        var columns = db.queryForList("SELECT column_name AS name, data_type AS type,"
                + " character_maximum_length AS size FROM information_schema.columns WHERE table_schema = ?"
                + " AND table_name = ? AND extra NOT LIKE '%auto_increment%' AND extra NOT LIKE '%GENERATED%'"
                + " ORDER BY ordinal_position", schema, table);
        var values = new ArrayList<Object>();
        for (var column : columns) {
            int n = values.size();
            // 会员的范围有检查约束：主体会员两列同号
            if ("scope_type".equals(column.get("name"))) {
                values.add("ENTITY");
                continue;
            }
            if (List.of("scope_no", "entity_no").contains(column.get("name"))) {
                values.add("E1");
                continue;
            }
            values.add(switch ((String) column.get("type")) {
                case "bigint" -> 1767225600123L + n * 86_400_007L;
                case "tinyint", "int", "smallint", "decimal" -> n % 100;
                case "json" -> "{}";
                case "date" -> "2026-12-01";
                case "datetime", "timestamp" -> "2026-12-01 08:00:%02d".formatted(n);
                default -> {
                    String text = "v" + n;
                    long size = ((Number) column.get("size")).longValue();
                    yield text.length() <= size ? text : text.substring(0, (int) size);
                }
            });
        }
        db.update("INSERT INTO " + table + " ("
                + columns.stream().map(c -> "`" + c.get("name") + "`").collect(Collectors.joining(", ")) + ") VALUES ("
                + String.join(", ", Collections.nCopies(values.size(), "?")) + ")", values.toArray());
    }

    private Map<String, String> row(String table) {
        var row = new TreeMap<String, String>();
        db.queryForList("SELECT column_name FROM information_schema.columns WHERE table_schema = ? AND table_name = ?",
                String.class, schema, table).forEach(column -> row.put(column,
                        db.queryForObject("SELECT CAST(`" + column + "` AS CHAR) FROM " + table, String.class)));
        return row;
    }

    private static String utc(long millis) {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneOffset.UTC)
                .format(Instant.ofEpochMilli(millis));
    }

    /** 程序建行不写这几列，靠库里的默认值；存量空着的补上，更新时间不动。租户号一张可空的都不能剩。 */
    @Test
    void activitiesWrittenWithoutTenantOrOwnerGetTheDefaults() {
        migrateTo("15");
        db.update("INSERT INTO pmt_activity (activity_no, updated_at) VALUES ('OLD', '2026-12-01')");

        assertThat(migrateTo("16")).isOne();

        db.update("INSERT INTO pmt_activity (activity_no) VALUES ('NEW')");
        assertThat(db.queryForList("SELECT DISTINCT CONCAT(tenant_no, ' ', owner) FROM pmt_activity", String.class))
                .containsExactly("MAIN MERCHANT");
        assertThat(db.queryForObject("SELECT CAST(updated_at AS CHAR) FROM pmt_activity WHERE activity_no = 'OLD'",
                String.class)).isEqualTo("2026-12-01 00:00:00.000");
        assertThat(db.queryForList("SELECT table_name FROM information_schema.columns WHERE table_schema = ?"
                + " AND column_name = 'tenant_no' AND (is_nullable = 'YES' OR column_default IS NULL)",
                String.class, schema)).isEmpty();
    }

    /** 测试建表有默认值、正式库没有：程序漏写这一列时测试是绿的，现场却存成空值。 */
    @Test
    void everyDefaultTheTestsRelyOnExistsInTheRealSchema() {
        migrateTo("latest");
        String test = schema + "_test";
        root.execute("CREATE DATABASE " + test);
        try {
            new ResourceDatabasePopulator(false, false, "UTF-8", new ClassPathResource("schema-mysql-test.sql")) {{
                setSeparator("$$");
            }}.execute(new DriverManagerDataSource(source.getUrl().replace("/" + schema + "?", "/" + test + "?"),
                    source.getUsername(), source.getPassword()));
            assertThat(root.queryForList("SELECT CONCAT(t.table_name, '.', t.column_name) FROM information_schema.columns t"
                    + " JOIN information_schema.columns r ON r.table_schema = ? AND r.table_name = t.table_name"
                    + " AND r.column_name = t.column_name WHERE t.table_schema = ? AND t.column_default IS NOT NULL"
                    + " AND r.column_default IS NULL AND r.extra NOT LIKE '%auto_increment%'"
                    + " AND t.table_name NOT LIKE 'rvw\\_%'", String.class, schema, test))
                    .as("评价三张表待迁出，不比").isEmpty();
        } finally {
            root.execute("DROP DATABASE " + test);
        }
    }

    @ParameterizedTest(name = "{0}: {2}")
    @CsvSource(delimiter = '|', quoteCharacter = '~', textBlock = """
            pmt_activity | activity_no | ('A1'), ('A1')
            pmt_activity | activity_no | (NULL)
            pmt_activity_version | tenant_no, version_no, activity_no, version_index, rule_hash | \
                (NULL,'V1','A1',1,'H'), ('MAIN','V1','A1',2,'H')
            pmt_activity_version | tenant_no, version_no, activity_no, version_index, rule_hash | \
                (NULL,'V1','A1',1,'H'), ('MAIN','V2','A1',1,'H')
            pmt_reservation | reservation_no, reservation_type, source_key, payload_hash | \
                ('R1','SV_ISSUE','K1','H'), ('R1','SV_ISSUE','K2','H')
            pmt_reservation | reservation_no, reservation_type, source_key, payload_hash | \
                ('R1','SV_ISSUE','K1','H'), ('R2','SV_ISSUE','K1','H')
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
                .hasStackTraceContaining("V13__target_constraints.sql");

        assertThat(count(table)).as("一行不丢").isEqualTo(before);
        assertThat(hits()).as("停在这张表上：它还是老样子").isNotEmpty()
                .allMatch(sql -> sql.contains(" FROM " + table + " "));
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

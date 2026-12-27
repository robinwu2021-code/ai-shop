package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 会员营销库（任务清单 库-01）：空库从 V1 建出 41 张表再跑后续迁移；存量库 V1 只记基线，只跑后续迁移、数据不动。 */
class MemberSchemaMysqlTest {

    /** 存量库里先有的表：V1 的全部（V13 起几乎每张都会被改到），都是 V1 的结构。 */
    static final List<String> TOUCHED_TABLES = Pattern.compile("(?m)^CREATE TABLE `(\\w+)`").matcher(baseline())
            .results().map(match -> match.group(1)).toList();

    @Test
    void emptyDatabaseIsBuiltFromV1AndExistingOneIsOnlyBaselined() {
        String url = System.getenv("COMMERCE_MYSQL_URL");
        assumeTrue(url != null && url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*"));
        String user = System.getenv("COMMERCE_MYSQL_USER");
        String password = System.getenv("COMMERCE_MYSQL_PASSWORD");
        JdbcTemplate root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        String fresh = "member_fw_fresh_" + UUID.randomUUID().toString().replace("-", "");
        String existing = "member_fw_old_" + UUID.randomUUID().toString().replace("-", "");
        root.execute("CREATE DATABASE " + fresh);
        root.execute("CREATE DATABASE " + existing);
        try {
            var freshDs = new DriverManagerDataSource(url.replace("/?", "/" + fresh + "?"), user, password);
            int all = MemberSchemaConfig.migrate(freshDs);
            assertThat(all).as("V1 加后面的增量").isGreaterThanOrEqualTo(2);
            assertThat(autoIdleDays(root, fresh)).isOne();
            assertThat(tables(root, fresh)).as("V17 移除空专题主从表，其余 48 张加历史表").isEqualTo(49);
            assertThat(root.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=? "
                    + "AND table_name IN ('prd_topic','prd_topic_goods')", Integer.class, fresh)).isZero();
            var db = new JdbcTemplate(freshDs);
            // 不写会员范围就是主体；不写租户号也能插入（现场 64、65 两个脚本的结果都在 V1 里）
            db.update("INSERT INTO mbr_member (member_no, entity_no, scope_no, person_no) VALUES ('MB1', 'E1', 'E1', 'P1')");
            assertThat(db.queryForObject("SELECT scope_type FROM mbr_member", String.class)).isEqualTo("ENTITY");
            assertThat(root.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = ?"
                    + " AND column_name = 'tenant_no' AND is_nullable = 'NO' AND column_default IS NULL", Integer.class, fresh)).isZero();
            assertThat(MemberSchemaConfig.migrate(freshDs)).as("再跑一次什么都不做").isZero();

            var oldDs = new DriverManagerDataSource(url.replace("/?", "/" + existing + "?"), user, password);
            var old = new JdbcTemplate(oldDs);
            for (String table : TOUCHED_TABLES) {
                old.execute(baselineTable(table));
            }
            old.update("INSERT INTO mbr_member (member_no, entity_no, person_no) VALUES ('KEEP', 'E1', 'P1')");
            old.update("INSERT INTO prd_topic (topic_no,title) VALUES ('TOPIC_KEEP','Existing')");
            assertThat(MemberSchemaConfig.migrate(oldDs)).as("V1 不执行，只跑后面的增量").isEqualTo(all - 1);
            assertThat(old.queryForObject("SELECT topic_no FROM prd_topic", String.class)).isEqualTo("TOPIC_KEEP");
            assertThat(old.queryForObject("SELECT COUNT(*) FROM prd_topic_goods", Integer.class)).isZero();
            assertThat(autoIdleDays(root, existing)).isOne();
            assertThat(tables(root, existing)).as("原来的表、到店访问、平台补贴、自动发券、储值 6 张、历史表")
                    .isEqualTo(TOUCHED_TABLES.size() + 10);
            assertThat(root.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = ? "
                    + "AND column_name IN ('expiry_reminded_days', 'expiry_remind_batch')", Integer.class, existing))
                    .isEqualTo(2);
            assertThat(old.queryForObject("SELECT member_no FROM mbr_member", String.class)).isEqualTo("KEEP");
            assertThat(old.queryForObject("SELECT type FROM " + MemberSchemaConfig.HISTORY_TABLE + " WHERE version = '1'",
                    String.class)).isEqualTo("BASELINE");
        } finally {
            root.execute("DROP DATABASE IF EXISTS " + fresh);
            root.execute("DROP DATABASE IF EXISTS " + existing);
        }
    }

    /** V1 里某张表的原样建表语句。 */
    static String baselineTable(String table) {
        String v1 = baseline();
        int from = v1.indexOf("CREATE TABLE `" + table + "` (");
        return v1.substring(from, v1.indexOf(";\n", from));
    }

    private static String baseline() {
        return script("V1__member_baseline.sql");
    }

    /** 会员营销库某份迁移的原文。 */
    static String script(String file) {
        try (var in = MemberSchemaConfig.class.getResourceAsStream("/db/n_member/" + file)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static int autoIdleDays(JdbcTemplate root, String schema) {
        return root.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = ?"
                + " AND table_name = 'mbr_tag' AND column_name = 'auto_idle_days'", Integer.class, schema);
    }

    private static int tables(JdbcTemplate root, String schema) {
        return root.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = ?", Integer.class, schema);
    }
}

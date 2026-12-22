package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 会员营销库（任务清单 库-01）：空库从 V1 建出 41 张表再跑后续迁移；存量库 V1 只记基线，只跑后续迁移、数据不动。 */
class MemberSchemaMysqlTest {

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
            assertThat(tables(root, fresh)).as("41 张表加历史表").isEqualTo(42);
            var db = new JdbcTemplate(freshDs);
            // 不写会员范围就是主体；不写租户号也能插入（现场 64、65 两个脚本的结果都在 V1 里）
            db.update("INSERT INTO mbr_member (member_no, entity_no, scope_no, person_no) VALUES ('MB1', 'E1', 'E1', 'P1')");
            assertThat(db.queryForObject("SELECT scope_type FROM mbr_member", String.class)).isEqualTo("ENTITY");
            assertThat(root.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = ?"
                    + " AND column_name = 'tenant_no' AND is_nullable = 'NO' AND column_default IS NULL", Integer.class, fresh)).isZero();
            assertThat(MemberSchemaConfig.migrate(freshDs)).as("再跑一次什么都不做").isZero();

            var oldDs = new DriverManagerDataSource(url.replace("/?", "/" + existing + "?"), user, password);
            var old = new JdbcTemplate(oldDs);
            old.execute(baselineMemberTable());
            old.execute("CREATE TABLE mbr_tag (id bigint PRIMARY KEY, merged_into varchar(64))");
            old.update("INSERT INTO mbr_member (member_no, entity_no, person_no) VALUES ('KEEP', 'E1', 'P1')");
            old.execute("CREATE TABLE ent_instance (id bigint PRIMARY KEY, tenant_no varchar(32), asset_seq bigint)");
            old.execute("CREATE TABLE mbr_favorite (id bigint PRIMARY KEY, user_no varchar(64), store_no varchar(64), KEY uk_user_store (user_no, store_no))");
            assertThat(MemberSchemaConfig.migrate(oldDs)).as("V1 不执行，只跑后面的增量").isEqualTo(all - 1);
            assertThat(autoIdleDays(root, existing)).isOne();
            assertThat(tables(root, existing)).as("原来四张加历史表").isEqualTo(5);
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

    /** V1 里会员表的原样建表语句：存量库在 V5 之前就是这个结构。 */
    static String baselineMemberTable() {
        try (var in = MemberSchemaConfig.class.getResourceAsStream("/db/n_member/V1__member_baseline.sql")) {
            String v1 = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            int from = v1.indexOf("CREATE TABLE `mbr_member` (");
            return v1.substring(from, v1.indexOf(";\n", from));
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

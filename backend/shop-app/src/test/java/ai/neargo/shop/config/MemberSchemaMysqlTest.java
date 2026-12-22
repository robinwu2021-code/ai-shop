package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 会员营销库 V1（任务清单 库-01）：空库建出全部表；已有表的存量库跳过 V1、数据不动。 */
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
            assertThat(MemberSchemaConfig.migrate(freshDs)).as("V1、V20").isEqualTo(2);
            assertThat(tables(root, fresh)).as("42 张表加历史表").isEqualTo(43);
            var db = new JdbcTemplate(freshDs);
            // 不写会员范围就是主体；不写租户号也能插入（现场 64、65 两个脚本的结果都在 V1 里）
            db.update("INSERT INTO mbr_member (member_no, entity_no) VALUES ('MB1', 'E1')");
            assertThat(db.queryForObject("SELECT scope_type FROM mbr_member", String.class)).isEqualTo("ENTITY");
            assertThat(root.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = ?"
                    + " AND column_name = 'tenant_no' AND is_nullable = 'NO' AND column_default IS NULL", Integer.class, fresh)).isZero();
            assertThat(MemberSchemaConfig.migrate(freshDs)).as("再跑一次什么都不做").isZero();

            var oldDs = new DriverManagerDataSource(url.replace("/?", "/" + existing + "?"), user, password);
            var old = new JdbcTemplate(oldDs);
            old.execute("CREATE TABLE mbr_member (id bigint PRIMARY KEY, member_no varchar(32))");
            old.update("INSERT INTO mbr_member VALUES (1, 'KEEP')");
            assertThat(MemberSchemaConfig.migrate(oldDs)).as("存量库跳过 V1，只跑 V20").isEqualTo(1);
            assertThat(tables(root, existing)).as("原来那张、V20 那张、历史表").isEqualTo(3);
            assertThat(old.queryForObject("SELECT member_no FROM mbr_member", String.class)).isEqualTo("KEEP");
            assertThat(old.queryForObject("SELECT type FROM " + MemberSchemaConfig.HISTORY_TABLE + " WHERE version = '1'",
                    String.class)).isEqualTo("BASELINE");
        } finally {
            root.execute("DROP DATABASE IF EXISTS " + fresh);
            root.execute("DROP DATABASE IF EXISTS " + existing);
        }
    }

    private static int tables(JdbcTemplate root, String schema) {
        return root.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = ?", Integer.class, schema);
    }
}

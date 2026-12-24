package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 存量库跑 V5：旧范围会员搬进会员表；重复、空值、超长都报错停下，不丢行（库-08 第二期）。 */
@EnabledIfEnvironmentVariable(named = "COMMERCE_MYSQL_URL", matches = "jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*")
class MemberScopeMergeMysqlTest {
    private final String schema = "member_scope_merge_" + UUID.randomUUID().toString().replace("-", "");
    private JdbcTemplate root;
    private DriverManagerDataSource source;
    private JdbcTemplate db;

    @BeforeEach
    void existingDatabase() {
        String url = System.getenv("COMMERCE_MYSQL_URL");
        String user = System.getenv("COMMERCE_MYSQL_USER");
        String password = System.getenv("COMMERCE_MYSQL_PASSWORD");
        root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        root.execute("CREATE DATABASE " + schema);
        source = new DriverManagerDataSource(url.replace("/?", "/" + schema + "?"), user, password);
        db = new JdbcTemplate(source);
        MemberSchemaMysqlTest.TOUCHED_TABLES.forEach(table -> db.execute(MemberSchemaMysqlTest.baselineTable(table)));
        // 存量行：第一期之前写的没有范围号与租户号
        db.update("INSERT INTO mbr_member (member_no, entity_no, person_no, status, updated_at)"
                + " VALUES ('MB1', 'E1', 'P1', 'ACTIVE', '2026-12-01 00:00:00')");
    }

    @AfterEach
    void drop() {
        root.execute("DROP DATABASE IF EXISTS " + schema);
    }

    @Test
    void movesBrandAndStoreRowsWithNumbersStatusAndDeletedOnes() throws IOException {
        oldScopeTable();
        scopeMember("MSM1", "BRAND", "B1", "P1", "BLOCKED", 0);
        scopeMember("MSM2", "STORE", "S9", "P1", "LEAD", 0);
        scopeMember("MSM3", "BRAND", "B1", "P2", "ACTIVE", 1);

        MemberSchemaConfig.migrate(source);

        assertThat(count("scope_type <> 'ENTITY'")).isEqualTo(3);
        assertThat(count("scope_type = 'ENTITY'")).isEqualTo(1);
        Map<String, Object> brand = db.queryForMap("SELECT * FROM mbr_member WHERE member_no = 'MSM1'");
        assertThat(brand).containsEntry("scope_type", "BRAND").containsEntry("scope_no", "B1")
                .containsEntry("person_no", "P1").containsEntry("status", "BLOCKED").containsEntry("entity_no", null)
                .containsEntry("first_store_no", "S1").containsEntry("version", 3)
                .containsEntry("joined_at", LocalDateTime.parse("2026-01-01T00:00:00.123")).containsEntry("source", null);
        assertThat(count("member_no = 'MSM3' AND deleted = 1")).isEqualTo(1);
        Map<String, Object> entity = db.queryForMap("SELECT * FROM mbr_member WHERE member_no = 'MB1'");
        assertThat(entity).containsEntry("scope_no", "E1").containsEntry("tenant_no", "MAIN");
        assertThat(entity.get("updated_at")).as("回填不算改动，收银机快照不重发").isEqualTo(LocalDateTime.parse("2026-12-01T00:00:00"));
        assertThat(db.queryForObject("SELECT COUNT(*) FROM mbr_scope_member", Integer.class)).as("旧表留着").isEqualTo(3);
    }

    @Test
    void worksWithoutTheOldTableAndEnforcesTheNewKeys() {
        MemberSchemaConfig.migrate(source);

        assertThat(count("scope_type = 'ENTITY' AND scope_no = 'E1'")).isEqualTo(1);
        String insert = "INSERT INTO mbr_member (member_no, scope_type, scope_no, entity_no, person_no) VALUES (?,?,?,?,?)";
        db.update(insert, "MB2", "BRAND", "B1", null, "P1");
        assertThatThrownBy(() -> db.update(insert, "MB3", "BRAND", "B1", null, "P1")).hasMessageContaining("uk_mbr_member_scope_person");
        assertThatThrownBy(() -> db.update(insert, "MB2", "STORE", "S1", null, "P2")).hasMessageContaining("uk_mbr_member_no");
        assertThatThrownBy(() -> db.update(insert, "MB4", "BRAND", "B1", "E1", "P3")).hasMessageContaining("ck_mbr_member_scope");
        assertThatThrownBy(() -> db.update(insert, "MB5", "ENTITY", "E1", null, "P3")).hasMessageContaining("ck_mbr_member_scope");
    }

    @Test
    void duplicateEntityMemberStopsTheMigrationAndKeepsBothRows() {
        db.update("INSERT INTO mbr_member (member_no, entity_no, person_no) VALUES ('MB2', 'E1', 'P1')");

        assertThatThrownBy(() -> MemberSchemaConfig.migrate(source)).isInstanceOf(FlywayException.class)
                .hasStackTraceContaining("uk_mbr_member_scope_person");

        assertThat(count("1 = 1")).isEqualTo(2);
        assertThat(entityNoIndexIsStillThere()).as("换键整条回滚").isTrue();
    }

    @Test
    void missingPersonStopsTheMigration() {
        db.update("INSERT INTO mbr_member (member_no, entity_no) VALUES ('MB2', 'E1')");

        assertThatThrownBy(() -> MemberSchemaConfig.migrate(source)).isInstanceOf(FlywayException.class);

        assertThat(count("person_no IS NULL")).isEqualTo(1);
    }

    @Test
    void overlongScopeNumberStopsBeforeTheMemberTableIsTouched() throws IOException {
        oldScopeTable();
        scopeMember("MSM1", "BRAND", "B".repeat(40), "P1", "ACTIVE", 0);

        assertThatThrownBy(() -> MemberSchemaConfig.migrate(source)).isInstanceOf(FlywayException.class)
                .hasStackTraceContaining("scope_no");

        assertThat(count("scope_no IS NULL AND tenant_no IS NULL")).as("会员表一个字没动").isEqualTo(1);
    }

    private void oldScopeTable() throws IOException {
        String v545 = new ClassPathResource("db/migration/V545__brand_member_scopes.sql").getContentAsString(StandardCharsets.UTF_8);
        int from = v545.indexOf("CREATE TABLE mbr_scope_member");
        db.execute(v545.substring(from, v545.indexOf(";", from)));
    }

    private void scopeMember(String no, String type, String scopeNo, String person, String status, int deleted) {
        db.update("INSERT INTO mbr_scope_member (tenant_no, scope_member_no, scope_type, scope_no, customer_no, first_store_no,"
                + " status, joined_at, shared_profile, version, deleted, created_at, updated_at, created_by, updated_by)"
                + " VALUES ('MAIN',?,?,?,?,'S1',?,'2026-01-01 00:00:00.123','{}',3,?,NOW(3),NOW(3),'OP','OP')",
                no, type, scopeNo, person, status, deleted);
    }

    private int count(String where) {
        return db.queryForObject("SELECT COUNT(*) FROM mbr_member WHERE " + where, Integer.class);
    }

    private boolean entityNoIndexIsStillThere() {
        return db.queryForObject("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE()"
                + " AND table_name = 'mbr_member' AND index_name = 'uk_mbr_member_person'", Integer.class) > 0;
    }
}

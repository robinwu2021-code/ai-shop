package ai.neargo.shop.merchant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/** AC2、AC12（TDD-商家端独立登录与员工帐号 W7）：在平台库结构的临时库上真跑生产脚本 46、47 与 47-merchant-login-rollback。 */
@EnabledIfEnvironmentVariable(named = "COMMERCE_MYSQL_URL", matches = "jdbc:mysql://127\\.0\\.0\\.1:.*")
@DisplayName("脚本 47 商家登录数据迁移")
class MerchantLoginMigrationMysqlTest {

    private final String schema = "mch_login_mig_" + UUID.randomUUID().toString().replace("-", "");
    private JdbcTemplate admin;
    private JdbcTemplate db;
    private DriverManagerDataSource ds;

    @BeforeEach
    void create() throws Exception {
        String url = System.getenv("COMMERCE_MYSQL_URL");
        String user = System.getenv("COMMERCE_MYSQL_USER");
        String password = System.getenv("COMMERCE_MYSQL_PASSWORD");
        admin = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        admin.execute("CREATE DATABASE " + schema + " DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        ds = new DriverManagerDataSource(url.replace("/?", "/" + schema + "?"), user, password);
        db = new JdbcTemplate(ds);
        run(new ClassPathResource("db/n_platform/V1__platform_design.sql"));
        run(new ClassPathResource("db/n_platform/V2__platform_supplement.sql"));
        // .61 的 n_base 里有、设计副本里没有的两张表：只建脚本用到的列
        db.execute("CREATE TABLE IF NOT EXISTS mch_entity_apply (id bigint AUTO_INCREMENT PRIMARY KEY, apply_no varchar(64), user_no varchar(64))");
        db.execute("CREATE TABLE IF NOT EXISTS mch_entity_creation_request (tenant_no varchar(32), user_no varchar(64),"
                + " request_no varchar(64), PRIMARY KEY (tenant_no, user_no, request_no))");
        script("46-merchant-login-schema.sql");
        seed();
    }

    @AfterEach
    void drop() {
        admin.execute("DROP DATABASE IF EXISTS " + schema);
    }

    private void seed() {
        member("U1", "老板一", "NORMAL");
        member("U2", "老板二", "BANNED");
        member("U3", "店员会员", "NORMAL");
        identity("U1", "EMAIL", "Boss.One@Example.test", true, 0);
        identity("U1", "PHONE", "+886911000001", true, 0);
        identity("U1", "PASSWORD", "hash-boss", false, 0);
        identity("U1", "WX_OPENID", "wx-1", true, 0);
        identity("U1", "EMAIL", "old@example.test", true, 1);
        identity("U2", "EMAIL", "two@example.test", true, 0);
        identity("U3", "PHONE", "+886912345678", true, 0);
        identity("U3", "PASSWORD", "hash-staff", false, 0);
        entity("E1", "U1");
        entity("E2", "U1");
        entity("E3", "U2");
        account("A1", "E1", "U1", true, "1001", null, null, null);
        account("A2", "E2", "U1", true, "1001", null, null, null);
        account("A3", "E3", "U2", true, "1001", null, null, null);
        account("S1", "E1", null, false, null, "0912345678", null, "U3");          // 本地格式，会员名下已验证
        account("S2", "E1", null, false, "1003", "13800000001", null, null);       // 大陆号，已有编号
        account("S3", "E1", null, false, null, null, " Staff@Example.test ", null);
        account("S4", "E2", null, false, null, "0912345678", null, null);          // 同号在另一主体，没有会员号
        db.update("UPDATE mch_account SET pwd_change_required=1, temp_pwd_issued_by='A1' WHERE mch_account_no IN ('S1','S3')");
        for (String[] g : new String[][] {{"G1", "U1"}, {"G2", "U2"}}) {
            db.update("INSERT INTO mch_group(tenant_no,management_no,name,owner_actor_no,status,bootstrap_source_account_no,auth_revision)"
                    + " VALUES('MAIN',?,'集团',?,'ACTIVE','A1',1)", g[0], "USER:" + g[1]);
        }
        db.update("INSERT INTO mch_entity_apply(apply_no,user_no) VALUES('P1','U1'),('P2','U3')");
        db.update("INSERT INTO mch_entity_creation_request(tenant_no,user_no,request_no) VALUES('MAIN','U1','R1')");
        session("before");
    }

    @Test
    @DisplayName("老板、员工各得登录人；凭证、身份键、编号、会话都对；重跑不变；回退还原后可再迁")
    void migratesRerunsAndRollsBack() throws Exception {
        script("47-merchant-login-migrate.sql");
        assertMigrated();
        assertThat(count("mch_session WHERE revoked_at IS NULL")).isZero();

        // 重跑：什么都不变，也不踢切换后新登录的人
        var logins = db.queryForList("SELECT * FROM mch_login ORDER BY id");
        var credentials = db.queryForList("SELECT * FROM mch_login_credential ORDER BY id");
        session("after");
        script("47-merchant-login-migrate.sql");
        assertThat(db.queryForList("SELECT * FROM mch_login ORDER BY id")).isEqualTo(logins);
        assertThat(db.queryForList("SELECT * FROM mch_login_credential ORDER BY id")).isEqualTo(credentials);
        assertThat(count("mch_session WHERE revoked_at IS NULL")).isEqualTo(1);

        script("47-merchant-login-rollback.sql");
        assertThat(count("mch_login")).isZero();
        assertThat(count("mch_login_credential")).isZero();
        assertThat(count("mch_account WHERE login_no IS NOT NULL")).isZero();
        assertThat(count("mch_entity WHERE owner_login_no IS NOT NULL")).isZero();
        assertThat(db.queryForList("SELECT owner_actor_no FROM mch_group ORDER BY id", String.class)).containsExactly("USER:U1", "USER:U2");
        assertThat(count("mch_session WHERE revoked_at IS NULL")).isZero();

        script("47-merchant-login-migrate.sql");
        assertMigrated();
    }

    private void assertMigrated() {
        Map<String, Object> boss = db.queryForMap("SELECT * FROM mch_login WHERE migrated_from_user_no='U1' AND scope_entity_no IS NULL");
        String no = (String) boss.get("login_no");
        assertThat(no).startsWith("MLGO");
        assertThat(boss).containsEntry("status", "ACTIVE").containsEntry("origin", "MIGRATED").containsEntry("market", "TW");
        assertThat(one("SELECT status FROM mch_login WHERE migrated_from_user_no='U2'")).isEqualTo("DISABLED");
        // 注册时间照搬会员帐号的，不是迁移当天
        assertThat(count("mch_login WHERE scope_entity_no IS NULL AND created_at='2026-03-04 05:06:07'")).isEqualTo(
                count("mch_login WHERE scope_entity_no IS NULL AND origin='MIGRATED'")).isPositive();
        assertThat(db.queryForList("SELECT CONCAT(cred_type,'=',cred_value) FROM mch_login_credential WHERE login_no=? AND scope_key='*'",
                String.class, no)).containsExactlyInAnyOrder("EMAIL=boss.one@example.test", "PHONE=+886911000001", "PASSWORD=hash-boss");
        assertThat(count("mch_login_credential WHERE scope_key='*' AND verified_at IS NULL")).isZero();
        assertThat(db.queryForList("SELECT login_no FROM mch_account WHERE mch_account_no IN ('A1','A2')", String.class)).containsExactly(no, no);
        assertThat(db.queryForList("SELECT owner_login_no FROM mch_entity WHERE entity_no IN ('E1','E2')", String.class)).containsExactly(no, no);
        assertThat(one("SELECT owner_actor_no FROM mch_group WHERE management_no='G1'")).isEqualTo("USER:" + no);
        assertThat(one("SELECT applicant_login_no FROM mch_entity_apply WHERE apply_no='P1'")).isEqualTo(no);
        assertThat(one("SELECT applicant_login_no FROM mch_entity_apply WHERE apply_no='P2'")).isNull();
        assertThat(one("SELECT applicant_login_no FROM mch_entity_creation_request")).isEqualTo(no);

        // 员工：本主体登录人；号码换算 E.164；只有会员名下验证过的号码算已验证
        assertThat(staff("S1")).containsExactly("PASSWORD=hash-staff/1", "PHONE=+886912345678/1");
        assertThat(staff("S2")).containsExactly("PHONE=+8613800000001/0");
        assertThat(staff("S3")).containsExactly("EMAIL=staff@example.test/0");
        assertThat(staff("S4")).containsExactly("PHONE=+886912345678/0");
        assertThat(count("mch_account a JOIN mch_login l ON l.login_no=a.login_no WHERE a.is_owner=0 AND l.scope_entity_no=a.entity_no")).isEqualTo(4);
        // 有密码的带「须改密码」，没密码的不带
        assertThat(db.queryForList("SELECT l.pwd_change_required FROM mch_login l JOIN mch_account a ON a.login_no=l.login_no"
                + " WHERE a.mch_account_no IN ('S1','S3') ORDER BY a.id", Integer.class)).containsExactly(1, 0);
        // 补编号：跳过已占用的 1003，各主体分别从 1002 起
        assertThat(db.queryForList("SELECT employee_code FROM mch_account WHERE is_owner=0 ORDER BY id", String.class))
                .containsExactly("1002", "1003", "1004", "1002");
        assertThat(count("usr_identity")).as("会员表不动").isEqualTo(8);
    }

    @Test
    @DisplayName("核对不过就中止：认不出的手机、同主体重复号码、找不到会员的老板、来历不明的集团所有人，都一行不写")
    void refusesDirtyData() throws Exception {
        for (String[] dirty : new String[][] {
                {"UPDATE mch_account SET login_phone='12345' WHERE mch_account_no='S2'", "UPDATE mch_account SET login_phone='13800000001' WHERE mch_account_no='S2'"},
                {"UPDATE mch_account SET login_phone='+886912345678' WHERE mch_account_no='S2'", "UPDATE mch_account SET login_phone='13800000001' WHERE mch_account_no='S2'"},
                {"UPDATE mch_account SET login_email=NULL WHERE mch_account_no='S3'", "UPDATE mch_account SET login_email='staff@example.test' WHERE mch_account_no='S3'"},
                {"UPDATE mch_entity SET owner_user_no='U-GONE' WHERE entity_no='E3'", "UPDATE mch_entity SET owner_user_no='U2' WHERE entity_no='E3'"},
                {"UPDATE mch_group SET owner_actor_no='USER:U3' WHERE management_no='G2'", "UPDATE mch_group SET owner_actor_no='USER:U2' WHERE management_no='G2'"}}) {
            assertThat(precheckBad()).as("只读预检，干净时").isZero();
            db.update(dirty[0]);
            assertThat(precheckBad()).as("只读预检：" + dirty[0]).isPositive();
            assertThatThrownBy(() -> script("47-merchant-login-migrate.sql")).as(dirty[0]).hasStackTraceContaining("precheck_failed");
            assertThat(count("mch_login")).isZero();
            assertThat(count("mch_account WHERE login_no IS NOT NULL")).isZero();
            assertThat(count("mch_session WHERE revoked_at IS NULL")).isEqualTo(1);
            db.update(dirty[1]);
        }
        script("47-merchant-login-migrate.sql");
        assertThat(count("mch_login")).isEqualTo(6);
    }

    /** 上线前的只读预检 precheck-order-login.sql 第 1 段：除 owner_without_contact 外的各项之和，要与 47 的第 0 步同进退 */
    private long precheckBad() throws Exception {
        String all = Files.readString(scriptFile("precheck-order-login.sql"));
        String sql = all.substring(all.indexOf("WITH owner AS"), all.indexOf(";", all.indexOf("AS owner_without_contact")));
        var row = db.queryForMap(sql);
        row.remove("owner_without_contact");
        return row.values().stream().mapToLong(v -> ((Number) v).longValue()).sum();
    }

    private List<String> staff(String accountNo) {
        return db.queryForList("SELECT CONCAT(c.cred_type,'=',c.cred_value,'/',c.verified_at IS NOT NULL) FROM mch_login_credential c"
                + " JOIN mch_account a ON a.login_no=c.login_no AND c.scope_key=a.entity_no WHERE a.mch_account_no=? ORDER BY 1", String.class, accountNo);
    }

    private void member(String no, String name, String status) {
        db.update("INSERT INTO usr_account(tenant_no,user_no,nickname,market,status,created_at) VALUES('MAIN',?,?,'TW',?,'2026-03-04 05:06:07')", no, name, status);
    }

    private void identity(String user, String type, String value, boolean verified, int deleted) {
        db.update("INSERT INTO usr_identity(tenant_no,user_no,identity_type,identity_value,verified_at,deleted) VALUES('MAIN',?,?,?,"
                + (verified ? "NOW()" : "NULL") + ",?)", user, type, value, deleted);
    }

    private void entity(String no, String owner) {
        db.update("INSERT INTO mch_entity(tenant_no,entity_no,name,owner_user_no) VALUES('MAIN',?,?,?)", no, no, owner);
    }

    private void account(String no, String entity, String user, boolean owner, String code, String phone, String email, String loginUser) {
        db.update("INSERT INTO mch_account(tenant_no,mch_account_no,entity_no,user_no,is_owner,is_primary,status,employee_code,login_phone,"
                + "login_email,login_user_no) VALUES('MAIN',?,?,?,?,0,'ACTIVE',?,?,?,?)", no, entity, user, owner, code, phone, email, loginUser);
    }

    private void session(String token) {
        db.update("INSERT INTO mch_session(token_hash,user_no,subject_kind) VALUES(?,'X','USR')", token);
    }

    private int count(String from) {
        return db.queryForObject("SELECT COUNT(*) FROM " + from, Integer.class);
    }

    private String one(String sql) {
        return db.queryForObject(sql, String.class);
    }

    private void script(String name) throws Exception {
        run(new FileSystemResource(scriptFile(name)));
    }

    private static Path scriptFile(String name) {
        Path dir = Path.of("").toAbsolutePath();
        while (!Files.isDirectory(dir.resolve("deploy/ume/v2-166-release"))) dir = dir.getParent();
        return dir.resolve("deploy/ume/v2-166-release").resolve(name);
    }

    /** 整份脚本走同一个连接；出错时关连接，未提交的随之回滚（与 mysql 客户端一致） */
    private void run(Resource resource) throws Exception {
        var populator = new ResourceDatabasePopulator(resource);
        populator.setSqlScriptEncoding("UTF-8");
        try (Connection connection = ds.getConnection()) {
            populator.populate(connection);
        }
    }
}

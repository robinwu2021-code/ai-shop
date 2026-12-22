package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.auth.TokenStores;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.user.service.PersonService;
import ai.neargo.shop.member.entity.MbrMember;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

/**
 * 分库形态下的入会（零售任务清单 T1.9 的本机版）。
 *
 * <p>形态照现场：主库（{@code n_base}）里一张 {@code mbr_*} 表都没有；会员营销句柄绑到另一个库，
 * 那个库是本机 MySQL 9 上按设计 DDL {@code 07-n_member.sql} 原样建出来的 —— 设计里没有
 * {@code mbr_scope_member}、{@code mbr_scope_legacy_link}（它们的去向是并入带范围的 {@code mbr_member}）。
 * 主库其余的表沿用测试档的内存库：这里要验的只是「会员相关的读写落到哪个库、缺表时入会还成不成」。
 *
 * <p>需要本机 MySQL：{@code COMMERCE_MYSQL_URL=jdbc:mysql://127.0.0.1:3306/?...}（与仓库里其它 MySQL 测试同一组变量），
 * 每次运行自建自删一个 {@code member_scope_split_*} 库。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:member-scope-split-main;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.inventory.datasource.url=jdbc:h2:mem:member-scope-split-inv;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.modules.member-marketing.datasource=rights",
        "shop.person.phone-key=YWktc2hvcC10ZXN0LWtleS0zMmJ5dGVzLSEhYWFhYSE="})
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "COMMERCE_MYSQL_URL", matches = "jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MemberScopeSplitDatabaseMysqlTest {
    private static final String SCHEMA = "member_scope_split_" + UUID.randomUUID().toString().replace("-", "");
    private static JdbcTemplate root;

    @Autowired MemberService members;
    @Autowired PersonService persons;
    @Autowired TokenStores tokens;
    @Autowired WebApplicationContext web;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate main;
    @Autowired @Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource memberData;
    private JdbcTemplate memberDb;
    private static int seq = 4000;

    /** 会员营销库在上下文启动前建好：设计 DDL 原样执行，只把库名换成本次运行自己的。 */
    @DynamicPropertySource
    static void memberMarketingDatabase(DynamicPropertyRegistry registry) throws Exception {
        String url = System.getenv("COMMERCE_MYSQL_URL");
        String user = System.getenv().getOrDefault("COMMERCE_MYSQL_USER", "root");
        String password = System.getenv().getOrDefault("COMMERCE_MYSQL_PASSWORD", "");
        root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        root.execute("CREATE DATABASE " + SCHEMA + " DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        String schemaUrl = url.replace("/?", "/" + SCHEMA + "?");
        var design = new JdbcTemplate(new DriverManagerDataSource(schemaUrl, user, password));
        String ddl = Files.readString(Path.of(System.getProperty("user.dir")).getParent().getParent()
                .resolve("docs/technical/design/schema/ddl/07-n_member.sql"));
        for (String statement : ddl.replaceAll("(?m)^--.*$", "").split(";\\s*\\n")) {
            String sql = statement.trim();
            if (sql.startsWith("CREATE TABLE")) {
                design.execute(sql);
            }
        }
        // 设计 DDL 的 tenant_no 多数可空或非空无默认；代码插入不带这一列（靠库默认值）。原样建库时入会在
        // 写来源明细那一步就失败（Field 'tenant_no' doesn't have a default value），走不到范围同步。
        // 这里按全库字段标准（04-全库字段标准与对齐确认：非空、默认 MAIN）补齐，现场库也是这个口径。
        for (String table : design.queryForList("SELECT table_name FROM information_schema.columns"
                + " WHERE table_schema = ? AND column_name = 'tenant_no'", String.class, SCHEMA)) {
            design.execute("ALTER TABLE " + table + " MODIFY tenant_no varchar(32) NOT NULL DEFAULT 'MAIN'");
        }
        registry.add("shop.datasources.rights.url", () -> schemaUrl);
        registry.add("shop.datasources.rights.username", () -> user);
        registry.add("shop.datasources.rights.password", () -> password);
        registry.add("shop.datasources.rights.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
    }

    @AfterAll
    static void dropMemberMarketingDatabase() {
        if (root != null) {
            root.execute("DROP DATABASE IF EXISTS " + SCHEMA);
        }
    }

    /** 主库照 {@code n_base}：不留任何 {@code mbr_*} 表。 */
    @BeforeEach
    void mainDatabaseHasNoMemberTables() {
        memberDb = new JdbcTemplate(memberData);
        for (String table : mainMemberTables()) {
            main.execute("DROP TABLE " + table);
        }
        assertThat(memberDb.queryForObject("SELECT DATABASE()", String.class)).isEqualTo(SCHEMA);
    }

    private String[] entityAndStore() {
        String suffix = String.valueOf(++seq);
        String entity = "E-SPLIT-" + suffix;
        String store = "S-SPLIT-" + suffix;
        main.update("INSERT INTO mch_entity(entity_no,name,status,market,tenant_no,created_at,updated_at)"
                + " VALUES (?,'分库主体','ACTIVE','CN','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", entity);
        main.update("INSERT INTO mch_store(store_no,entity_no,name,status,tenant_no,created_at,updated_at)"
                + " VALUES (?,?,'分库门店','ACTIVE','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", store, entity);
        return new String[] {entity, store};
    }

    @Test
    @Order(1)
    void orderPaidEnrollmentSurvivesWithoutScopeTables() {
        String[] es = entityAndStore();
        String person = persons.resolveOrCreateByPhone("1380000" + seq).getPersonNo();

        members.onOrderPaid("SUB-SPLIT-" + seq, "U" + seq, person, es[0], es[1], 100, System.currentTimeMillis());

        assertThat(memberRows(es[0])).isEqualTo(1);
    }

    @Test
    @Order(2)
    void manualEnrollmentWithStoreNoSurvivesWithoutScopeTables() throws Exception {
        String[] es = entityAndStore();
        String account = "A-SPLIT-" + seq;
        main.update("INSERT INTO mch_account(mch_account_no,entity_no,is_owner,is_primary,status,tenant_no,created_at,updated_at)"
                + " VALUES (?,?,1,1,'ACTIVE','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", account, es[0]);
        String token = tokens.of(Realm.MERCHANT).issue(TokenStore.SessionData.of(LoginUser.merchant(account, "分库")));
        var mvc = MockMvcBuilders.webAppContextSetup(web).apply(SecurityMockMvcConfigurers.springSecurity()).build();

        var response = mvc.perform(post("/biz/members").header("Authorization", "Bearer " + token)
                        .header("X-Store-No", es[1]).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(
                                Map.of("phone", "1390000" + seq, "remark", "分库录入", "storeNo", es[1]))))
                .andReturn().getResponse();

        assertThat(json.readTree(response.getContentAsString()).path("code").asInt())
                .as(response.getContentAsString()).isZero();
        assertThat(memberRows(es[0])).isEqualTo(1);
    }

    @Test
    @Order(3)
    void leadClaimSurvivesWithoutScopeTables() {
        String[] es = entityAndStore();
        String phone = "1370000" + seq;
        var lead = members.enroll(es[0], phone, null, null, es[1], "OP");
        assertThat(lead.getStatus()).isEqualTo(MbrMember.LEAD);

        assertThat(members.claimByPerson(lead.getPersonNo())).isEqualTo(1);

        assertThat(memberDb.queryForObject("SELECT status FROM mbr_member WHERE member_no = ?", String.class,
                lead.getMemberNo())).isEqualTo(MbrMember.ACTIVE);
    }

    /** 两张范围表补进会员营销库之后，范围同步写到那里；主库照旧一张会员表都没有。 */
    @Test
    @Order(4)
    void scopeSyncWritesToTheMemberMarketingDatabaseOnceItsTablesExist() throws Exception {
        String v545 = new String(new ClassPathResource("db/migration/V545__brand_member_scopes.sql")
                .getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        for (String table : new String[] {"mbr_scope_member", "mbr_scope_legacy_link"}) {
            int from = v545.indexOf("CREATE TABLE " + table);
            memberDb.execute(v545.substring(from, v545.indexOf(";", from)));
        }
        String[] es = entityAndStore();
        String person = persons.resolveOrCreateByPhone("1360000" + seq).getPersonNo();

        members.onOrderPaid("SUB-SPLIT-" + seq, "U" + seq, person, es[0], es[1], 100, System.currentTimeMillis());

        String memberNo = members.find(es[0], person).orElseThrow().getMemberNo();
        String scopeMemberNo = memberDb.queryForObject("SELECT scope_member_no FROM mbr_scope_member"
                + " WHERE tenant_no = 'MAIN' AND scope_type = 'STORE' AND scope_no = ? AND customer_no = ?",
                String.class, es[1], person);
        assertThat(memberDb.queryForObject("SELECT COUNT(*) FROM mbr_scope_legacy_link"
                + " WHERE legacy_member_no = ? AND scope_member_no = ?", Integer.class, memberNo, scopeMemberNo))
                .isEqualTo(1);
        assertThat(mainMemberTables()).isEmpty();
    }

    private Integer memberRows(String entity) {
        return memberDb.queryForObject("SELECT COUNT(*) FROM mbr_member WHERE entity_no = ?", Integer.class, entity);
    }

    private List<String> mainMemberTables() {
        return main.queryForList("SELECT table_name FROM information_schema.tables"
                + " WHERE table_schema = 'public' AND table_name LIKE 'mbr\\_%'", String.class);
    }
}

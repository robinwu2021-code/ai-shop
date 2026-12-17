package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.portal.biz.BizCouponController;
import ai.neargo.shop.portal.biz.BizCouponController.StatusReq;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponSaveCmd;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponVO;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 商家券模板在会员营销库（TDD-券迁移 P0 + P1）。会员营销句柄绑一个只有新表的独立库，
 * 主库的旧券表全部删掉 —— 与线上的库一致：任何一句落到旧表或主库都会报表不存在。
 *
 * <p>{@code SHOP_TEST_DB=mysql} 时独立库建在 MySQL 上，表直接用设计 DDL（07-n_member.sql）建：
 * JSON 列、列宽、可空性都按线上目标结构走。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:coupon-template-main;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.modules.member-marketing.datasource=rights"})
@ActiveProfiles("test")
class MerchantCouponTemplateFlowTest {

    private static final long START = 1_797_000_000_123L;
    private static final long END = START + 30L * 86_400_000L;

    private static final boolean MYSQL = "mysql".equalsIgnoreCase(System.getenv("SHOP_TEST_DB"));
    private static final String RIGHTS = "shopt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16) + "_cpn";
    private static final String[] TABLES = {"ent_template", "pmt_quota", "pmt_activity_scope"};

    @DynamicPropertySource
    static void rightsDatabase(DynamicPropertyRegistry registry) {
        if (!MYSQL) {
            registry.add("shop.datasources.rights.url",
                    () -> "jdbc:h2:mem:coupon-template-rights;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
            registry.add("shop.datasources.rights.username", () -> "sa");
            registry.add("shop.datasources.rights.password", () -> "");
            return;
        }
        server().execute("CREATE DATABASE " + RIGHTS);
        registry.add("shop.datasources.rights.url", () -> url(RIGHTS));
        registry.add("shop.datasources.rights.username", () -> env("SHOP_TEST_MYSQL_USER", "root"));
        registry.add("shop.datasources.rights.password", () -> env("SHOP_TEST_MYSQL_PASSWORD", "shoptest"));
        registry.add("shop.datasources.rights.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
    }

    @AfterAll
    static void dropRightsDatabase() {
        if (MYSQL) server().execute("DROP DATABASE " + RIGHTS);
    }

    private static JdbcTemplate server() {
        return new JdbcTemplate(new DriverManagerDataSource(url(""), env("SHOP_TEST_MYSQL_USER", "root"),
                env("SHOP_TEST_MYSQL_PASSWORD", "shoptest")));
    }

    private static String url(String db) {
        return env("SHOP_TEST_MYSQL_URL", "jdbc:mysql://127.0.0.1:" + env("SHOP_TEST_MYSQL_PORT", "3499")) + "/" + db
                + "?useSSL=false&allowPublicKeyRetrieval=true&connectionTimeZone=LOCAL&forceConnectionTimeZoneToSession=true";
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    @Autowired BizCouponController controller;
    @Autowired JdbcTemplate main;
    @Autowired @Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource memberData;
    private JdbcTemplate rights;
    private String entity;

    @BeforeEach
    void onlyTheNewTablesExist() throws Exception {
        for (String old : new String[] {"pmt_coupon", "pmt_coupon_version", "pmt_coupon_scope", "pmt_coupon_issue",
                "pmt_user_coupon", "pmt_apply", "ent_template", "pmt_quota", "pmt_activity_scope"}) {
            main.execute("DROP TABLE IF EXISTS " + old);
        }
        rights = new JdbcTemplate(memberData);
        String schema = MYSQL
                ? Files.readString(Path.of("../../docs/technical/design/schema/ddl/07-n_member.sql"))
                : new String(new ClassPathResource("schema-test.sql").getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        for (String table : TABLES) {
            rights.execute("DROP TABLE IF EXISTS " + table);
            int from = schema.indexOf(MYSQL ? "CREATE TABLE `" + table + "` (" : "CREATE TABLE IF NOT EXISTS " + table + "\n");
            rights.execute(schema.substring(from, schema.indexOf("\n)", from) + 2));
        }
        if (MYSQL) {
            // .61 还留着这一过渡列（见设计 DDL 的表注释），活动代码也在写它
            rights.execute("ALTER TABLE pmt_activity_scope ADD COLUMN rule_snapshot TEXT NULL");
        }
        entity = "M" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        main.update("INSERT INTO mch_entity(entity_no,name,status,tenant_no,created_at,updated_at) "
                + "VALUES(?,?,'ACTIVE','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", entity, entity);
        BizContext.set(new BizContext(entity, Set.of(), Set.of(), Set.of("S1"), "S1", true));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                LoginUser.merchant("owner", "owner"), null, AuthorityUtils.NO_AUTHORITIES));
    }

    @AfterEach
    void clear() {
        BizContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("AC1 主库没有旧券表：没建过券的商家，列表返回空而不是 500")
    void listWorksWithoutLegacyTables() {
        assertThat(controller.coupons(false)).isEmpty();
    }

    private CouponSaveCmd cmd(String no, long face, String scopeType, List<String> refs, Integer total, Long budget) {
        return new CouponSaveCmd(no, " 满减券 ", "CASH", face, null, null, 5_000L, null, scopeType, refs, "两家店可用",
                "ABSOLUTE", START, END, null, "CENTER", "ORDER", 1, total, 2, budget);
    }

    @Test
    @DisplayName("建券后列表、详情都读得到，字段原样回来；别的商家看不到")
    void createdCouponIsListedAndReadBack() {
        CouponVO saved = controller.save(cmd(null, 1_000, "STORE", List.of("S1", "S2", "S1"), 10, 20_000L));
        CouponVO read = controller.coupon(saved.couponNo());

        assertThat(controller.coupons(false)).containsExactly(read);
        assertThat(read).isEqualTo(saved);
        assertThat(read.documentNo()).isNotBlank();
        assertThat(read.title()).isEqualTo("满减券");
        assertThat(read.scopeType()).isEqualTo("STORE");
        assertThat(read.scopeRefs()).containsExactly("S1", "S2");
        assertThat(read.scopeDesc()).isEqualTo("两家店可用");
        assertThat(read.startAt()).isEqualTo(START);
        assertThat(read.endAt()).isEqualTo(END);
        assertThat(read.issueMode()).isEqualTo("CENTER");
        assertThat(read.totalCount()).isEqualTo(10);
        assertThat(read.perUserLimit()).isEqualTo(2);
        assertThat(read.budgetMinor()).isEqualTo(20_000L);
        assertThat(read.maxExposureMinor()).isEqualTo(10_000L);
        assertThat(read.status()).isEqualTo("ACTIVE");

        BizContext.set(new BizContext("OTHER", Set.of(), Set.of(), Set.of("S9"), "S9", true));
        assertThat(controller.coupons(true)).isEmpty();
        assertThatThrownBy(() -> controller.coupon(saved.couponNo())).isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("AC2 改券发布新一版：旧版规则与范围原样保留，列表只有最新一版且不换位置")
    void publishFreezesVersionScopeAndQuota() {
        String first = controller.save(cmd(null, 1_000, "STORE", List.of("S1"), 10, 20_000L)).couponNo();
        String second = controller.save(cmd(null, 500, "ALL", null, 10, null)).couponNo();

        CouponVO edited = controller.save(cmd(first, 1_500, "ALL", List.of(), 12, null));

        assertThat(edited.benefitValue()).isEqualTo(1_500L);
        assertThat(edited.scopeType()).isEqualTo("ALL");
        assertThat(edited.scopeRefs()).isEmpty();
        assertThat(edited.totalCount()).isEqualTo(12);
        assertThat(edited.budgetMinor()).as("预算能改回不设").isNull();
        assertThat(controller.coupons(true)).extracting(CouponVO::couponNo).containsExactly(second, first);

        var versions = rights.queryForList("SELECT * FROM ent_template WHERE template_no=? ORDER BY id", first);
        assertThat(versions).hasSize(2);
        assertThat(versions.get(0).get("benefit_value")).isEqualTo(1_000L);
        assertThat(versions.get(0).get("status")).isEqualTo("DISABLED");
        assertThat(versions.get(0).get("effective_to")).isNotNull();
        assertThat(versions.get(1).get("status")).isEqualTo("ACTIVE");
        assertThat(rights.queryForList("SELECT ref_no FROM pmt_activity_scope WHERE owner_type='ENT_TEMPLATE' "
                + "AND version_no=?", String.class, versions.get(0).get("version_no"))).containsExactly("S1");
        assertThat(rights.queryForObject("SELECT COUNT(*) FROM pmt_quota WHERE target_type='TEMPLATE' AND target_no=?",
                Integer.class, first)).isEqualTo(1);
    }

    @Test
    @DisplayName("已发出去的张数与敞口算进校验：发行量不能低于已领，预算要兜得住已发加剩余")
    void editRespectsWhatIsAlreadyIssued() {
        String no = controller.save(cmd(null, 1_000, "ALL", null, 10, 20_000L)).couponNo();
        rights.update("UPDATE pmt_quota SET quota_used=4, budget_used_minor=4000 WHERE target_no=?", no);

        CouponVO read = controller.coupon(no);
        assertThat(read.receivedCount()).isEqualTo(4);
        assertThat(read.maxExposureMinor()).isEqualTo(10_000L);
        assertThatThrownBy(() -> controller.save(cmd(no, 1_000, "ALL", null, 3, null)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.COUPON_TOTAL_BELOW_ISSUED));
        // 已发 4 张 × 10 元 + 剩 6 张 × 20 元 = 160 元
        assertThatThrownBy(() -> controller.save(cmd(no, 2_000, "ALL", null, 10, 15_999L)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.COUPON_BUDGET_BELOW_EXPOSURE));
        CouponVO edited = controller.save(cmd(no, 2_000, "ALL", null, 10, 16_000L));
        assertThat(edited.receivedCount()).isEqualTo(4);
        assertThat(edited.maxExposureMinor()).isEqualTo(16_000L);
        assertThat(rights.queryForObject("SELECT COUNT(*) FROM ent_template WHERE template_no=?", Integer.class, no))
                .as("被拒的两次没有留下版本").isEqualTo(2);
    }

    @Test
    @DisplayName("AC3 暂停、恢复、结束：改内容不改变暂停；结束后不在默认列表里，也不能复活")
    void pauseResumeEnd() {
        String no = controller.save(cmd(null, 1_000, "ALL", null, 10, null)).couponNo();

        assertThat(controller.setStatus(no, new StatusReq("PAUSED")).status()).isEqualTo("PAUSED");
        assertThat(controller.save(cmd(no, 1_200, "ALL", null, 10, null)).status()).isEqualTo("PAUSED");
        assertThat(controller.setStatus(no, new StatusReq("ACTIVE")).status()).isEqualTo("ACTIVE");
        assertThat(controller.setStatus(no, new StatusReq("ENDED")).status()).isEqualTo("ENDED");

        assertThat(controller.coupons(false)).isEmpty();
        assertThat(controller.coupons(true)).extracting(CouponVO::status).containsExactly("ENDED");
        assertThatThrownBy(() -> controller.setStatus(no, new StatusReq("ACTIVE"))).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> controller.setStatus("NO-SUCH", new StatusReq("PAUSED")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }
}

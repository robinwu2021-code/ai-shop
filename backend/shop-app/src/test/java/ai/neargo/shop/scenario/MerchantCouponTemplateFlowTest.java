package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.portal.biz.BizCouponController;
import ai.neargo.shop.portal.biz.BizCouponController.StatusReq;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponSaveCmd;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponIssueVO;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponIssueVO.SkipReason;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponVO;
import ai.neargo.shop.promotion.dto.CouponVOs.HeldCoupon;
import ai.neargo.shop.promotion.service.CouponGrantService;
import ai.neargo.shop.promotion.service.CouponGrantService.DirectTarget;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.promotion.service.OpsCouponService;
import ai.neargo.shop.promotion.service.OpsPromotionService;
import ai.neargo.shop.promotion.service.CouponRedeemService;
import ai.neargo.shop.promotion.service.CouponRedeemService.RedeemCommand;
import ai.neargo.shop.promotion.service.CouponUseService;
import ai.neargo.shop.promotion.service.CouponWalletService;
import ai.neargo.shop.spi.marketing.ActivityOrderFactsPort;
import ai.neargo.shop.spi.marketing.AudienceRefPort;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.member.MemberQueryPort.Audience;
import ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem;
import ai.neargo.shop.spi.member.MemberQueryPort.AudienceResolution;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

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
    private static final String[] TABLES = {"ent_template", "pmt_quota", "pmt_activity_scope",
            "ent_issue_batch", "ent_grant", "ent_instance", "ent_ledger", "ent_use_intent", "ent_usage",
            "rvw_review" /* 券包带店名，查店名会顺带查评分 */};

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
    private String store;
    @Autowired CouponGrantService grants;
    @Autowired CouponWalletService wallet;
    @Autowired CouponUseService uses;
    @Autowired AudienceRefPort audienceRefs;
    @Autowired OpsPromotionService opsPromotion;
    @Autowired PlatformTransactionManager mainTx;
    /** 会员表不在这个只有券表的库里；选人由会员域自己的测试覆盖 */
    @MockitoSpyBean MemberQueryPort members;
    @MockitoBean ActivityOrderFactsPort orders;

    @BeforeEach
    void onlyTheNewTablesExist() throws Exception {
        for (String old : new String[] {"pmt_coupon", "pmt_coupon_version", "pmt_coupon_scope", "pmt_coupon_issue",
                "pmt_user_coupon", "pmt_apply", "mkt_coupon", "mkt_user_coupon", "mkt_coupon_issue"}) {
            main.execute("DROP TABLE IF EXISTS " + old);
        }
        for (String moved : TABLES) {
            main.execute("DROP TABLE IF EXISTS " + moved);
        }
        rights = new JdbcTemplate(memberData);
        for (String table : TABLES) {
            rights.execute("DROP TABLE IF EXISTS " + table);
        }
        if (MYSQL) {
            String schema = Files.readString(Path.of("../../docs/technical/design/schema/ddl/07-n_member.sql"))
                    + Files.readString(Path.of("../../docs/technical/design/schema/ddl/07-n_member-待迁出.sql"));
            for (String table : TABLES) {
                int from = schema.indexOf("CREATE TABLE `" + table + "` (");
                rights.execute(schema.substring(from, schema.indexOf("\n)", from) + 2));
            }
        } else {
            MemberMarketingTestTables.create(rights, TABLES);
        }
        entity = "M" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        main.update("INSERT INTO mch_entity(entity_no,name,status,tenant_no,created_at,updated_at) "
                + "VALUES(?,?,'ACTIVE','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", entity, entity);
        store = "ST" + entity.substring(0, 18);
        main.update("INSERT INTO mch_store(store_no,entity_no,name,status,tenant_no,created_at,updated_at) "
                + "VALUES(?,?,?,'ACTIVE','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", store, entity, store);
        BizContext.set(new BizContext(entity, Set.of(), Set.of(), Set.of(store), store, true));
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
        rights.update("UPDATE pmt_quota SET quota_used=4, budget_used_amount=4000 WHERE target_no=?", no);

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

    // ---- 发放、领取、使用（P2～P4） ----

    private String coupon(String issueMode, String redeemMode, int times, Integer total, int perUser, Long budget) {
        return controller.save(new CouponSaveCmd(null, "减十元", "CASH", 1_000L, null, null, 5_000L, null, "ALL", null,
                null, "RELATIVE", null, null, 30, issueMode, redeemMode, times, total, perUser, budget)).couponNo();
    }

    private static final List<AudienceItem> EVERYONE = List.of(new AudienceItem(AudienceItem.SEGMENT, "@ALL"));

    private void audience(int matched, String... users) {
        doReturn(new AudienceResolution(matched, java.util.Arrays.stream(users).map(u -> new Audience("MB" + u, u)).toList(),
                List.of(), true)).when(members).resolve(eq(entity), any(), any());
    }

    private CouponIssueVO issue(String couponNo, String key) {
        return grants.issue(entity, couponNo, null, EVERYONE, "OP", key, false);
    }

    private List<CouponPort.MerchantAmount> goods(long amount) {
        return List.of(new CouponPort.MerchantAmount(entity, amount, store));
    }

    private int count(String table) {
        return rights.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private static void fails(ErrorCode code, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    @Test
    @DisplayName("AC4 定向发券：计划、已发、跳过与原因都对得上；同一个键重放不多发，换对象则拒绝")
    void targetedIssueReportsSkips() {
        String no = coupon("TARGETED", "ORDER", 1, 2, 1, null);
        audience(2, "U1");
        assertThat(issue(no, "k1").issued()).isEqualTo(1);

        audience(5, "U1", "U2", "U3");
        CouponIssueVO second = issue(no, "k2");
        assertThat(second.planned()).isEqualTo(5);
        assertThat(second.issued()).isEqualTo(1);
        assertThat(second.skipped()).isEqualTo(4);
        assertThat(second.skipReasons()).containsExactlyInAnyOrder(new SkipReason("UNREACHABLE", 2),
                new SkipReason("ALREADY_HAS", 1), new SkipReason("SOLD_OUT", 1));
        assertThat(second.amountMinor()).isEqualTo(1_000L);
        assertThat(second.documentNo()).isNotBlank();
        assertThat(second.audiences()).isEqualTo(EVERYONE);
        assertThat(second.segmentNo()).isEqualTo("@ALL");

        assertThat(issue(no, "k2")).isEqualTo(second);
        fails(ErrorCode.CONFLICT, () -> grants.issue(entity, no, "@NEW", null, "OP", "k2", false));
        assertThat(count("ent_instance")).isEqualTo(2);
        assertThat(count("ent_ledger")).isEqualTo(2);
        assertThat(controller.issues(no)).extracting(CouponIssueVO::issueNo)
                .containsExactly(second.issueNo(), grants.issues(entity, null).getLast().issueNo());
        assertThat(grants.issues("OTHER", null)).isEmpty();
        assertThat(audienceRefs.couponIssuesUsing(entity, "@ALL")).as("人群页看得到被哪次发券用过")
                .extracting(r -> r.refNo() + r.name()).containsExactlyInAnyOrder(
                        second.issueNo() + "减十元", grants.issues(entity, null).getLast().issueNo() + "减十元");
        assertThat(audienceRefs.couponIssuesUsing("OTHER", "@ALL")).isEmpty();
        assertThat(opsPromotion.coupons(entity)).singleElement().satisfies(c -> {
            assertThat(c.couponNo()).isEqualTo(no);
            assertThat(c.entityNo()).isEqualTo(entity);
            assertThat(c.receivedCount()).isEqualTo(2);
            assertThat(c.maxExposureMinor()).isEqualTo(2_000L);
            assertThat(c.flags()).containsExactlyInAnyOrder("NO_BUDGET", "NEARLY_OUT");
        });
        assertThat(controller.coupon(no).receivedCount()).isEqualTo(2);

        controller.setStatus(no, new StatusReq("PAUSED"));
        fails(ErrorCode.COUPON_NOT_ACTIVE, () -> issue(no, "k3"));
    }

    @Test
    @DisplayName("领取后 N 天有效在发放那一刻定下：改成 1 天只影响之后发的，两次发放都留在这张券的记录里")
    void relativeValidityIsFrozenAtIssue() {
        String no = coupon("TARGETED", "ORDER", 1, 10, 1, null);
        audience(1, "U1");
        String before = issue(no, "k1").issueNo();

        controller.save(new CouponSaveCmd(no, "减十元", "CASH", 1_000L, null, null, 5_000L, null, "ALL", null,
                null, "RELATIVE", null, null, 1, "TARGETED", "ORDER", 1, 10, 1, null));
        audience(1, "U2");
        String after = issue(no, "k2").issueNo();

        HeldCoupon old = wallet.held("U1").getFirst();
        HeldCoupon fresh = wallet.held("U2").getFirst();
        assertThat(old.expireAt() - old.receivedAt()).isEqualTo(30 * 86_400_000L);
        assertThat(fresh.expireAt() - fresh.receivedAt()).isEqualTo(86_400_000L);
        assertThat(controller.issues(no)).extracting(CouponIssueVO::issueNo).containsExactly(after, before);
    }

    @Test
    @DisplayName("超出预算整批拒绝，一张都不发")
    void budgetRejectsTheWholeBatch() {
        String no = coupon("TARGETED", "ORDER", 1, 2, 1, 2_000L);
        // 预算建券时就要兜得住总敞口，这里直接把它改小，摆出「快花完了」
        rights.update("UPDATE pmt_quota SET budget_limit_amount=1500 WHERE target_no=?", no);
        audience(2, "U1", "U2");
        fails(ErrorCode.COUPON_BUDGET_EXCEEDED, () -> issue(no, null));
        assertThat(count("ent_instance") + count("ent_grant") + count("ent_issue_batch")).isZero();
        assertThat(controller.coupon(no).receivedCount()).isZero();
    }

    @Test
    @DisplayName("AC5 领券：进「我的券」；同一次请求重放还是那张；超过每人限领被拒；领完了别人也领不到")
    void claimAppearsInMineAndRespectsPerUserLimit() {
        String no = coupon("CENTER", "ORDER", 1, 3, 2, null);
        assertThat(wallet.center(null)).singleElement().satisfies(c -> {
            assertThat(c.couponNo()).isEqualTo(no);
            assertThat(c.remain()).isEqualTo(3);
            assertThat(c.received()).isFalse();
        });

        String first = grants.claim("U1", no, "r1");
        assertThat(grants.claim("U1", no, "r1")).isEqualTo(first);
        assertThat(grants.claim("U1", no, null)).isNotEqualTo(first);
        fails(ErrorCode.COUPON_SOLD_OUT, () -> grants.claim("U1", no, "r2"));

        assertThat(wallet.held("U1")).hasSize(2).allSatisfy(h -> {
            assertThat(h.status()).isEqualTo("UNUSED");
            assertThat(h.usableNow()).isTrue();
            assertThat(h.documentNo()).isNotBlank();
        });
        assertThat(wallet.center("U1").getFirst().received()).isTrue();
        assertThat(wallet.center("U2").getFirst().received()).isFalse();
        grants.claim("U2", no, "r1");
        fails(ErrorCode.COUPON_SOLD_OUT, () -> grants.claim("U3", no, "r1"));
        fails(ErrorCode.NOT_FOUND, () -> grants.claim("U3", "NO-SUCH", null));
        String targeted = coupon("TARGETED", "ORDER", 1, 3, 1, null);
        fails(ErrorCode.NOT_FOUND, () -> grants.claim("U3", targeted, null));
        fails(ErrorCode.NOT_FOUND, () -> wallet.held("U3", first));
    }

    @Test
    @DisplayName("同一张券许多人同时抢：不超发，也不因锁等待报错")
    void concurrentClaimsNeverOversell() throws Exception {
        String no = coupon("CENTER", "ORDER", 1, 3, 1, null);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        try {
            var tries = new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int n = 0; n < 8; n++) {
                String user = "UC" + n;
                tries.add(pool.submit(() -> {
                    try {
                        grants.claim(user, no, null);
                        return true;
                    } catch (BizException e) {
                        assertThat(e.errorCode()).isEqualTo(ErrorCode.COUPON_SOLD_OUT);
                        return false;
                    }
                }));
            }
            int got = 0;
            for (var t : tries) got += t.get() ? 1 : 0;
            assertThat(got).isEqualTo(3);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("ent_instance")).isEqualTo(3);
    }

    @Test
    @DisplayName("AC3 AC6 AC7 下单占券、成单用掉、取消只退一次；券停用后手里的照样能用")
    void orderUsesAndGivesBack() {
        String no = coupon("CENTER", "ORDER", 1, 3, 1, null);
        String held = grants.claim("U1", no, null);
        controller.setStatus(no, new StatusReq("ENDED"));

        fails(ErrorCode.COUPON_NOT_APPLICABLE, () -> uses.quote("U1", held, goods(4_999)));
        fails(ErrorCode.COUPON_NOT_APPLICABLE, () -> uses.quote("U2", held, goods(6_000)));
        CouponPort.Allocation off = uses.quote("U1", held, goods(6_000));
        assertThat(off.totalDiscount()).isEqualTo(1_000L);
        assertThat(off.byMerchant()).isTrue();
        assertThat(uses.usable("U1")).containsExactly(held);

        new TransactionTemplate(mainTx).executeWithoutResult(tx -> {
            uses.use("U1", held, "O1", off);
            fails(ErrorCode.COUPON_NOT_APPLICABLE, () -> uses.use("U1", held, "O2", off));
        });
        assertThat(wallet.held("U1", held).status()).isEqualTo("USED");
        assertThat(uses.used("O1").title()).isEqualTo("减十元");
        assertThat(controller.coupon(no).usedTimes()).isEqualTo(1);
        assertThat(controller.coupon(no).spentMinor()).isEqualTo(1_000L);

        assertThat(uses.giveBack("O1")).isTrue();
        assertThat(uses.giveBack("O1")).isTrue();
        HeldCoupon back = wallet.held("U1", held);
        assertThat(back.status()).isEqualTo("UNUSED");
        assertThat(back.usedAt()).isNull();
        assertThat(uses.used("O1")).isNull();
        assertThat(uses.returnedTitle("O1")).isEqualTo("减十元");
        assertThat(controller.coupon(no).usedTimes()).isZero();
        assertThat(rights.queryForObject("SELECT remaining_units FROM ent_instance WHERE instance_no=?", Integer.class, held))
                .as("取消两次只退一次").isEqualTo(1);
        assertThat(rights.queryForList("SELECT biz_type FROM ent_ledger WHERE instance_no=? ORDER BY asset_seq",
                String.class, held)).containsExactly("GRANT", "HOLD", "USE", "REVERSE");
        assertThat(uses.giveBack("NO-COUPON-ORDER")).isFalse();
    }

    @Test
    @DisplayName("下单失败放开占用；进程死在中间的，到点后按订单在不在收尾")
    void failedOrCrashedOrdersDoNotKeepTheCoupon() {
        String no = coupon("CENTER", "ORDER", 1, 9, 2, null);
        String a = grants.claim("U1", no, null);
        String b = grants.claim("U1", no, null);
        CouponPort.Allocation off = uses.quote("U1", a, goods(6_000));

        new TransactionTemplate(mainTx).executeWithoutResult(tx -> {
            uses.use("U1", a, "O1", off);
            tx.setRollbackOnly();
        });
        assertThat(wallet.held("U1", a).usableNow()).isTrue();

        // 外层回滚了，订单其实已经写成（交易库提交了，回应丢了）：券算用掉
        when(orders.placed("MAIN", "O4")).thenReturn(true);
        String c = grants.claim("U2", no, null);
        new TransactionTemplate(mainTx).executeWithoutResult(tx -> {
            uses.use("U2", c, "O4", uses.quote("U2", c, goods(6_000)));
            tx.setRollbackOnly();
        });
        assertThat(wallet.held("U2", c).status()).isEqualTo("USED");

        new TransactionTemplate(mainTx).executeWithoutResult(tx -> uses.use("U1", a, "O2", off));
        new TransactionTemplate(mainTx).executeWithoutResult(tx -> uses.use("U1", b, "O3", off));
        // 摆成「占住之后进程死了」：两张都停在占用中，一单落了库一单没有
        rights.update("DELETE FROM ent_usage");
        rights.update("UPDATE ent_use_intent SET status='HELD', usage_no=NULL WHERE source_no IN ('O2','O3')");
        rights.update("UPDATE ent_instance SET status='ACTIVE', remaining_units=1, reserved_units=1");
        when(orders.placed("MAIN", "O2")).thenReturn(true);
        assertThat(uses.recoverPending(10)).as("没到点不动").isZero();
        rights.update("UPDATE ent_use_intent SET expires_at='2020-01-01 00:00:00'");

        assertThat(uses.recoverPending(10)).isEqualTo(2);
        assertThat(wallet.held("U1", a).status()).isEqualTo("USED");
        assertThat(wallet.held("U1", b).usableNow()).isTrue();
        assertThat(uses.recoverPending(10)).isZero();
    }

    @Test
    @DisplayName("AC8 到店核销：先看后核；连点返回同一结果；用完再核被拒；别家的码查不到；不能拿去下单")
    void storeCodeRedeemsOnce() {
        String no = coupon("TARGETED", "STORE_CODE", 2, 5, 1, null);
        audience(1, "U1");
        issue(no, null);
        var mine = wallet.all("U1").getFirst();
        assertThat(mine.redeemCode()).hasSize(8);
        assertThat(mine.remaining()).isEqualTo(2);
        assertThat(wallet.held("U1")).as("到店券不进下单可选的券").isEmpty();
        fails(ErrorCode.COUPON_NOT_APPLICABLE, () -> uses.quote("U1", mine.userCouponNo(), goods(9_000)));

        var redeem = (CouponRedeemService) uses;
        assertThat(redeem.peek(entity, mine.redeemCode().toLowerCase()).redeemable()).isTrue();
        fails(ErrorCode.COUPON_CODE_NOT_FOUND, () -> redeem.peek("OTHER", mine.redeemCode()));
        assertThat(redeem.redeem(new RedeemCommand(entity, store, "STAFF", mine.redeemCode(), 1, null, null)).remaining()).isEqualTo(1);
        var again = redeem.redeem(new RedeemCommand(entity, store, "STAFF", mine.redeemCode(), 1, null, null));
        assertThat(again.duplicated()).isTrue();
        assertThat(again.remaining()).isEqualTo(1);
        rights.update("UPDATE ent_instance SET used_at='2020-01-01 00:00:00'");
        assertThat(redeem.redeem(new RedeemCommand(entity, store, "STAFF", mine.redeemCode(), 1, null, null)).usedUp()).isTrue();
        rights.update("UPDATE ent_instance SET used_at='2020-01-01 00:00:00'");
        assertThat(redeem.peek(entity, mine.redeemCode()).reason()).isEqualTo("USED_UP");
        fails(ErrorCode.COUPON_NOT_APPLICABLE, () -> redeem.redeem(new RedeemCommand(entity, store, "STAFF", mine.redeemCode(), 1, null, null)));
        assertThat(rights.queryForList("SELECT store_no, operator_no, amount FROM ent_usage")).hasSize(2)
                .allSatisfy(u -> assertThat(u).containsEntry("store_no", store).containsEntry("operator_no", "STAFF")
                        .containsEntry("amount", 0L));
        assertThat(controller.issues(no).getFirst().usedCount()).isEqualTo(2);
    }

    // ---- 平台券与「店铺券」活动（P4） ----

    @Autowired OpsCouponService ops;
    @Autowired CouponTemplateService templates;

    @Test
    @DisplayName("平台券：一次发两张记一条；哪家的货都能抵；改券后归档与建券时间不变；商家的发放记录里看不到")
    void platformCouponLifecycle() {
        String no = new CouponFixture(templates).cash(CouponFixture.PLATFORM, "平台减十元", 1_000L, 5_000L, 5, 2);
        grants.issueTo(no, "U1", 2, new DirectTarget("SINGLE_USER", "售后补偿"), "OP");

        assertThat(ops.issues(no)).singleElement().satisfies(b -> {
            assertThat(b.count()).isEqualTo(2);
            assertThat(b.amount()).isEqualTo(2_000L);
            assertThat(b.targetDesc()).isEqualTo("售后补偿");
            assertThat(b.couponName()).isEqualTo("平台减十元");
            assertThat(b.documentNo()).isNotBlank();
        });
        assertThat(count("ent_grant")).isEqualTo(1);
        assertThat(grants.issues(CouponFixture.PLATFORM, no)).isEmpty();
        fails(ErrorCode.COUPON_USER_LIMIT, () -> grants.reward("U1", no, 1, "ACT1", "K1"));

        var held = wallet.held("U1");
        assertThat(held).hasSize(2);
        String mine = held.getFirst().userCouponNo();
        CouponPort.Allocation quote = uses.quote("U1", mine, goods(9_000));
        assertThat(quote.totalDiscount()).isEqualTo(1_000L);
        assertThat(quote.byMerchant()).as("平台券由平台出钱").isFalse();
        uses.use("U1", mine, "SO-P1", quote);

        var before = ops.list(null, null, false).getFirst();
        assertThat(before.issued()).isEqualTo(2);
        assertThat(before.redeemed()).isEqualTo(1);
        assertThat(before.issuedAmount()).isEqualTo(2_000L);
        assertThat(before.merchantNo()).isNull();
        assertThat(ops.setArchived(no, true)).isPositive();
        var edited = ops.save(new ai.neargo.shop.promotion.dto.CouponSaveCmd(no, "改了名", "FULL_CUT", 500L, null,
                null, 0L, 9, 2, null, START, END), "OP");
        assertThat(edited.name()).isEqualTo("改了名");
        assertThat(edited.archivedAt()).isNotNull();
        assertThat(edited.createdAt()).isEqualTo(before.createdAt());
        assertThat(ops.list(null, null, false)).isEmpty();
        assertThat(ops.setArchived(no, false)).isZero();
        assertThat(ops.list("ACTIVE", null, false)).hasSize(1);
        assertThat(ops.list("PAUSED", null, false)).isEmpty();
    }

    @Test
    @DisplayName("「店铺券」活动的券：随活动启停，重复保存是同一张；运营看得到但改不了内容；结束后活动不能让它复活")
    void campaignCouponFollowsItsCampaign() {
        String no = CouponTemplateService.CAMPAIGN_PREFIX + "CA1";
        templates.syncCampaign(entity, cmd(no, 1_000, "ALL", null, 10, null), false);
        assertThat(wallet.center("U1")).isEmpty();
        templates.syncCampaign(entity, cmd(no, 800, "ALL", null, 10, null), true);
        assertThat(wallet.center("U1")).singleElement().satisfies(c -> assertThat(c.benefitValue()).isEqualTo(800L));

        assertThat(ops.list(null, null, false)).singleElement().satisfies(c -> {
            assertThat(c.couponNo()).isEqualTo(no);
            assertThat(c.merchantNo()).isEqualTo(entity);
            assertThat(c.funder()).isEqualTo("MERCHANT");
        });
        fails(ErrorCode.NOT_FOUND, () -> ops.save(new ai.neargo.shop.promotion.dto.CouponSaveCmd(no, "x", "FULL_CUT",
                500L, null, null, 0L, 9, 2, null, START, END), "OP"));
        ops.setStatus(no, "ENDED", "违规");
        templates.syncCampaign(entity, cmd(no, 800, "ALL", null, 10, null), true);
        assertThat(wallet.center("U1")).isEmpty();
        fails(ErrorCode.CONFLICT, () -> ops.setStatus(no, "ACTIVE", "恢复"));

        // 商家自己建的券不归运营这一页管
        String own = coupon("CENTER", "ORDER", 1, 10, 1, null);
        assertThat(ops.list(null, null, true)).extracting(v -> v.couponNo()).doesNotContain(own);
        fails(ErrorCode.NOT_FOUND, () -> ops.setStatus(own, "PAUSED", "试试"));
    }
}

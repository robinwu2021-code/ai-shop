package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.member.service.MemberReachService;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.member.service.ScheduledReachService;
import ai.neargo.shop.promotion.service.impl.ActivityOrderQuota;
import ai.neargo.shop.promotion.service.impl.ActivityOrderQuota.Counter;
import ai.neargo.shop.promotion.service.impl.ActivityOrderQuota.Request;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem;
import ai.neargo.shop.user.service.PersonService;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 会员营销库在<b>真 MySQL 的第二个库</b>上（TDD-会员营销库收敛 P6-Q / P6-M1，执行方案 C2、C3）：
 * 名额台账的回滚退回与提交确认、并发占名额不超卖、会员与触达只落会员营销库。
 * 会员营销库的表由正式迁移 db/n_member 建：测试建表脚本多给了默认值，漏写的必填列在它上面测不出来。
 * 需要 SHOP_TEST_DB=mysql 与 backend/scripts/test-mysql.sh up；H2 下跳过。
 */
@EnabledIfEnvironmentVariable(named = "SHOP_TEST_DB", matches = "(?i)mysql")
@SpringBootTest(properties = {"shop.promotion.activity.enabled=true", "shop.modules.member-marketing.datasource=rights",
        "shop.member-marketing.flyway.enabled=true"})
@ActiveProfiles("test")
class MemberMarketingMysqlDualDatabaseTest {
    private static final String TENANT = "MAIN";
    private static final String SERVER = "jdbc:mysql://127.0.0.1:" + env("SHOP_TEST_MYSQL_PORT", "3499");
    private static final String USER = env("SHOP_TEST_MYSQL_USER", "root");
    private static final String PASSWORD = env("SHOP_TEST_MYSQL_PASSWORD", "shoptest");
    private static final String RIGHTS_DB = "shopt_mm_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    private static int seq = 9000;

    @Autowired ActivityOrderQuota quota;
    @Autowired MemberService members;
    @Autowired MemberReachService reach;
    @Autowired ScheduledReachService scheduled;
    @Autowired PersonService persons;
    @Autowired JdbcTemplate main;
    @Autowired @Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource memberData;
    @Autowired @Qualifier("transactionManager") PlatformTransactionManager mainTx;
    private JdbcTemplate rights;

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v;
    }

    private static String url(String db) {
        return SERVER + "/" + db + "?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=UTF-8"
                + "&connectionTimeZone=LOCAL&forceConnectionTimeZoneToSession=true";
    }

    @DynamicPropertySource static void rightsDatabase(DynamicPropertyRegistry registry) throws Exception {
        try (Connection admin = DriverManager.getConnection(url(""), USER, PASSWORD); Statement st = admin.createStatement()) {
            st.execute("CREATE DATABASE `" + RIGHTS_DB + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        }
        registry.add("shop.datasources.rights.url", () -> url(RIGHTS_DB));
        registry.add("shop.datasources.rights.username", () -> USER);
        registry.add("shop.datasources.rights.password", () -> PASSWORD);
        registry.add("shop.datasources.rights.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
    }

    @AfterAll static void dropRights() throws Exception {
        try (Connection admin = DriverManager.getConnection(url(""), USER, PASSWORD); Statement st = admin.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS `" + RIGHTS_DB + "`");
        }
    }

    @BeforeEach void handles() { rights = new JdbcTemplate(memberData); }

    private String id() { return UUID.randomUUID().toString().replace("-", "").substring(0, 24); }

    private String activity(int quotaLimit, long budget, int perUser) {
        String activity = "A" + id();
        rights.update("INSERT INTO pmt_quota (tenant_no,quota_no,target_type,target_no,activity_no,quota_dimension,user_no,currency,"
                + "quota_limit,quota_held,quota_used,budget_limit_amount,budget_held_amount,budget_used_amount,per_user_limit,"
                + "deleted,version,created_at,updated_at,created_by,updated_by) VALUES (?,?,'ACTIVITY',?,?,'TOTAL','','CNY',?,0,0,"
                + "?,0,0,?,0,0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'T','T')", TENANT, "Q" + id(), activity, activity, quotaLimit, budget, perUser);
        return activity;
    }

    private long used(String activity) {
        return rights.queryForObject("SELECT quota_used FROM pmt_quota WHERE target_no=? AND quota_dimension='TOTAL'", Long.class, activity);
    }

    private String status(Request r) {
        return rights.queryForObject("SELECT status FROM pmt_reservation WHERE reservation_type=? AND source_key=?",
                String.class, ActivityOrderQuota.TYPE, r.sourceKey());
    }

    private Request request(String activity, String user, String order) {
        return new Request(Counter.PUBLISHED, TENANT, activity, "V1", "满减", null, user, order, "S" + order, "E1", "ST1", "CNY",
                1, 100L, 0L, 100L, PmtCoupon.REDEEM_ORDER, null, true);
    }

    @Test void capacityIsInASeparateTransactionFromTheOrder() {
        assertThat(quota.sharesOrderTransaction()).isFalse();
    }

    @Test void rolledBackOrderGivesTheCapacityBackAndCanTakeItAgain() {
        String activity = activity(10, 1000, 5);
        var r = request(activity, "U1", "O1");
        assertThatThrownBy(() -> new TransactionTemplate(mainTx).executeWithoutResult(s -> {
            quota.reserve(r);
            assertThat(used(activity)).isEqualTo(1);
            throw new IllegalStateException("order failed after capacity was taken");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(used(activity)).isZero();
        new TransactionTemplate(mainTx).executeWithoutResult(s -> quota.reserve(r));
        assertThat(used(activity)).isEqualTo(1);
        assertThat(status(r)).isEqualTo("COMMITTED");
    }

    @Test void committedOrderKeepsAndConfirmsTheCapacity() {
        String activity = activity(10, 1000, 5);
        var r = request(activity, "U1", "O2");
        new TransactionTemplate(mainTx).executeWithoutResult(s -> quota.reserve(r));
        assertThat(used(activity)).isEqualTo(1);
        assertThat(status(r)).isEqualTo("COMMITTED");
    }

    /** 30 个人同时抢 5 个名额（预算只够 5 笔）：恰好 5 个成功，已用与预算都不超。 */
    @Test void concurrentOrdersNeverOversellTheActivity() throws Exception {
        String activity = activity(5, 500, 1);
        int threads = 30;
        var pool = Executors.newFixedThreadPool(threads);
        var start = new CountDownLatch(1);
        var ok = new AtomicInteger();
        List<Future<?>> all = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            final int n = i;
            all.add(pool.submit(() -> {
                start.await();
                try {
                    new TransactionTemplate(mainTx).executeWithoutResult(s -> quota.reserve(request(activity, "U" + n, "OC" + n + id())));
                    ok.incrementAndGet();
                } catch (RuntimeException rejected) {
                    // 名额没了：预期
                }
                return null;
            }));
        }
        start.countDown();
        for (var f : all) f.get();
        pool.shutdown();
        assertThat(ok.get()).isEqualTo(5);
        assertThat(used(activity)).isEqualTo(5);
        assertThat(rights.queryForObject("SELECT budget_used_amount FROM pmt_quota WHERE target_no=? AND quota_dimension='TOTAL'",
                Long.class, activity)).isEqualTo(500);
        assertThat(rights.queryForObject("SELECT COUNT(*) FROM pmt_reservation WHERE activity_no=? AND status='COMMITTED'",
                Integer.class, activity)).isEqualTo(5);
    }

    @Test void memberAndReachLiveOnlyInTheMemberMarketingDatabase() {
        String person = persons.resolveOrCreateByPhone("1380000" + (++seq)).getPersonNo();
        String entity = "M-MM-" + seq;
        persons.bindOnLogin("U" + seq, "1380000" + seq);
        members.onOrderPaid("SUB-MM-" + seq, "U" + seq, person, entity, "ST-1", 100, System.currentTimeMillis() - 30L * 24 * 3600_000);
        String memberNo = members.find(entity, person).orElseThrow().getMemberNo();
        var all = List.of(new AudienceItem(AudienceItem.ALL, "*"));
        String taskNo = reach.send(entity, all, "全部会员", "NOTICE", "新品", "来看看", "OP").taskNo();

        assertThat(rights.queryForObject("SELECT COUNT(*) FROM mbr_member WHERE member_no=?", Integer.class, memberNo)).isEqualTo(1);
        assertThat(main.queryForObject("SELECT COUNT(*) FROM mbr_member WHERE member_no=?", Integer.class, memberNo)).isZero();
        assertThat(rights.queryForObject("SELECT COUNT(*) FROM mbr_reach_log WHERE task_no=?", Integer.class, taskNo)).isEqualTo(1);
        assertThat(main.queryForObject("SELECT COUNT(*) FROM mbr_reach_log WHERE task_no=?", Integer.class, taskNo)).isZero();
        assertThat(rights.queryForObject("SELECT COUNT(*) FROM mbr_reach_task WHERE task_no=?", Integer.class, taskNo)).isEqualTo(1);
    }

    @Test void scheduledReachIsCreatedAndDeliveredOnTheMigratedSchema() {
        String entity = "M-MM-S-" + (++seq);
        main.update("INSERT INTO mch_entity(entity_no,name,status,market,tenant_no,created_at,updated_at) "
                + "VALUES (?,'schedule','ACTIVE','CN','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", entity);
        String phone = "1380000" + seq;
        String person = persons.resolveOrCreateByPhone(phone).getPersonNo();
        persons.bindOnLogin("U" + seq, phone);
        members.onOrderPaid("SUB-MM-" + seq, "U" + seq, person, entity, "ST-1", 100, System.currentTimeMillis());
        var local = LocalDateTime.now(ZoneId.of("Asia/Shanghai")).plusDays(1).withNano(0);

        String taskNo = scheduled.schedule(entity, new ScheduledReachService.Request(
                List.of(new AudienceItem(AudienceItem.ALL, "*")), "全部会员", "NOTICE", "新品", "来看看", local), "OP", "k1");

        assertThat(rights.queryForMap("SELECT sent_count, pushed_count, skipped_count FROM mbr_reach_task WHERE task_no=?", taskNo))
                .containsEntry("sent_count", 0).containsEntry("pushed_count", 0).containsEntry("skipped_count", 0);
        rights.update("UPDATE mbr_reach_task SET scheduled_at='1970-01-01 00:00:00' WHERE task_no=?", taskNo);
        assertThat(scheduled.dispatchDue(5)).isOne();
        assertThat(reach.task(entity, taskNo).orElseThrow().sent()).isOne();
    }
}

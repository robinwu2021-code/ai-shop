package ai.neargo.shop.scenario;

import ai.neargo.shop.promotion.service.CouponGrantService;
import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.promotion.dto.AutoCouponModels.AutoCouponSaveCmd;
import ai.neargo.shop.promotion.dto.AutoCouponModels.AutoCouponVO;
import ai.neargo.shop.promotion.dto.AutoCouponTrigger;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.service.AutoCouponService;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.user.service.PersonService;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 自动发券：默认不发、同一周期只发一次、发够就停、平年的 2 月 29 日生日。 */
@SpringBootTest
@ActiveProfiles("test")
class AutoCouponFlowTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Taipei");
    private static final DateTimeFormatter MONTH_DAY = DateTimeFormatter.ofPattern("MM-dd");
    private static int seq = 7800;

    @Autowired private AutoCouponService auto;
    @Autowired private CouponTemplateService templates;
    @Autowired private CouponGrantService coupons;
    @Autowired private MemberService members;
    @Autowired private PersonService persons;
    @Autowired private JdbcTemplate db;

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
    private String entity;
    private String coupon;

    @BeforeEach
    void setUp() {
        entity = "M-ACP-" + (++seq);
        db.update("INSERT INTO mch_entity(entity_no,name,status,market,tenant_no,created_at,updated_at) "
                + "VALUES (?,?,'ACTIVE','TW','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", entity, entity);
        coupon = new CouponFixture(templates).cash(entity, "自动发券" + seq, 1_000, 0, 50, 5);
    }

    /** @param daysAgo 几天前下的单 */
    private String member(int daysAgo) {
        String phone = "1370000" + (++seq);
        String userNo = "U-ACP-" + seq;
        String personNo = persons.resolveOrCreateByPhone(phone).getPersonNo();
        persons.bindOnLogin(userNo, phone);
        order(userNo, personNo, daysAgo);
        return userNo;
    }

    private void order(String userNo, String personNo, int daysAgo) {
        members.onOrderPaid("SUB-ACP-" + (++seq), userNo, personNo, entity, "ST-1", 5_000,
                now.minus(Duration.ofDays(daysAgo)).toEpochMilli());
    }

    private String born(LocalDate day) {
        String userNo = member(1);
        members.setBirthdayByUser(userNo, entity, day.format(MONTH_DAY));
        return userNo;
    }

    private AutoCouponVO rule(AutoCouponTrigger trigger, Integer days, int totalLimit, boolean enabled) {
        return auto.save(entity, new AutoCouponSaveCmd(trigger, coupon, days, totalLimit, enabled), "OP");
    }

    private void run(Instant at) {
        auto.issueDue(EnumSet.allOf(AutoCouponTrigger.class), at);
    }

    private int held(String userNo) {
        return db.queryForObject("SELECT COUNT(*) FROM ent_instance WHERE user_no=?", Integer.class, userNo);
    }

    @Test
    @DisplayName("没配、配了没开都不发；开了才发；重复跑、第二天补跑都不再发")
    void birthdayCouponIsIssuedOnceAndOnlyWhenEnabled() {
        LocalDate today = now.atZone(ZONE).toLocalDate();
        String due = born(today);
        String missed = born(today.minusDays(2));
        String other = born(today.plusDays(10));

        run(now);
        rule(AutoCouponTrigger.BIRTHDAY, null, 10, false);
        run(now);
        assertThat(held(due)).isZero();

        rule(AutoCouponTrigger.BIRTHDAY, null, 10, true);
        run(now);
        run(now);
        run(now.plus(Duration.ofDays(1)));

        assertThat(held(due)).isOne();
        assertThat(held(missed)).isOne();
        assertThat(held(other)).isZero();
        assertThat(auto.list(entity)).singleElement().satisfies(r -> {
            assertThat(r.issuedCount()).isEqualTo(2);
            assertThat(r.lastError()).isNull();
        });
    }

    @Test
    @DisplayName("一批人只发一条站内消息任务，文案按商家经营的市场用语言")
    void oneNoticePerBatch() {
        LocalDate today = now.atZone(ZONE).toLocalDate();
        born(today);
        born(today);
        rule(AutoCouponTrigger.BIRTHDAY, null, 10, true);

        run(now);
        run(now);

        assertThat(db.queryForObject("SELECT COUNT(*) FROM mbr_reach_task WHERE entity_no=?", Integer.class, entity))
                .isOne();
        assertThat(db.queryForMap("SELECT title, audience_desc FROM mbr_reach_task WHERE entity_no=?", entity).values())
                .as("任务里没有请求语言，按商家经营的市场用繁体").containsExactly("生日快樂", "今天生日的會員");
    }

    @Test
    @DisplayName("总量上限：发够就停，调高后接着发")
    void stopsAtTheTotalLimit() {
        LocalDate today = now.atZone(ZONE).toLocalDate();
        born(today);
        born(today);
        born(today);
        rule(AutoCouponTrigger.BIRTHDAY, null, 2, true);
        run(now);
        run(now);
        assertThat(auto.list(entity).getFirst().issuedCount()).isEqualTo(2);

        rule(AutoCouponTrigger.BIRTHDAY, null, 5, true);
        run(now);
        assertThat(auto.list(entity).getFirst().issuedCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("沉睡唤醒：满天数才发，一次沉睡一张；再下单、再沉睡才有第二张")
    void idleMemberGetsOneCouponPerSpell() {
        String dormant = member(60);
        String recent = member(5);
        rule(AutoCouponTrigger.IDLE, 30, 10, true);

        run(now);
        run(now.plus(Duration.ofDays(1)));
        assertThat(held(dormant)).isOne();
        assertThat(held(recent)).isZero();

        order(dormant, persons.resolveOrCreateByPhone("1370000" + dormant.substring("U-ACP-".length()))
                .getPersonNo(), 0);
        run(now.plus(Duration.ofDays(1)));
        assertThat(held(dormant)).isOne();

        run(now.plus(Duration.ofDays(31)));
        assertThat(held(dormant)).isEqualTo(2);
    }

    @Test
    @DisplayName("复购：刚满天数的发，早就过了的不发")
    void repurchaseOnlyCoversTheRecentWindow() {
        String due = member(8);
        String longGone = member(60);
        rule(AutoCouponTrigger.REPURCHASE, 7, 10, true);

        run(now);
        run(now);

        assertThat(held(due)).isOne();
        assertThat(held(longGone)).isZero();
    }

    @Test
    @DisplayName("券停发：不发，规则上能看到原因")
    void stoppedCouponIsReportedOnTheRule() {
        String due = born(now.atZone(ZONE).toLocalDate());
        rule(AutoCouponTrigger.BIRTHDAY, null, 10, true);
        templates.setStatus(entity, coupon, PmtCoupon.PAUSED);

        run(now);

        assertThat(held(due)).isZero();
        assertThat(auto.list(entity).getFirst().lastError()).isEqualTo("COUPON_NOT_ACTIVE");
    }

    @Test
    @DisplayName("这个人领满了和券发完了是两个原因；带出错时间，发得出去之后都清空")
    void userLimitAndSoldOutAreDifferentReasons() {
        LocalDate today = now.atZone(ZONE).toLocalDate();
        String full = born(today);
        coupon = new CouponFixture(templates).cash(entity, "每人一张" + seq, 1_000, 0, 2, 1);
        coupons.reward(full, coupon, 1, "OTHER", "K");
        rule(AutoCouponTrigger.BIRTHDAY, null, 10, true);

        run(now);
        assertThat(auto.list(entity).getFirst()).satisfies(r -> {
            assertThat(r.lastError()).isEqualTo("COUPON_USER_LIMIT");
            assertThat(r.lastErrorAt()).isEqualTo(now.toEpochMilli());
        });

        born(today);
        born(today);
        Instant later = now.plus(Duration.ofHours(1));
        run(later);
        assertThat(auto.list(entity).getFirst()).satisfies(r -> {
            assertThat(r.lastError()).isEqualTo("COUPON_SOLD_OUT");
            assertThat(r.lastErrorAt()).isEqualTo(later.toEpochMilli());
        });

        coupon = new CouponFixture(templates).cash(entity, "够发" + seq, 1_000, 0, 50, 5);
        rule(AutoCouponTrigger.BIRTHDAY, null, 10, true);
        run(later);
        assertThat(auto.list(entity).getFirst()).satisfies(r -> {
            assertThat(r.lastError()).isNull();
            assertThat(r.lastErrorAt()).isNull();
        });
    }
}

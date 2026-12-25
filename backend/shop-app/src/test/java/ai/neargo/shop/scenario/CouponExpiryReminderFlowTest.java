package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.member.service.MemberReachService;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.member.service.ScheduledReachService;
import ai.neargo.shop.promotion.service.CouponExpiryReminderService;
import ai.neargo.shop.promotion.service.CouponGrantService;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.user.service.PersonService;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 券到期前提醒：谁收得到、谁收不到、重跑会不会再发。默认只有「提前 3 天」一档。 */
@SpringBootTest
@ActiveProfiles("test")
class CouponExpiryReminderFlowTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Taipei");
    private static int seq = 7300;

    @Autowired private CouponExpiryReminderService reminders;
    @Autowired private CouponTemplateService templates;
    @Autowired private CouponGrantService grants;
    @Autowired private MemberService members;
    @Autowired private MemberReachService reach;
    @Autowired private ScheduledReachService scheduled;
    @Autowired private PersonService persons;
    @Autowired private JdbcTemplate db;

    private final Instant now = Instant.now();
    private String entity;
    private String coupon;

    @BeforeEach
    void setUp() {
        entity = "M-CER-" + (++seq);
        db.update("INSERT INTO mch_entity(entity_no,name,status,market,tenant_no,created_at,updated_at) "
                + "VALUES (?,?,'ACTIVE','TW','MAIN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", entity, entity);
        coupon = new CouponFixture(templates).cash(entity, "到期提醒券" + seq, 1_000, 0, 50, 5);
    }

    private record Holder(String userNo, String memberNo) { }

    private Holder member() {
        String phone = "135099" + (10_000 + ++seq);
        String userNo = "U-CER-" + seq;
        String personNo = persons.resolveOrCreateByPhone(phone).getPersonNo();
        persons.bindOnLogin(userNo, phone);
        members.onOrderPaid("SUB-CER-" + seq, userNo, personNo, entity, "ST-1", 5_000, System.currentTimeMillis());
        return new Holder(userNo, members.find(entity, personNo).orElseThrow().getMemberNo());
    }

    /** 领一张券，把到期时刻改到第 {@code days} 天的中午 */
    private String holding(String userNo, int days) {
        String no = grants.claim(userNo, coupon, null);
        LocalDate day = now.atZone(ZONE).toLocalDate().plusDays(days);
        db.update("UPDATE ent_instance SET effective_until=? WHERE instance_no=?",
                LocalDateTime.ofInstant(day.atTime(12, 0).atZone(ZONE).toInstant(), ZoneOffset.UTC), no);
        return no;
    }

    private List<String> tasks() {
        return db.queryForList("SELECT task_no FROM mbr_reach_task WHERE entity_no=?", String.class, entity);
    }

    private String outcome(String memberNo) {
        return db.queryForObject("SELECT outcome FROM mbr_reach_log WHERE entity_no=? AND member_no=?", String.class,
                entity, memberNo);
    }

    private Integer remindedDays(String couponNo) {
        return db.queryForObject("SELECT expiry_reminded_days FROM ent_instance WHERE instance_no=?", Integer.class,
                couponNo);
    }

    @Test
    @DisplayName("三天后到期的提醒，四天后的不提醒；一人多张只收一条；非会员不发；进度记在券上")
    void remindsHoldersOfCouponsExpiringWithinTheConfiguredDays() {
        Holder due = member();
        String first = holding(due.userNo(), 3);
        holding(due.userNo(), 3);
        String later = holding(member().userNo(), 4);
        holding("U-CER-STRANGER-" + seq, 3);

        reminders.remind(now);
        scheduled.dispatchDue(100);

        assertThat(tasks()).hasSize(1);
        var sent = reach.task(entity, tasks().getFirst()).orElseThrow();
        assertThat(sent.matched()).isOne();
        assertThat(db.queryForObject("SELECT title FROM mbr_reach_task WHERE entity_no=?", String.class, entity))
                .as("台湾商家用繁体").isEqualTo("票券即將到期");
        assertThat(sent.sent()).isOne();
        assertThat(outcome(due.memberNo())).isEqualTo("SENT");
        assertThat(remindedDays(first)).isEqualTo(3);
        assertThat(remindedDays(later)).isNull();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM ent_instance WHERE entity_no=? "
                + "AND expiry_remind_batch IS NOT NULL", Integer.class, entity)).isZero();
        assertThat(db.queryForObject("SELECT scene FROM mbr_reach_task WHERE entity_no=?", String.class, entity))
                .isEqualTo("COUPON");
        assertThat(db.queryForObject("SELECT body FROM mbr_reach_task WHERE entity_no=?", String.class, entity))
                .contains(now.atZone(ZONE).toLocalDate().plusDays(3).toString());
    }

    @Test
    @DisplayName("漏跑一天：第二天补上，文案写券真正的到期日")
    void missedRoundIsCaughtUp() {
        Holder due = member();
        holding(due.userNo(), 3);

        reminders.remind(now.plusSeconds(86_400));
        scheduled.dispatchDue(100);

        assertThat(outcome(due.memberNo())).isEqualTo("SENT");
        assertThat(db.queryForObject("SELECT body FROM mbr_reach_task WHERE entity_no=?", String.class, entity))
                .contains(now.atZone(ZONE).toLocalDate().plusDays(3).toString());
    }

    @Test
    @DisplayName("占了批次、发送前后断掉：下一轮用同一个批次号接着发，已经发过的不再发")
    void interruptedBatchIsResumedOnce() {
        String coupon = holding(member().userNo(), 3);
        String batch = "EXB-" + seq;
        String interrupt = "UPDATE ent_instance SET expiry_reminded_days=3,expiry_remind_batch=? WHERE instance_no=?";
        db.update(interrupt, batch, coupon);

        reminders.remind(now);
        assertThat(tasks()).hasSize(1);
        assertThat(db.queryForObject("SELECT request_key FROM mbr_reach_task WHERE entity_no=?", String.class, entity))
                .isEqualTo("coupon-expiry:" + batch);

        db.update(interrupt, batch, coupon);
        reminders.remind(now);
        assertThat(tasks()).hasSize(1);
        assertThat(db.queryForObject("SELECT expiry_remind_batch FROM ent_instance WHERE instance_no=?", String.class,
                coupon)).isNull();
    }

    @Test
    @DisplayName("重跑不重复：原样重跑、中途有人用掉券之后重跑、发完之后重跑，都还是那一个任务")
    void rerunNeverRemindsTwice() {
        Holder first = member();
        Holder second = member();
        holding(first.userNo(), 3);
        String used = holding(second.userNo(), 3);

        reminders.remind(now);
        reminders.remind(now);
        assertThat(tasks()).hasSize(1);

        db.update("UPDATE ent_instance SET status='EXHAUSTED',remaining_units=0 WHERE instance_no=?", used);
        reminders.remind(now);
        scheduled.dispatchDue(100);
        reminders.remind(now);
        scheduled.dispatchDue(100);

        assertThat(tasks()).hasSize(1);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM mbr_reach_log WHERE entity_no=? AND member_no=? "
                + "AND outcome='SENT'", Integer.class, entity, first.memberNo())).isOne();
    }

    @Test
    @DisplayName("退订、7 天内收过券类消息的不发，原因照常记下来")
    void optOutAndFrequencyGateStillApply() {
        Holder optedOut = member();
        members.setReachOptOut(entity, optedOut.memberNo(), true);
        holding(optedOut.userNo(), 3);
        Holder recent = member();
        holding(recent.userNo(), 3);
        holding(recent.userNo(), 4);

        reminders.remind(now);
        scheduled.dispatchDue(100);
        assertThat(outcome(optedOut.memberNo())).isEqualTo("OPT_OUT");
        assertThat(outcome(recent.memberNo())).isEqualTo("SENT");

        reminders.remind(now.plusSeconds(86_400));
        scheduled.dispatchDue(100);
        assertThat(tasks()).hasSize(2);
        assertThat(db.queryForList("SELECT outcome FROM mbr_reach_log WHERE entity_no=? AND member_no=? ORDER BY id",
                String.class, entity, recent.memberNo())).containsExactly("SENT", "TOO_SOON");
    }

    @Test
    @DisplayName("已用、已撤的不提醒；次卡和券一样提醒")
    void onlyUsableCouponsAreReminded() {
        String used = holding(member().userNo(), 3);
        String revoked = holding(member().userNo(), 3);
        db.update("UPDATE ent_instance SET status='EXHAUSTED',remaining_units=0 WHERE instance_no=?", used);
        db.update("UPDATE ent_instance SET status='REVOKED' WHERE instance_no=?", revoked);
        reminders.remind(now);
        assertThat(tasks()).isEmpty();
    }

    @Test
    @DisplayName("次卡快到期同样提醒，重复跑只发一次；用完的不提醒")
    void timesCardsAreRemindedToo() {
        String card = holding(member().userNo(), 3);
        String finished = holding(member().userNo(), 3);
        db.update("UPDATE ent_instance SET kind='PAID_CARD' WHERE instance_no IN (?,?)", card, finished);
        db.update("UPDATE ent_instance SET status='EXHAUSTED',remaining_units=0 WHERE instance_no=?", finished);

        reminders.remind(now);
        reminders.remind(now);
        assertThat(tasks()).hasSize(1);
    }
}

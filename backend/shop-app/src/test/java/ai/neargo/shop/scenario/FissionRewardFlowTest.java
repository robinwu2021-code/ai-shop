package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.promotion.entity.PmtInvite;
import ai.neargo.shop.promotion.event.FissionRewardOrderConsumer;
import ai.neargo.shop.promotion.service.CouponTemplateService;
import ai.neargo.shop.promotion.service.FissionInviteService;
import ai.neargo.shop.promotion.service.FissionRewardService;
import ai.neargo.shop.event.SysOutbox;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 邀请奖：好友首单付清满 7 天、期间没有整单退掉才发给双方，只发一次（代码-12）。 */
@SpringBootTest
@ActiveProfiles("test")
class FissionRewardFlowTest {

    private static final Duration SEVEN_DAYS = Duration.ofDays(7);

    @Autowired
    private CouponTemplateService coupons;
    @Autowired
    private FissionInviteService invites;
    @Autowired
    private FissionRewardService rewards;
    @Autowired
    private FissionRewardOrderConsumer consumer;
    private JdbcTemplate mm;

    private String seq;
    private String fissionNo;
    private String couponNo;
    private String inviter;
    private String invitee;
    private boolean ruleSeeded;

    @Autowired
    void memberMarketingData(@Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource data) {
        mm = new JdbcTemplate(data);
    }

    @BeforeEach
    void campaign() {
        seq = String.valueOf(System.nanoTime() % 1_000_000_000L);
        inviter = "UFA" + seq;
        invitee = "UFB" + seq;
        fissionNo = "FS-R-" + seq;
        campaignWithCoupon(200);
        // 没有规则行时新客因子为空，谁都不算新客
        ruleSeeded = mm.queryForObject("SELECT COUNT(*) FROM mkt_attribution_rule WHERE rule_key = 'MAIN'",
                Integer.class) == 0;
        if (ruleSeeded) {
            mm.update("INSERT INTO mkt_attribution_rule (rule_key, new_user_factors, tenant_no, created_at, updated_at) "
                    + "VALUES ('MAIN', 'PHONE', 'MAIN', NOW(), NOW())");
        }
    }

    private void campaignWithCoupon(int total) {
        couponNo = new CouponFixture(coupons).cash(CouponFixture.PLATFORM, "邀请奖", 500L, 0L, total, 5);
        mm.update("INSERT INTO pmt_activity (activity_no, entity_no, owner, name, trigger_type, benefit_type, "
                + "benefit_ref, schedule_type, status, inviter_reward_count, invitee_reward_count, tenant_no, "
                + "created_at, updated_at, deleted) VALUES (?, 'PLATFORM', 'PLATFORM', '邀请奖', 'FISSION', 'COUPON', "
                + "?, 'ALWAYS_ON', 'RUNNING', 2, 1, 'MAIN', NOW(), NOW(), 0)", fissionNo, couponNo);
    }

    @AfterEach
    void cleanUp() {
        mm.update("DELETE FROM pmt_invite WHERE activity_no = ?", fissionNo);
        mm.update("DELETE FROM pmt_activity WHERE activity_no = ?", fissionNo);
        coupons.setStatus(CouponFixture.PLATFORM, couponNo, "ENDED");
        if (ruleSeeded) {
            mm.update("DELETE FROM mkt_attribution_rule WHERE rule_key = 'MAIN'");
        }
    }

    @Test
    @DisplayName("★★★ 登记时只记关系不发奖；首单付清满 7 天双方各得，重复跑不再发")
    void grantsOnceAfterSevenDays() {
        register();
        rewards.grantDue(200);
        assertHeld(0, 0);

        paid("SO-1", ago(SEVEN_DAYS.plusMinutes(1)));
        rewards.grantDue(200);
        assertHeld(2, 1);
        assertThat(invite().get("status")).isEqualTo(PmtInvite.REWARDED);

        rewards.grantDue(200);
        assertHeld(2, 1);
    }

    @Test
    @DisplayName("★★★ 券已发出而状态没写成：再跑一次靠同一个键认出来，不重发")
    void crashBetweenGrantAndStatusDoesNotGrantTwice() {
        register();
        paid("SO-1", ago(SEVEN_DAYS.plusMinutes(1)));
        rewards.grantDue(200);
        mm.update("UPDATE pmt_invite SET status = ? WHERE activity_no = ?", PmtInvite.QUALIFIED, fissionNo);

        rewards.grantDue(200);
        assertHeld(2, 1);
        assertThat(invite().get("status")).isEqualTo(PmtInvite.REWARDED);
    }

    @Test
    @DisplayName("★★★ 差一点满 7 天不发")
    void notBeforeSevenDays() {
        register();
        paid("SO-1", ago(SEVEN_DAYS.minusMinutes(5)));
        rewards.grantDue(200);
        assertHeld(0, 0);
        assertThat(invite().get("status")).isEqualTo(PmtInvite.QUALIFIED);
    }

    @Test
    @DisplayName("★★★ 期间首单整单退掉不发，后面的单也不顶上；部分退款不影响")
    void fullRefundWithinPeriodCancels() {
        register();
        long paidAt = ago(Duration.ofDays(3));
        paid("SO-1", paidAt);
        refunded("SO-1", paidAt, false);
        assertThat(invite().get("status")).isEqualTo(PmtInvite.QUALIFIED);

        refunded("SO-1", paidAt, true);
        paid("SO-2", ago(Duration.ofDays(2)));
        paid("SO-1", paidAt);
        assertThat(invite().get("status")).isEqualTo(PmtInvite.INVALID);
        assertThat(invite().get("invalid_reason")).isEqualTo(PmtInvite.FIRST_ORDER_REFUNDED);

        mm.update("UPDATE pmt_invite SET first_paid_at = ? WHERE activity_no = ?", "2020-01-01 00:00:00", fissionNo);
        rewards.grantDue(200);
        assertHeld(0, 0);
    }

    @Test
    @DisplayName("★★ 退款先于付清到达，结论一样；满 7 天之后才退的照发")
    void refundOrderAndLateRefund() {
        register();
        refunded("SO-1", ago(Duration.ofDays(1)), true);
        assertThat(invite().get("status")).isEqualTo(PmtInvite.INVALID);

        mm.update("DELETE FROM pmt_invite WHERE activity_no = ?", fissionNo);
        register();
        refunded("SO-1", ago(SEVEN_DAYS.plusHours(1)), true);
        rewards.grantDue(200);
        assertHeld(2, 1);
    }

    @Test
    @DisplayName("★★ 付清事件乱序到达：首单始终是付清最早的那张")
    void earliestPaidOrderWins() {
        register();
        paid("SO-2", ago(Duration.ofDays(1)));
        paid("SO-1", ago(SEVEN_DAYS.plusHours(1)));
        assertThat(invite().get("first_paid_order_no")).isEqualTo("SO-1");
        rewards.grantDue(200);
        assertHeld(2, 1);
    }

    @Test
    @DisplayName("★★★ 改动前登记的旧数据不再发：发过的、没发成的都不碰")
    void legacyRowsAreNeverGranted() {
        mm.update("INSERT INTO pmt_invite (activity_no, inviter_user_no, invitee_user_no, status, is_new_user) "
                + "VALUES (?, ?, ?, ?, 1)", fissionNo, inviter, invitee, PmtInvite.INVITED);
        paid("SO-1", ago(SEVEN_DAYS.plusHours(1)));
        rewards.grantDue(200);
        assertHeld(0, 0);
        assertThat(invite().get("first_paid_order_no")).isNull();
    }

    @Test
    @DisplayName("★★★ 发不出时记下原因，券补足后重试；已得的一方不重复得")
    void failureIsVisibleAndRetried() {
        mm.update("DELETE FROM pmt_activity WHERE activity_no = ?", fissionNo);
        coupons.setStatus(CouponFixture.PLATFORM, couponNo, "ENDED");
        campaignWithCoupon(2);   // 只够邀请人的两张
        register();
        paid("SO-1", ago(SEVEN_DAYS.plusHours(1)));

        rewards.grantDue(200);
        assertHeld(2, 0);
        assertThat(invite().get("reward_error")).isEqualTo("COUPON_SOLD_OUT");
        assertThat(invite().get("reward_retry_at")).isNotNull();

        mm.update("UPDATE pmt_quota SET quota_limit = 100 WHERE target_no = ? AND quota_dimension = 'TOTAL'", couponNo);
        mm.update("UPDATE pmt_invite SET reward_retry_at = '2020-01-01 00:00:00' WHERE activity_no = ?", fissionNo);
        rewards.grantDue(200);
        assertHeld(2, 1);
        assertThat(invite().get("status")).isEqualTo(PmtInvite.REWARDED);
        assertThat(invite().get("reward_error")).isNull();
    }

    private void register() {
        invites.record(fissionNo, inviter, invitee, null, null);
    }

    private void paid(String orderNo, long paidAt) {
        consume("STORE_ORDER_PAID", "{\"storeOrderNo\":\"" + orderNo + seq + "\",\"userNo\":\"" + invitee
                + "\",\"paidAt\":" + paidAt + "}");
    }

    private void refunded(String orderNo, long paidAt, boolean full) {
        consume("STORE_ORDER_REFUNDED", "{\"storeOrderNo\":\"" + orderNo + seq + "\",\"userNo\":\"" + invitee
                + "\",\"paidAt\":" + paidAt + ",\"full\":" + full + "}");
    }

    private void consume(String type, String payload) {
        SysOutbox event = new SysOutbox();
        event.setEventType(type);
        event.setPayload(payload);
        consumer.consume(event);
    }

    private static long ago(Duration d) {
        return Instant.now().minus(d).toEpochMilli();
    }

    private Map<String, Object> invite() {
        Map<String, Object> row = mm.queryForMap("SELECT status, invalid_reason, first_paid_order_no, reward_error, "
                + "reward_retry_at FROM pmt_invite WHERE activity_no = ?", fissionNo);
        Object order = row.get("first_paid_order_no");
        if (order != null) {
            row.put("first_paid_order_no", order.toString().replace(seq, ""));
        }
        return row;
    }

    private void assertHeld(int byInviter, int byInvitee) {
        assertThat(held(inviter)).as("邀请人的券").isEqualTo(byInviter);
        assertThat(held(invitee)).as("好友的券").isEqualTo(byInvitee);
    }

    private int held(String userNo) {
        return mm.queryForObject("SELECT COUNT(*) FROM ent_instance WHERE user_no = ?", Integer.class, userNo);
    }
}

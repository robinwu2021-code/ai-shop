package ai.neargo.shop.scenario;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.promotion.entity.PmtApply;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ApplyMapper;
import ai.neargo.shop.promotion.service.impl.ActivityOrderQuota;
import ai.neargo.shop.promotion.service.impl.ActivityOrderQuota.Request;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Order-side activity capacity lives in the member-marketing library and is accounted through a reservation
 * ledger keyed by sub-order and activity, so it stays idempotent when it cannot share the order transaction.
 */
@SpringBootTest(properties = {"shop.promotion.activity.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:activity-order-quota;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.inventory.datasource.url=jdbc:h2:mem:activity-order-quota-inv;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
class ActivityOrderQuotaTest {
    private static final String TENANT = "MAIN";
    @Autowired ActivityOrderQuota quota;
    @Autowired ApplyMapper applies;
    @Autowired JdbcTemplate jdbc;

    private String id() { return UUID.randomUUID().toString().replace("-", "").substring(0, 24); }

    private String activity(Long quotaLimit, Long budgetLimit, int perUser) {
        String activity = "A" + id();
        jdbc.update("INSERT INTO pmt_quota (tenant_no,quota_no,target_type,target_no,activity_no,quota_dimension,user_no,currency,"
                + "quota_limit,quota_held,quota_used,budget_limit_minor,budget_held_minor,budget_used_minor,per_user_limit,"
                + "deleted,version,created_at,updated_at,created_by,updated_by) VALUES (?,?,'ACTIVITY',?,?,'TOTAL','','CNY',?,0,0,?,0,0,?,0,0,"
                + "CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'T','T')", TENANT, "Q" + id(), activity, activity, quotaLimit, budgetLimit, perUser);
        return activity;
    }

    private Request request(String activity, String user, String order, long amount) {
        return new Request(TENANT, activity, "V1", user, order, "S" + order, "E1", "ST1", "CNY", amount);
    }

    private long[] total(String activity) {
        var row = jdbc.queryForMap("SELECT quota_used,quota_held,budget_used_minor,budget_held_minor FROM pmt_quota "
                + "WHERE target_no=? AND quota_dimension='TOTAL'", activity);
        return new long[] {((Number) row.get("quota_used")).longValue(), ((Number) row.get("quota_held")).longValue(),
                ((Number) row.get("budget_used_minor")).longValue(), ((Number) row.get("budget_held_minor")).longValue()};
    }

    private long personal(String activity, String user) {
        return jdbc.queryForObject("SELECT quota_used FROM pmt_quota WHERE target_no=? AND quota_dimension='PER_USER' "
                + "AND user_no=?", Long.class, activity, user);
    }

    private String status(Request r) {
        return jdbc.queryForObject("SELECT status FROM pmt_reservation WHERE reservation_type=? AND source_key=?",
                String.class, ActivityOrderQuota.TYPE, ActivityOrderQuota.sourceKey(r));
    }

    @Test void reserveCountsOnceAndReplaysTheSameSubOrder() {
        String activity = activity(10L, 1000L, 5);
        var r = request(activity, "U1", "O1", 100);
        quota.reserve(r);
        quota.reserve(r);
        assertThat(total(activity)).containsExactly(1, 0, 100, 0);
        assertThat(personal(activity, "U1")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pmt_reservation WHERE reservation_type=? AND activity_no=?",
                Integer.class, ActivityOrderQuota.TYPE, activity)).isEqualTo(1);
    }

    @Test void overBudgetAndPersonalLimitAreRejectedWithoutTouchingCounters() {
        String activity = activity(10L, 150L, 1);
        quota.reserve(request(activity, "U1", "O1", 100));
        assertThatThrownBy(() -> quota.reserve(request(activity, "U2", "O2", 100))).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> quota.reserve(request(activity, "U1", "O3", 10))).isInstanceOf(BizException.class);
        assertThat(total(activity)).containsExactly(1, 0, 100, 0);
    }

    @Test void reverseReturnsCapacityOnceAndAReleasedSubOrderCannotBeReservedAgain() {
        String activity = activity(10L, 1000L, 5);
        var r = request(activity, "U1", "O1", 100);
        quota.reserve(r);
        quota.reverseApplied(r);
        quota.reverseApplied(r);
        assertThat(total(activity)).containsExactly(0, 0, 0, 0);
        assertThat(personal(activity, "U1")).isZero();
        assertThat(status(r)).isEqualTo("RELEASED");
        assertThatThrownBy(() -> quota.reserve(r)).isInstanceOf(BizException.class);
    }

    @Test void reverseWithoutLedgerRowFallsBackForAppliesCommittedBeforeTheLedger() {
        String activity = activity(10L, 1000L, 5);
        jdbc.update("UPDATE pmt_quota SET quota_used=1,budget_used_minor=100 WHERE target_no=? AND quota_dimension='TOTAL'", activity);
        jdbc.update("INSERT INTO pmt_quota (tenant_no,quota_no,target_type,target_no,activity_no,quota_dimension,user_no,quota_held,"
                + "quota_used,deleted,version,created_at,updated_at,created_by,updated_by) VALUES (?,?,'ACTIVITY',?,?,'PER_USER','U1',0,1,0,0,"
                + "CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'T','T')", TENANT, "Q" + id(), activity, activity);
        quota.reverseApplied(request(activity, "U1", "O1", 100));
        assertThat(total(activity)).containsExactly(0, 0, 0, 0);
        assertThat(personal(activity, "U1")).isZero();
    }

    @Test void recoveryConfirmsReservationsThatHaveAnApplyAndReleasesTheOnesThatDoNot() {
        String activity = activity(10L, 1000L, 5);
        var kept = request(activity, "U1", "O1", 100);
        var lost = request(activity, "U2", "O2", 100);
        quota.reserve(kept);
        quota.reserve(lost);
        applies.insert(apply(kept));
        jdbc.update("UPDATE pmt_reservation SET status='RESERVED',deadline='2000-01-01 00:00:00' "
                + "WHERE reservation_type=? AND activity_no=?", ActivityOrderQuota.TYPE, activity);
        assertThat(quota.recoverPending(100)).isEqualTo(2);
        assertThat(status(kept)).isEqualTo("COMMITTED");
        assertThat(status(lost)).isEqualTo("RELEASED");
        assertThat(total(activity)).containsExactly(1, 0, 100, 0);
        assertThat(personal(activity, "U2")).isZero();
    }

    private PmtApply apply(Request r) {
        var row = new PmtApply();
        row.setTenantNo(r.tenantNo()); row.setApplyNo("AP" + id()); row.setPromoType(PmtApply.ACTIVITY);
        row.setPromoNo(r.activityNo()); row.setOrderNo(r.orderNo()); row.setSubOrderNo(r.subOrderNo());
        row.setActivityVersionNo(r.versionNo()); row.setUserNo(r.userNo()); row.setEntityNo(r.entityNo());
        row.setStoreNo(r.storeNo()); row.setAmountMinor(r.amountMinor()); row.setRedeemMode(PmtCoupon.REDEEM_ORDER);
        row.setFunder(PmtCoupon.BY_MERCHANT); row.setAppliedAt(System.currentTimeMillis());
        return row;
    }
}

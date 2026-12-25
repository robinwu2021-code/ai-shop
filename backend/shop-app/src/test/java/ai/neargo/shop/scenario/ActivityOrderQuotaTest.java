package ai.neargo.shop.scenario;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.service.OrderActivityService;
import ai.neargo.shop.promotion.service.impl.ActivityOrderQuota;
import ai.neargo.shop.promotion.service.impl.ActivityOrderQuota.Counter;
import ai.neargo.shop.promotion.service.impl.ActivityOrderQuota.Request;
import java.util.List;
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
    @Autowired OrderActivityService activities;
    @Autowired JdbcTemplate jdbc;

    private final String run = id();

    /** 用例共用一个库，单号要各不相同 */
    private String order(String no) { return no + run; }

    private String id() { return UUID.randomUUID().toString().replace("-", "").substring(0, 24); }

    private String activity(Long quotaLimit, Long budgetLimit, int perUser) {
        String activity = "A" + id();
        jdbc.update("INSERT INTO pmt_quota (tenant_no,quota_no,target_type,target_no,activity_no,quota_dimension,user_no,currency,"
                + "quota_limit,quota_held,quota_used,budget_limit_amount,budget_held_amount,budget_used_amount,per_user_limit,"
                + "deleted,version,created_at,updated_at,created_by,updated_by) VALUES (?,?,'ACTIVITY',?,?,'TOTAL','','CNY',?,0,0,?,0,0,?,0,0,"
                + "CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'T','T')", TENANT, "Q" + id(), activity, activity, quotaLimit, budgetLimit, perUser);
        return activity;
    }

    private Request request(String activity, String user, String order, long amount) {
        return new Request(Counter.PUBLISHED, TENANT, activity, "V1", "满减", null, user, order, "S" + order, "E1", "ST1", "CNY", 1,
                amount, 0L, amount, PmtCoupon.REDEEM_ORDER, null, true);
    }

    private long[] total(String activity) {
        var row = jdbc.queryForMap("SELECT quota_used,quota_held,budget_used_amount,budget_held_amount FROM pmt_quota "
                + "WHERE target_no=? AND quota_dimension='TOTAL'", activity);
        return new long[] {((Number) row.get("quota_used")).longValue(), ((Number) row.get("quota_held")).longValue(),
                ((Number) row.get("budget_used_amount")).longValue(), ((Number) row.get("budget_held_amount")).longValue()};
    }

    private long personal(String activity, String user) {
        return jdbc.queryForObject("SELECT quota_used FROM pmt_quota WHERE target_no=? AND quota_dimension='PER_USER' "
                + "AND user_no=?", Long.class, activity, user);
    }

    private String status(Request r) {
        return jdbc.queryForObject("SELECT status FROM pmt_reservation WHERE reservation_type=? AND source_key=?",
                String.class, ActivityOrderQuota.TYPE, r.sourceKey());
    }

    @Test void reserveCountsOnceAndReplaysTheSameSubOrder() {
        String activity = activity(10L, 1000L, 5);
        var r = request(activity, "U1", order("O1"), 100);
        quota.reserve(r);
        quota.reserve(r);
        assertThat(total(activity)).containsExactly(1, 0, 100, 0);
        assertThat(personal(activity, "U1")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pmt_reservation WHERE reservation_type=? AND activity_no=?",
                Integer.class, ActivityOrderQuota.TYPE, activity)).isEqualTo(1);
        assertThat(records(activity)).containsExactly("USE COMMITTED");
    }

    @Test void overBudgetAndPersonalLimitAreRejectedWithoutTouchingCounters() {
        String activity = activity(10L, 150L, 1);
        quota.reserve(request(activity, "U1", order("O1"), 100));
        assertThatThrownBy(() -> quota.reserve(request(activity, "U2", order("O2"), 100))).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> quota.reserve(request(activity, "U1", order("O3"), 10))).isInstanceOf(BizException.class);
        assertThat(total(activity)).containsExactly(1, 0, 100, 0);
    }

    @Test void reverseReturnsCapacityOnceAndAReleasedSubOrderCannotBeReservedAgain() {
        String activity = activity(10L, 1000L, 5);
        var r = request(activity, "U1", order("O1"), 100);
        quota.reserve(r);
        String operation = quota.ofOrder(order("O1")).getFirst().getOperationNo();
        quota.reverse(TENANT, operation);
        quota.reverse(TENANT, operation);
        assertThat(records(activity)).containsExactly("USE REVERTED", "REVERSAL COMMITTED");
        assertThat(total(activity)).containsExactly(0, 0, 0, 0);
        assertThat(personal(activity, "U1")).isZero();
        assertThat(status(r)).isEqualTo("RELEASED");
        assertThatThrownBy(() -> quota.reserve(r)).isInstanceOf(BizException.class);
    }

    @Test void returningOneStoreOrderLeavesTheOthersPaidTogether() {
        String activity = activity(10L, 1000L, 5);
        String paid = order("O1");
        for (String store : List.of("SO-A", "SO-B")) {
            quota.reserve(new Request(Counter.PUBLISHED, TENANT, activity, "V1", "满减", null, "U1", paid, paid + store, "E1",
                    store, "CNY", 1, 100, 0L, 100, PmtCoupon.REDEEM_ORDER, null, true));
        }
        activities.releaseStoreOrder(paid, paid + "SO-A");
        activities.releaseStoreOrder(paid, paid + "SO-A");
        assertThat(total(activity)).containsExactly(1, 0, 100, 0);
        assertThat(personal(activity, "U1")).isEqualTo(1);
        activities.release(paid);
        activities.release(paid);
        assertThat(total(activity)).containsExactly(0, 0, 0, 0);
    }

    @Test void recoveryConfirmsPlacedOrdersAndForgetsTheOnesThatWereNever() {
        String activity = activity(10L, 1000L, 5);
        var kept = request(activity, "U1", order("O1"), 100);
        var lost = request(activity, "U2", order("O2"), 100);
        quota.reserve(kept);
        quota.reserve(lost);
        jdbc.update("INSERT INTO ord_store_order(store_order_no,pay_group_no,user_no,entity_no,store_no,status,fulfillment,"
                + "goods_amount,discount_amount,pay_amount,created_at,updated_at) VALUES (?,?,'U1','E1','ST1','WAIT_PAY',"
                + "'STORE_PICKUP',1000,100,900,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", kept.subOrderNo(), kept.orderNo());
        jdbc.update("UPDATE pmt_reservation SET status='RESERVED',deadline='2000-01-01 00:00:00' "
                + "WHERE reservation_type=? AND activity_no=?", ActivityOrderQuota.TYPE, activity);
        assertThat(quota.recoverPending(100)).isEqualTo(2);
        assertThat(status(kept)).isEqualTo("COMMITTED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pmt_reservation WHERE reservation_type=? AND source_key=?",
                Integer.class, ActivityOrderQuota.TYPE, lost.sourceKey())).isZero();
        assertThat(total(activity)).containsExactly(1, 0, 100, 0);
        assertThat(personal(activity, "U2")).isZero();
        assertThat(records(activity)).containsExactly("USE COMMITTED");
    }

    private List<String> records(String activity) {
        return jdbc.queryForList("SELECT CONCAT(usage_type,' ',status) FROM ent_usage WHERE activity_no=? ORDER BY id",
                String.class, activity);
    }
}

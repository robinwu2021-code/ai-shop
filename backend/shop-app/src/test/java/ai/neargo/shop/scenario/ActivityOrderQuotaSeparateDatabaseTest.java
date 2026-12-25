package ai.neargo.shop.scenario;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.promotion.service.impl.ActivityOrderQuota;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.service.impl.ActivityOrderQuota.Counter;
import ai.neargo.shop.promotion.service.impl.ActivityOrderQuota.Request;
import ai.neargo.shop.spi.marketing.ActivityOrderFactsPort;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;

/**
 * The member-marketing library on its own datasource cannot share the order transaction: capacity taken for an order
 * that then rolls back must be given back, and one that commits must be confirmed (TDD-会员营销库收敛 P6-Q).
 */
@SpringBootTest(properties = {"shop.promotion.activity.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:order-quota-main;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.inventory.datasource.url=jdbc:h2:mem:order-quota-inv;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.modules.member-marketing.datasource=rights",
        "shop.datasources.rights.url=jdbc:h2:mem:order-quota-rights;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.datasources.rights.username=sa", "shop.datasources.rights.password="})
@ActiveProfiles("test")
class ActivityOrderQuotaSeparateDatabaseTest {
    private static final String TENANT = "MAIN";
    @Autowired ActivityOrderQuota quota;
    @MockitoSpyBean ActivityOrderFactsPort orders;
    @Autowired @Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource memberData;
    @Autowired @Qualifier("transactionManager") PlatformTransactionManager mainTx;
    private JdbcTemplate rights;

    @BeforeEach void ledgerTables() throws Exception {
        rights = new JdbcTemplate(memberData);
        MemberMarketingTestTables.create(rights, "pmt_quota", "pmt_reservation", "ent_usage", "pmt_activity", "pmt_enrollment");
    }

    private String id() { return UUID.randomUUID().toString().replace("-", "").substring(0, 24); }

    private String activity() {
        String activity = "A" + id();
        rights.update("INSERT INTO pmt_quota (tenant_no,quota_no,target_type,target_no,activity_no,quota_dimension,user_no,currency,"
                + "quota_limit,quota_held,quota_used,budget_limit_amount,budget_held_amount,budget_used_amount,per_user_limit,"
                + "deleted,version,created_at,updated_at,created_by,updated_by) VALUES (?,?,'ACTIVITY',?,?,'TOTAL','','CNY',10,0,0,"
                + "1000,0,0,5,0,0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'T','T')", TENANT, "Q" + id(), activity, activity);
        return activity;
    }

    private long used(String activity) {
        return rights.queryForObject("SELECT quota_used FROM pmt_quota WHERE target_no=? AND quota_dimension='TOTAL'", Long.class, activity);
    }

    private String status(Request r) {
        return rights.queryForObject("SELECT status FROM pmt_reservation WHERE reservation_type=? AND source_key=?",
                String.class, ActivityOrderQuota.TYPE, r.sourceKey());
    }

    private int ledgers(Request r) {
        return rights.queryForObject("SELECT COUNT(*) FROM pmt_reservation WHERE reservation_type=? AND source_key=?",
                Integer.class, ActivityOrderQuota.TYPE, r.sourceKey());
    }

    private Request request(String activity, String order) {
        return new Request(Counter.PUBLISHED, TENANT, activity, "V1", "满减", null, "U1", order, "S" + order, "E1", "ST1", "CNY", 1,
                100L, 0L, 100L, PmtCoupon.REDEEM_ORDER, null, true);
    }

    @Test void capacityIsInASeparateTransactionFromTheOrder() {
        assertThat(quota.sharesOrderTransaction()).isFalse();
    }

    @Test void rolledBackOrderGivesTheCapacityBack() {
        String activity = activity();
        var r = request(activity, "O1");
        assertThatThrownBy(() -> new TransactionTemplate(mainTx).executeWithoutResult(s -> {
            quota.reserve(r);
            assertThat(used(activity)).isEqualTo(1);
            throw new IllegalStateException("order failed after capacity was taken");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(used(activity)).isZero();
        assertThat(ledgers(r)).isZero();
        assertThat(usages(activity)).isZero();
    }

    /** 行业先付单重试沿用同一个订单号：占到名额后建单失败的，再下一次照样占得到；成了再取消，这张单就不能再占 */
    @Test void sameOrderTakesTheCapacityAgainAfterAFailureButNotAfterACancellation() {
        String activity = activity();
        var r = request(activity, "R" + activity);
        for (int attempt = 0; attempt < 2; attempt++) {
            assertThatThrownBy(() -> new TransactionTemplate(mainTx).executeWithoutResult(s -> {
                quota.reserve(r);
                throw new IllegalStateException("order failed after capacity was taken");
            })).isInstanceOf(IllegalStateException.class);
        }
        new TransactionTemplate(mainTx).executeWithoutResult(s -> quota.reserve(r));
        assertThat(used(activity)).isEqualTo(1);
        assertThat(status(r)).isEqualTo("COMMITTED");
        assertThat(usages(activity)).isEqualTo(1);

        quota.reverse(TENANT, rights.queryForObject("SELECT reservation_no FROM pmt_reservation WHERE source_key=?",
                String.class, r.sourceKey()));
        assertThat(used(activity)).isZero();
        assertThat(status(r)).isEqualTo("RELEASED");
        assertThatThrownBy(() -> new TransactionTemplate(mainTx).executeWithoutResult(s -> quota.reserve(r)))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE));
        assertThat(used(activity)).isZero();
    }

    /** 前一次已经回滚、还没收尾，同一单的重试就进来了：名额归重试那一次，前一次的收尾不能退掉它 */
    @Test void aRetryArrivingBeforeTheFailedAttemptIsCleanedUpKeepsTheCapacity() {
        String activity = activity();
        var r = request(activity, "C" + activity);
        failThen(r, () -> new TransactionTemplate(mainTx).executeWithoutResult(s -> quota.reserve(r)));
        assertThat(used(activity)).isEqualTo(1);
        assertThat(status(r)).isEqualTo("COMMITTED");
        assertThat(usages(activity)).isEqualTo(1);
    }

    /** 接手的那一次也失败了：照样退干净 */
    @Test void aRetryThatAlsoFailsLeavesNothing() {
        String activity = activity();
        var r = request(activity, "D" + activity);
        failThen(r, () -> fails(r));
        assertThat(used(activity)).isZero();
        assertThat(ledgers(r)).isZero();
        assertThat(usages(activity)).isZero();
    }

    /** 前一次其实成了、只是还没收尾：接手的失败也不能退掉它 */
    @Test void aFailedRetryKeepsWhatAPlacedOrderUses() {
        String activity = activity();
        var r = request(activity, "F" + activity);
        doReturn(true).when(orders).placed(TENANT, r.orderNo());
        failThen(r, () -> fails(r));
        assertThat(used(activity)).isEqualTo(1);
        assertThat(status(r)).isEqualTo("COMMITTED");
    }

    /** 外层回滚了，订单其实已经写成（交易库提交了，回应丢了）：名额算用掉，不能放回去 */
    @Test void aRollbackKeepsWhatAnOrderAlreadyPlacedUses() {
        String activity = activity();
        var r = request(activity, "G" + activity);
        doReturn(true).when(orders).placed(TENANT, r.orderNo());
        fails(r);
        assertThat(used(activity)).isEqualTo(1);
        assertThat(status(r)).isEqualTo("COMMITTED");
        assertThat(usages(activity)).isEqualTo(1);
    }

    /** 占到名额后建单回滚；在它收尾之前（订单事务已经结束）做 {@code meanwhile} */
    private void failThen(Request r, Runnable meanwhile) {
        assertThatThrownBy(() -> new TransactionTemplate(mainTx).executeWithoutResult(s -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) {
                    CompletableFuture.runAsync(meanwhile).join();
                }
            });
            quota.reserve(r);
            throw new IllegalStateException("order failed after capacity was taken");
        })).isInstanceOf(IllegalStateException.class);
    }

    private void fails(Request r) {
        assertThatThrownBy(() -> new TransactionTemplate(mainTx).executeWithoutResult(s -> {
            quota.reserve(r);
            throw new IllegalStateException("retry failed too");
        })).isInstanceOf(IllegalStateException.class);
    }

    @Test void committedOrderKeepsAndConfirmsTheCapacity() {
        String activity = activity();
        var r = request(activity, "O2");
        new TransactionTemplate(mainTx).executeWithoutResult(s -> quota.reserve(r));
        assertThat(used(activity)).isEqualTo(1);
        assertThat(status(r)).isEqualTo("COMMITTED");
        assertThat(usages(activity)).isEqualTo(1);
    }

    /** 正式库的额度表没有唯一约束：每次参与都多一行从零计数，每人限额就形同虚设 */
    @Test void repeatedUseKeepsOneCounterPerPersonAndStopsAtTheLimit() {
        String activity = activity();
        for (int n = 0; n < 5; n++) {
            var r = request(activity, "L" + n + activity);
            new TransactionTemplate(mainTx).executeWithoutResult(s -> quota.reserve(r));
        }
        assertThat(rights.queryForObject("SELECT COUNT(*) FROM pmt_quota WHERE target_no=? AND quota_dimension='PER_USER'",
                Integer.class, activity)).isEqualTo(1);
        var sixth = request(activity, "L6" + activity);
        try {
            new TransactionTemplate(mainTx).executeWithoutResult(s -> quota.reserve(sixth));
        } catch (RuntimeException refused) {
            // 拒绝的方式由调用方决定，这里只看名额没有多扣
        }
        assertThat(used(activity)).isEqualTo(5);
    }

    /** 商家旧模型活动的名额直接记在活动上：同样要随订单退回，回滚的单也不能把活动停掉 */
    @Test void merchantActivityFollowsTheOrderToo() {
        String activity = "A" + id();
        rights.update("INSERT INTO pmt_activity(activity_no,entity_no,name,trigger_type,benefit_type,status,quota,quota_used,"
                + "budget_used_amount,created_at,updated_at) VALUES(?,'E1','立减','NONE','CUT','RUNNING',1,0,0,"
                + "CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", activity);
        assertThatThrownBy(() -> new TransactionTemplate(mainTx).executeWithoutResult(s -> {
            quota.reserve(merchant(activity, "O3"));
            throw new IllegalStateException("order failed after capacity was taken");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(state(activity)).isEqualTo("RUNNING 0 0");
        assertThat(usages(activity)).isZero();

        new TransactionTemplate(mainTx).executeWithoutResult(s -> quota.reserve(merchant(activity, "O4")));
        assertThat(state(activity)).isEqualTo("ENDED 1 100");
        assertThat(usages(activity)).isEqualTo(1);
    }

    private Request merchant(String activity, String order) {
        return new Request(Counter.MERCHANT, TENANT, activity, null, "立减", null, "U1", order, null, "E1", null, "CNY", 1,
                100L, 0L, 100L, PmtCoupon.REDEEM_ORDER, null, false);
    }

    private String state(String activity) {
        return rights.queryForObject("SELECT status,quota_used,budget_used_amount FROM pmt_activity"
                + " WHERE activity_no=?",
                (rs, n) -> rs.getString(1) + " " + rs.getLong(2) + " " + rs.getLong(3), activity);
    }

    private long usages(String activity) {
        return rights.queryForObject("SELECT COUNT(*) FROM ent_usage WHERE activity_no=?", Long.class, activity);
    }
}

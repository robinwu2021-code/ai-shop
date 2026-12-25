package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition.Benefit;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition.Rule;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition.Schedule;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition.Trigger;
import ai.neargo.shop.promotion.dto.UnifiedActivityDefinition;
import ai.neargo.shop.promotion.service.impl.ActivityVersionServiceImpl.PublishedSnapshot;
import ai.neargo.shop.spi.entitlement.EntitlementDefinition.RedemptionScope;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Cart;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Line;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Pick;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** 行业先付单占用已发布活动的名额：真的活动服务与名额账（零售-先付单用活动券与整单折扣 §7） */
@SpringBootTest(properties = "shop.promotion.activity.enabled=true")
@ActiveProfiles("test")
class PrepaidActivitySlotTest {

    private static final long DISHES = 20_000;
    private static final long SERVICE_CHARGE = 2_000;

    @Autowired private OrderBenefitPort benefits;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper json;
    @Autowired @Qualifier("transactionManager") private PlatformTransactionManager manager;

    private final String run = UUID.randomUUID().toString().replace("-", "").substring(0, 16);

    @Test
    @DisplayName("★★★ 两张先付单抢最后一个名额：一张成功，另一张整单回滚；取消后名额加回，重复放回不多加")
    void onlyOneOrderGetsTheLastSlot() throws Exception {
        String activity = activity(1, DISHES);
        var barrier = new CyclicBarrier(2);
        var results = new ArrayList<Object>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var futures = new ArrayList<Future<Object>>();
            for (String no : List.of("A" + run, "B" + run)) {
                futures.add(pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    try {
                        place(no, activity);
                        return no;
                    } catch (BizException refused) {
                        return refused.errorCode();
                    }
                }));
            }
            for (var future : futures) results.add(future.get(60, TimeUnit.SECONDS));
        }

        assertThat(results).containsOnlyOnce(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
        String won = results.stream().filter(String.class::isInstance).map(String.class::cast).findFirst().orElseThrow();
        assertThat(jdbc.queryForList("SELECT store_order_no FROM ord_store_order WHERE store_order_no IN (?,?)",
                String.class, "A" + run, "B" + run)).containsExactly(won);
        assertThat(used(activity)).isEqualTo(1);

        jdbc.update("UPDATE ord_store_order SET status='CANCELLED' WHERE store_order_no=?", won);
        benefits.releaseActivities(won);
        benefits.releaseActivities(won);
        assertThat(used(activity)).isZero();
        place("C" + run, activity);
        assertThat(used(activity)).isEqualTo(1);
    }

    @Test
    @DisplayName("★★★ 门槛只看菜钱：服务费不能把不够门槛的单凑够")
    void theServiceChargeDoesNotReachTheThreshold() {
        String activity = activity(1, DISHES + SERVICE_CHARGE);
        assertThatThrownBy(() -> place("D" + run, activity)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE));
        assertThat(used(activity)).isZero();
    }

    /** 与先付建单同一次序：订单先写进去，再在同一事务里占 */
    private void place(String no, String activity) {
        new TransactionTemplate(manager).executeWithoutResult(t -> {
            jdbc.update("INSERT INTO ord_store_order(store_order_no,pay_group_no,user_no,entity_no,store_no,status,"
                    + "fulfillment,goods_amount,fee_minor,discount_amount,pay_amount,created_at,updated_at)"
                    + " VALUES(?,?,?,'E-SLOT','S-SLOT','WAIT_PAY','STORE_VERIFY',?,?,3000,?,CURRENT_TIMESTAMP,"
                    + "CURRENT_TIMESTAMP)", no, "P" + no, "U" + no, DISHES, SERVICE_CHARGE,
                    DISHES + SERVICE_CHARGE - 3_000);
            benefits.occupy(no, new Cart("MAIN", "E-SLOT", "S-SLOT", "U" + no, "CNY",
                    List.of(new Line("G-SLOT", null, 2, DISHES))), List.of(Pick.activity(activity, 3_000)));
        });
    }

    private long used(String activity) {
        return jdbc.queryForObject("SELECT quota_used FROM pmt_quota WHERE target_no=? AND quota_dimension='TOTAL'",
                Long.class, activity);
    }

    /** 已发布的整单活动：菜钱满 {@code threshold} 减 30 元 */
    private String activity(long quota, long threshold) {
        String no = "ACT" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        var now = Instant.now();
        var definition = new UnifiedActivityDefinition("满减", "ORDER", "AP002", 1,
                new RedemptionScope("ALL", List.of()), null,
                new Schedule("ONE_OFF", now.minusSeconds(3600), now.plusSeconds(3600), "UTC", List.of(), null, null),
                new Rule(1, new Trigger("AMOUNT", threshold, null),
                        List.of(new Benefit("CUT", 3_000L, null, null, null)), List.of()), quota, null, 5, "CNY");
        jdbc.update("INSERT INTO pmt_activity(activity_no,entity_no,name,trigger_type,benefit_type,status,scene,"
                + "current_version_no,draft_snapshot,created_at,updated_at) VALUES(?,'E-SLOT','满减','AMOUNT','CUT',"
                + "'RUNNING','ORDER',?,'{}',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", no, "V" + no);
        jdbc.update("INSERT INTO pmt_activity_version(tenant_no,version_no,activity_no,version_index,schema_version,"
                + "rule_snapshot,rule_hash,published_by,published_at,created_at,updated_at,created_by,updated_by)"
                + " VALUES('MAIN',?,?,1,1,?,?,'T',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'T','T')",
                "V" + no, no, json.writeValueAsString(new PublishedSnapshot(definition, null)), "0".repeat(64));
        jdbc.update("INSERT INTO pmt_quota(tenant_no,quota_no,target_type,target_no,activity_no,quota_dimension,user_no,"
                + "currency,quota_limit,quota_held,quota_used,budget_held_amount,budget_used_amount,per_user_limit,deleted,"
                + "version,created_at,updated_at,created_by,updated_by) VALUES('MAIN',?,'ACTIVITY',?,?,'TOTAL','','CNY',?,"
                + "0,0,0,0,5,0,0,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,'T','T')", "Q" + no, no, no, quota);
        return no;
    }
}

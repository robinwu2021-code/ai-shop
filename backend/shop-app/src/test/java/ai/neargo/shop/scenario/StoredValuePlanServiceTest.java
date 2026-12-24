package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.storedvalue.dto.StoredValuePlanVOs.PlanVO;
import ai.neargo.shop.storedvalue.entity.SvPlan;
import ai.neargo.shop.storedvalue.service.StoredValuePlanService;
import ai.neargo.shop.storedvalue.service.StoredValuePlanService.CreateCmd;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 储值方案只在自己店里可见；停用只挡新的充值。 */
@SpringBootTest(properties =
        "spring.datasource.url=jdbc:h2:mem:stored-value-plan;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
class StoredValuePlanServiceTest {

    @Autowired private StoredValuePlanService plans;
    @Autowired private JdbcTemplate db;

    private final String entity = "M-SVP-" + id();
    private final String store = "S-SVP-" + id();
    private final String sibling = "S-SVP-" + id();

    @BeforeEach
    void stores() {
        StoreOwnerFixture.store(db, entity, store);
        StoreOwnerFixture.store(db, entity, sibling);
    }

    @Test
    void plan_is_visible_only_in_its_store() {
        PlanVO plan = create();

        assertThat(plans.list(entity, store).plans()).extracting(PlanVO::planNo).containsExactly(plan.planNo());
        assertThat(plans.list(entity, sibling).plans()).isEmpty();
        refused(ErrorCode.NOT_FOUND, () -> plans.get(entity, sibling, plan.planNo()));
        refused(ErrorCode.NOT_FOUND, () -> plans.changeStatus(entity, sibling, plan.planNo(), false));
    }

    @Test
    void disabled_plan_blocks_recharge_but_keeps_balance() {
        PlanVO plan = create();
        db.update("INSERT INTO sv_account(tenant_no,account_no,customer_no,entity_no,store_no,currency,status,"
                + "principal_amount,bonus_amount) VALUES('MAIN',?,'P1',?,?,'CNY','ACTIVE',10000,1000)",
                "A-" + store, entity, store);

        assertThat(plans.changeStatus(entity, store, plan.planNo(), false).status()).isEqualTo(SvPlan.DISABLED);

        refused(ErrorCode.SV_PLAN_UNAVAILABLE, () -> plans.requireActive(entity, store, plan.planNo()));
        assertThat(db.queryForObject("SELECT principal_amount+bonus_amount FROM sv_account WHERE account_no=?",
                Long.class, "A-" + store)).isEqualTo(11000);
        assertThat(plans.changeStatus(entity, store, plan.planNo(), true).status()).isEqualTo(SvPlan.ACTIVE);
        assertThat(plans.requireActive(entity, store, plan.planNo()).getTitle()).isEqualTo("充一百送十块");
    }

    @Test
    void same_key_creates_one_plan() {
        PlanVO first = create(store, "K1", 1000);
        assertThat(create(store, "K1", 1000).planNo()).as("同键重发").isEqualTo(first.planNo());
        refused(ErrorCode.CONFLICT, () -> create(store, "K1", 2000));
        assertThat(create(store, "K2", 1000).planNo()).as("换个键就是另一个").isNotEqualTo(first.planNo());
        assertThat(create(sibling, "K1", 1000).planNo()).as("别的店用同一个键").isNotEqualTo(first.planNo());
        assertThat(plans.list(entity, store).plans()).hasSize(2);
    }

    private PlanVO create(String storeNo, String key, long bonus) {
        return plans.create(new CreateCmd(entity, storeNo, "U1", "充一百送十块", 10000, bonus, key));
    }

    private PlanVO create() {
        return create(store, null, 1000);
    }

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 12);
    }

    private static void refused(ErrorCode code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }
}

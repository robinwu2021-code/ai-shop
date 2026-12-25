package ai.neargo.shop.scenario;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.food.service.CheckBusinessGuardService;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.TriggerType;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/** 单子受理了、厨房任务还没生成的这段时间里放台（TDD-餐饮关台放台作废与改人数 AC9）。要跑恢复任务，所以自己分库、带任务库 */
@TestPropertySource(properties = FoodSplitDatabases.ALLOW_JOB_STORE)
class FoodReleaseGapNativeIT extends FoodPayFlowNativeSupport {
    @MockitoSpyBean CheckBusinessGuardService guard;

    @DynamicPropertySource
    static void split(DynamicPropertyRegistry registry) {
        FoodSplitDatabases.bind(registry);
    }

    @Override JdbcTemplate fixtureTemplate(JdbcTemplate main) {
        return FoodSplitDatabases.fixture(main);
    }

    @Override JdbcTemplate tradeSql() {
        return new JdbcTemplate(FoodSplitDatabases.source("_trd"));
    }

    @Override
    String payPolicy() { return "POSTPAY"; }

    @Test
    @Override
    void nativeMigrationsAndRealHostStartTogether() {
        FoodSplitDatabases.verify(context);
    }

    /** 菜还没进厨房：不能放台，帐单不变；菜照样进得了厨房 */
    @Test
    void aTableWhoseDishesHaveNotReachedTheKitchenIsNotReleased() throws Exception {
        String check = seat().check();
        String batch = accepted(check);
        assertThat(release(check).path("code").asInt()).isEqualTo(ErrorCode.FOOD_DISHES_UNFINISHED.code());
        assertThat(serviceState(check)).isEqualTo("OPEN");
        toKitchen(batch);
        assertThat(release(check).path("code").asInt()).as("进了厨房还没做完")
                .isEqualTo(ErrorCode.FOOD_DISHES_UNFINISHED.code());
    }

    /** 店员把「没进厨房」处理成已用别的方式送厨：能放台，之后也不再进厨房 */
    @Test
    void aTableIsReleasedOnceStaffSettledTheMissingTicket() throws Exception {
        String check = seat().check();
        String batch = accepted(check);
        sql.update("UPDATE " + ind("fnb_order_batch") + " SET accepted_at=accepted_at-INTERVAL 61 MINUTE"
                + " WHERE batch_no=?", batch);
        var handler = context.getBeansOfType(JobHandler.class).values().stream()
                .filter(each -> "food-transaction-recovery".equals(each.name())).findFirst().orElseThrow();
        handler.run(new JobInvocation("release-gap", TriggerType.MANUAL, LocalDate.now(ZoneOffset.UTC), Map.of()));
        assertThat(release(check).path("code").asInt()).as("异常还没处理")
                .isEqualTo(ErrorCode.FOOD_DISHES_UNFINISHED.code());

        var row = host.post("/biz/x/food/order-exception/list", Map.of("batchNo", batch, "status", "OPEN"),
                staff, host.key()).path("records").path(0);
        assertThat(row.path("kind").asString()).isEqualTo("KITCHEN_OVERDUE");
        host.post("/biz/x/food/order-exception/resolve", Map.of("exceptionNo", row.path("exceptionNo").asString(),
                "version", row.path("version").asLong(), "action", "COOKED", "reason", "native told"),
                staff, host.key());
        var released = release(check);
        assertThat(released.path("code").asInt()).as(released.toString()).isZero();
        assertThat(serviceState(check)).isEqualTo("RELEASED");
        assertThat(dishesInKitchen(batch)).isZero();
    }

    /** 送单读到帐单还开着、批次还没写，这时放了台：那批写好后问帐单被拒、作废，不进厨房 */
    @Test
    void aBatchWrittenAfterTheTableWasReleasedIsRefused() throws Exception {
        String check = seat().check();
        String cart = staffCart(Map.of("checkNo", check));
        var order = quoted(cart, Map.of("buyerNo", buyer().userNo()));
        var release = new AtomicReference<JsonNode>();
        var midway = doAnswer(call -> {
            call.callRealMethod();
            boolean writing = check.equals(call.getArgument(2)) && release.get() == null && "SUBMITTING".equals(
                    sql.queryForObject("SELECT status FROM " + ind("fnb_check_cart") + " WHERE cart_no=?",
                            String.class, cart));
            if (writing) {
                assertThat(batches(cart)).isEmpty();
                release.set(release(check));
            }
            return null;
        });
        // 这个方法只能在事务里调，设桩也一样
        var manager = context.getBean(ModuleDataSources.INDUSTRY_TX_MANAGER, PlatformTransactionManager.class);
        new TransactionTemplate(manager).executeWithoutResult(
                tx -> midway.when(guard).assertMutableNow(any(), any(), any()));

        var refused = place(order);
        assertThat(release.get()).as("放台发生在写批次之前").isNotNull();
        assertThat(release.get().path("code").asInt()).as(release.get().toString()).isZero();
        assertThat(refused.path("code").asInt()).as(refused.toString()).isEqualTo(ErrorCode.CONFLICT.code());
        assertThat(serviceState(check)).isEqualTo("RELEASED");
        assertThat(batches(cart)).containsExactly("CANCELLED");
    }

    /** 反过来，批次先写好、还没问帐单时来放台：放台被拒，那批照常受理 */
    @Test
    void aTableIsNotReleasedWhileABatchIsBeingPlaced() throws Exception {
        String check = seat().check();
        String cart = staffCart(Map.of("checkNo", check));
        var order = quoted(cart, Map.of("buyerNo", buyer().userNo()));
        var release = new AtomicReference<JsonNode>();
        doAnswer(call -> {
            if (check.equals(call.getArgument(2))) release.set(release(check));
            return call.callRealMethod();
        }).when(guard).admitPlacement(any(), any(), any());

        var placed = place(order);
        assertThat(placed.path("code").asInt()).as(placed.toString()).isZero();
        assertThat(release.get().path("code").asInt()).isEqualTo(ErrorCode.CONFLICT.code());
        assertThat(serviceState(check)).isEqualTo("OPEN");
        assertThat(batches(cart)).containsExactly("ACCEPTED");
    }

    private JsonNode place(Map<String, Object> order) {
        try {
            return host.request("POST", "/biz/x/food/batch/place", order, staff, host.key());
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private List<String> batches(String cart) {
        return sql.queryForList("SELECT status FROM " + ind("fnb_order_batch") + " WHERE cart_no=?",
                String.class, cart);
    }

    private String accepted(String check) throws Exception {
        String batch = staffPlace(Map.of("checkNo", check), Map.of("buyerNo", buyer().userNo()))
                .path("batchNo").asString();
        assertThat(dishesInKitchen(batch)).isZero();
        return batch;
    }

    private JsonNode release(String check) throws Exception {
        long version = sql.queryForObject("SELECT version FROM " + ind("fnb_check") + " WHERE check_no=?",
                Long.class, check);
        return host.request("POST", "/biz/x/food/business-operations/checkCollaboration/releaseService",
                Map.of("check", check, "version", version, "reason", "native left"), staff, host.key());
    }

    private String serviceState(String check) {
        return sql.queryForObject("SELECT service_state FROM " + ind("fnb_check") + " WHERE check_no=?",
                String.class, check);
    }
}

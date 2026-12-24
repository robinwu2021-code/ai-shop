package ai.neargo.shop.scenario;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.TriggerType;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 单子受理了、厨房任务还没生成的这段时间里放台（TDD-餐饮关台放台作废与改人数 AC9） */
class FoodReleaseGapNativeIT extends FoodPayFlowNativeSupport {
    @Override
    String payPolicy() { return "POSTPAY"; }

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

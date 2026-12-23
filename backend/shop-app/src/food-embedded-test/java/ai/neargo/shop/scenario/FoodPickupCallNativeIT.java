package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;

/**
 * 外带备齐叫号的整链（TDD-餐饮外带叫号与播报改用收件箱）：真下单、真厨房动作、真事件，设备从接口拉到。
 * 店员代下外带还没开放，开关只在这里打开；不涉及收款与取餐码。
 */
@TestPropertySource(properties = {"shop.food.takeaway-postpay-enabled=true", "shop.realtime.enabled=true"})
class FoodPickupCallNativeIT extends FoodPayFlowNativeSupport {
    @Override
    String payPolicy() { return "POSTPAY"; }

    @Test
    void packedTakeawayIsCalledOnceAndNeverAfterHandover() throws Exception {
        dropLegacyPartyChecks();
        allowWalkInOrders();
        String first = device("收银一"), second = device("收银二");
        String batch = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "王小姐"))
                .path("batchNo").asString();
        toKitchen(batch);
        for (String dish : foodLines(batch)) cook(dish, batch);
        deliverNotices();
        assertThat(pull(first)).as("菜做好了还没打包").isEmpty();
        assertThat(call(batch).path("reason").asString()).isEqualTo("NOT_READY");

        for (String task : packing(batch)) {
            act(task, "start");
            act(task, "ready");
        }
        deliverNotices();
        var called = pull(first);
        assertThat(called).hasSize(1);
        var message = called.getFirst();
        assertThat(message.path("text").asString()).startsWith("王小姐，");
        assertThat(message.path("callNo").asString()).hasSize(4);
        host.post("/biz/realtime/ack", Map.of("acks", List.of(Map.of("inboxNo", message.path("inboxNo").asString(),
                "result", "PLAYED"))), staff, host.key());
        assertThat(pull(first)).isEmpty();
        assertThat(pull(second)).as("每台各一份").hasSize(1);

        assertThat(call(batch).path("called").asBoolean()).isTrue();
        assertThat(pull(first)).as("店员再叫一次").hasSize(1);

        var lines = foodLines(batch).stream().map(dish -> Map.of("foodLineNo", dish, "qty", 1)).toList();
        host.post("/biz/x/food/batch/confirm-packing", Map.of("batchNo", batch, "lines", lines, "reason", "native pack"),
                staff, host.key());
        host.post("/biz/x/food/batch/handover", Map.of("batchNo", batch, "kind", "PICKUP", "lines", lines,
                "reason", "native pickup"), staff, host.key());
        assertThat(call(batch).path("reason").asString()).isEqualTo("COLLECTED");
        deliverNotices();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM rt_inbox WHERE notice_id LIKE ? AND status IN"
                + " ('PENDING','DELIVERED')", Long.class, "PC:" + batch + ":%")).as("取走后没播的都撤了").isZero();
    }

    private String device(String name) throws Exception {
        return host.post("/biz/x/food/devices", Map.of("deviceType", "OFFLINE_POS", "displayName", name), staff,
                host.key()).path("deviceNo").asString();
    }

    private List<JsonNode> pull(String device) throws Exception {
        return host.post("/biz/realtime/inbox/claim", Map.of("clientCode", "CASHIER_POS", "deviceNo", device,
                "bizCodes", List.of("FOOD_PICKUP_CALL")), staff, host.key()).path("messages").valueStream().toList();
    }

    private JsonNode call(String batch) throws Exception {
        return host.post("/biz/x/food/batch/pickup-call/send", Map.of("batchNo", batch), staff, host.key());
    }

    private List<String> packing(String batch) {
        return sql.queryForList("SELECT t.task_no FROM " + ind("fnb_kitchen_task") + " t JOIN "
                + ind("fnb_kitchen_ticket") + " k ON k.ticket_no=t.ticket_no WHERE k.batch_no=? AND k.kind='MAKE'"
                + " AND t.task_role='PACK'", String.class, batch);
    }

    /** 把等着的提醒事件都投一遍，发件箱的定时投递在测试里是关的 */
    private void deliverNotices() throws Exception {
        for (String event : sql.queryForList("SELECT event_no FROM sys_outbox_delivery WHERE handler_id="
                + "'food-notice-v1' AND status='PENDING' ORDER BY id", String.class))
            host.deliver(event, "food-notice-v1");
    }
}

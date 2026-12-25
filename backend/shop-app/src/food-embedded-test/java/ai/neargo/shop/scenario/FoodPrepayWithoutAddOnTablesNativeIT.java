package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import java.util.List;
import java.util.Map;

/**
 * 正式库没有渠道餐牌绑定这张表，也没有旧的套餐、加料表：先付主流程照常，设置页读得出来，加料照常能设，
 * 绑渠道时说清楚没开放。照正式建表脚本分三个库建，那几张表从启动起就不在。
 */
@TestPropertySource(properties = FoodSplitDatabases.ALLOW_JOB_STORE)
class FoodPrepayWithoutAddOnTablesNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "PREPAY"; }

    @DynamicPropertySource
    static void split(DynamicPropertyRegistry registry) {
        FoodSplitDatabases.bind(registry);
    }

    @Override JdbcTemplate fixtureTemplate(JdbcTemplate main) {
        return FoodSplitDatabases.fixture(main);
    }

    @Test
    @Override
    void nativeMigrationsAndRealHostStartTogether() {
        FoodSplitDatabases.verify(context);
    }

    @Test
    void customerOrdersPaysAndTheKitchenCooks() throws Exception {
        var order = customerPlace();
        String batch = order.placed().path("batchNo").asString();
        pay(settle(order), order.buyer());
        String root = order.placed().path("orderNo").asString();
        assertThat(nearPay.markPaid(root)).isNotNull();
        assertThat(host.ok("GET", "/mp/order/" + root + "/pay-result", null, order.buyer().token())
                .path("status").asString()).isEqualTo("PAID");
        assertThat(await("ACCEPTED", "SELECT status FROM " + ind("fnb_order_batch") + " WHERE batch_no=?", batch))
                .isEqualTo("ACCEPTED");

        // 打印比出品先收到受理事件：一次就冻结好单据，出品随后照常，不会多一张出品单
        for (String event : sql.queryForList("SELECT event_no FROM sys_outbox_delivery WHERE handler_id='food-print-v1'"
                + " AND status='PENDING' AND stream_key=? ORDER BY stream_sequence", String.class, "FOOD:BATCH:" + batch))
            host.deliver(event, "food-print-v1");
        String printed = "SELECT COUNT(*) FROM " + ind("fnb_print_fact") + " WHERE source_no=?";
        long tickets = sql.queryForObject(printed, Long.class, batch);
        assertThat(tickets).isPositive();
        acceptPaid(batch, order.placed().path("subOrderNo").asString());
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_kitchen_ticket")
                + " WHERE batch_no=? AND kind='MAKE'", Long.class, batch)).isOne();
        assertThat(sql.queryForObject(printed, Long.class, batch)).isEqualTo(tickets);
        cookFirstLine(batch);
    }

    @Test
    void settingsPagesOpenAndTheMissingFeaturesSayTheyAreNotOpen() throws Exception {
        String food = "/biz/x/food/";
        for (String list : List.of("modifier/list", "bundle/list", "menu-channel-binding/list")) {
            var page = host.post(food + list, Map.of("storeNo", STORE, "page", 1, "size", 100), staff, null);
            assertThat(page.path("records").isArray()).as(list).isTrue();
            assertThat(page.path("records").size()).as(list).isZero();
            assertThat(page.path("total").asLong()).as(list).isZero();
        }
        notOpen("menu-channel-binding/create", Map.of("storeNo", STORE, "menuNo", "MENU1", "provider", "UBER_EATS",
                "channelAccountRef", "A1", "externalStoreRef", "S1"));

        // 加料存在商品表里，旧表不在也照常能建、列得出来
        String modifier = host.post(food + "modifier/create", Map.of("storeNo", STORE, "name", "珍珠", "kind", "ADDON",
                "components", List.of()), staff, host.key()).path("configNo").asString();
        assertThat(modifier).isNotBlank();
        assertThat(host.post(food + "modifier/list", Map.of("storeNo", STORE, "page", 1, "size", 100), staff, null)
                .path("total").asLong()).isOne();
    }

    private void notOpen(String path, Map<String, Object> body) throws Exception {
        var answer = host.request("POST", "/biz/x/food/" + path, body, staff, host.key());
        assertThat(answer.path("code").asInt()).as(path + " " + answer)
                .isEqualTo(ErrorCode.FOOD_FEATURE_NOT_OPEN.code());
        assertThat(answer.path("msg").asString()).as(path).contains("还没有开放");
    }
}

package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 限量的菜：本单占下的份数不算到自己头上，正好卖完也能下；别人占了才算少。每次下单都是两份。 */
abstract class FoodSalesQuotaNativeSupport extends FoodPayFlowNativeSupport {
    private JsonNode limit;

    /** 店员给一张新桌准备好车与送单参数，还没报价 */
    abstract Table table() throws Exception;

    /** 顾客自己下两份，回批次号 */
    abstract String customerOrders() throws Exception;

    record Table(Map<String, Object> cart, Map<String, Object> place) { }

    @AfterEach
    void clearLimit() throws Exception {
        if (limit != null) unlimited();
    }

    @Test
    void staffSellsALimitedDishUntilTheLastPortion() throws Exception {
        limit(menu.skuNo(), 4);
        placed(staffOrders(table()));
        assertThat(left()).isEqualTo(2);
        placed(staffOrders(table()));
        assertThat(left()).as("正好卖完").isZero();
    }

    @Test
    void customerSellsALimitedDishUntilTheLastPortion() throws Exception {
        limit(menu.skuNo(), 4);
        placed(customerOrders());
        assertThat(left()).isEqualTo(2);
        placed(customerOrders());
        assertThat(left()).as("正好卖完").isZero();
    }

    /** 两桌都报好价再同时送，只剩一桌的份数 */
    @Test
    void lastPortionGoesToOneTableOnly() throws Exception {
        limit(menu.skuNo(), 2);
        var carts = new ArrayList<String>();
        var orders = new ArrayList<Callable<JsonNode>>();
        for (int i = 0; i < 2; i++) {
            var table = table();
            carts.add(staffCart(table.cart()));
            var body = quoted(carts.getLast(), table.place());
            orders.add(() -> host.request("POST", "/biz/x/food/batch/place", body, staff, host.key()));
        }
        var results = new ArrayList<JsonNode>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (var result : pool.invokeAll(orders)) results.add(result.get());
        }
        assertThat(results.stream().filter(r -> r.path("code").asInt() == 0)).as(results.toString()).hasSize(1);
        assertThat(left()).isZero();
        // 先付单付款前，抢到的那辆车本来就停在送单中，只看没抢到的
        String lost = carts.get(results.getFirst().path("code").asInt() == 0 ? 1 : 0);
        assertThat(sql.queryForObject("SELECT status FROM " + ind("fnb_check_cart") + " WHERE cart_no=?",
                String.class, lost)).as("没抢到的那辆车还能改").isEqualTo("OPEN");
    }

    String staffOrders(Table table) throws Exception {
        return staffPlace(table.cart(), table.place()).path("batchNo").asString();
    }

    void placed(String batch) {
        assertThat(sql.queryForObject("SELECT status FROM " + ind("fnb_order_batch") + " WHERE batch_no=?",
                String.class, batch)).isIn("ACCEPTED", "BOUND");
    }

    void limit(String sku, int portions) throws Exception {
        limit = restrict(Map.of("skuNo", sku, "mode", "QUOTA", "quota", portions,
                "reason", "native limit"));
    }

    void unlimited() throws Exception {
        var row = row();
        restrict(Map.of("skuNo", row.path("skuNo").asString(), "mode", "CLEAR", "restrictionNo",
                row.path("restrictionNo").asString(), "version", row.path("version").asLong(),
                "reason", "native clear"));
        limit = null;
    }

    int left() throws Exception {
        var row = row();
        return row.path("quota").asInt() - row.path("reservedQty").asInt() - row.path("consumedQty").asInt();
    }

    private JsonNode row() throws Exception {
        var rows = host.ok("GET", "/biz/x/food/stores/" + STORE + "/sales-restrictions?page=1&size=20&skuNo="
                + limit.path("skuNo").asString() + "&status=ACTIVE", null, staff).path("records");
        assertThat(rows.size()).as(rows.toString()).isEqualTo(1);
        return rows.get(0);
    }

    private JsonNode restrict(Map<String, Object> req) throws Exception {
        return host.post("/biz/x/food/stores/" + STORE + "/sales-restrictions", new HashMap<>(req), staff, host.key());
    }
}

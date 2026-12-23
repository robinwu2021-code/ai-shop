package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.jdbc.core.JdbcTemplate;

/** 打开「后付不建零售订单」之后的库存整链，接真库存服务（TDD-餐饮后付不建零售单-C方案 §3.1、§3.2） */
abstract class FoodUnbilledStockNativeSupport extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "POSTPAY"; }
    @Override String kitchenDecision() { return "CANCEL"; }

    @BeforeEach
    void withoutRetailOrders() throws Exception {
        dropLegacyPartyChecks();
        deferRetailOrder(true);
    }

    @AfterEach
    void restore() throws Exception { deferRetailOrder(false); }

    static JdbcTemplate stock() { return FoodInventoryService.get().sql(); }

    static BigDecimal onHand() {
        return stock().queryForObject("SELECT SUM(on_hand) FROM inv_stock_balance", BigDecimal.class);
    }

    /** 点两份送厨；没有零售单，库存按批次号占着 */
    String place(Seated table) throws Exception {
        String batch = staffPlace(Map.of("checkNo", table.check()), Map.of("buyerNo", table.buyer().userNo()))
                .path("batchNo").asString();
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM " + ind("fnb_core_order_binding") + " WHERE batch_no=?",
                Long.class, batch)).as("没有零售单").isZero();
        assertThat(planStatus(batch)).as("占着且不到期").isEqualTo("ACCEPTED_UNPAID");
        assertThat(column(batch, "stock_status")).isEqualTo("ACCEPTED");
        return batch;
    }

    static String planStatus(String batch) {
        return stock().queryForObject("SELECT status FROM inv_demand_plan WHERE external_ref=?", String.class, batch);
    }

    String column(String batch, String name) {
        return sql.queryForObject("SELECT " + name + " FROM " + ind("fnb_order_batch") + " WHERE batch_no=?",
                String.class, batch);
    }

    /** 把一道菜还没做完的工序（做、传菜）都做好 */
    void finish(String batch, String line) throws Exception {
        for (String task : sql.queryForList("SELECT t.task_no FROM " + ind("fnb_kitchen_task") + " t JOIN "
                + ind("fnb_kitchen_ticket") + " k ON k.ticket_no=t.ticket_no WHERE k.batch_no=? AND k.kind='MAKE'"
                + " AND t.food_line_no=? AND t.status='QUEUED' ORDER BY t.task_role", String.class, batch, line))
            for (String step : List.of("start", "ready"))
                host.post("/biz/x/food/tasks/" + task + ":" + step, Map.of("version", host.taskVersion(task), "qty", 1,
                        "reason", "native " + step), staff, host.key());
    }

    /** 上一道菜；同一个幂等键重发一次，不多出 */
    void serve(String batch, String line) throws Exception {
        var body = Map.of("batchNo", batch, "kind", "DINE_IN", "lines", List.of(Map.of("foodLineNo", line, "qty", 1)),
                "reason", "native serve");
        String key = host.key();
        var served = host.post("/biz/x/food/batch/handover", body, staff, key);
        assertThat(host.post("/biz/x/food/batch/handover", body, staff, key)).isEqualTo(served);
    }
}

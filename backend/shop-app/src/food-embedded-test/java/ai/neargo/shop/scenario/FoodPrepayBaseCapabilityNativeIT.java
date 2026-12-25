package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;

import ai.neargo.shop.spi.pay.CollectionRefundPort;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 基础能力整链，先付后吃；另有两种要真收了钱才会遇到的退款问题。收款走店员当面收 */
class FoodPrepayBaseCapabilityNativeIT extends FoodBaseCapabilityNativeSupport {
    /** 台币 1 元 */
    private static final long ONE_DOLLAR = 100;

    @Override String payPolicy() { return "PREPAY"; }

    @Override Order order() throws Exception {
        String table = host.table(staff).path("tableNo").asString();
        return paid(new Order(null, null, 0, null, table, tableLabel(table)));
    }

    @Override Order addTo(Order first) throws Exception {
        return paid(first);
    }

    @Override String openCart() throws Exception {
        return staffCart(Map.of());
    }

    @Override Map<String, Object> placeArgs() throws Exception {
        return Map.of("buyerNo", buyer().userNo(), "tableNo", host.table(staff).path("tableNo").asString());
    }

    @Override void move(Order order, String to) throws Exception {
        assertThat(host.post("/biz/x/food/table/transfer", Map.of("fromTableNo", order.table(), "fromVersion",
                tableVersion(order.table()), "toTableNo", to, "toVersion", tableVersion(to), "reason", "native transfer"),
                staff, host.key()).path("operation").path("status").asString()).isEqualTo("SUCCEEDED");
    }

    private long tableVersion(String table) {
        return sql.queryForObject("SELECT version FROM " + ind("fnb_table") + " WHERE table_no=?", Long.class, table);
    }

    private Order paid(Order at) throws Exception {
        var order = at.again(staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(), "tableNo", at.table())));
        collect(order.storeOrder(), order.amount());
        return order;
    }

    /** A5.1：钱先在订单中心退到只剩一元，厨房再说缺货：不够退这道菜，要人处理；再试仍退不出，写明原因才能结束 */
    @Test
    void shortageWithTooLittleLeftToRefundWaitsForAPerson() throws Exception {
        var order = order();
        var row = shortageUnrefunded(order);
        String number = row.path("exceptionNo").asString();
        assertThat(row.path("items")).hasSize(1);
        assertThat(eventually("异常提醒", () -> noticeText(number))).contains(order.label());

        var retry = new HashMap<String, Object>(Map.of("exceptionNo", number, "version",
                row.path("version").asLong(), "action", "RETRY"));
        assertThat(host.request("POST", "/biz/x/food/order-exception/resolve", retry, staff, host.key())
                .path("code").asInt()).as("还是退不出").isNotZero().isNotEqualTo(10500);
        retry.put("action", "CLOSE");
        assertThat(host.request("POST", "/biz/x/food/order-exception/resolve", retry, staff, host.key())
                .path("code").asInt()).as("没写原因不能结束").isEqualTo(10400);
        resolve(row, "CLOSE", "native settled in cash");
        assertThat(exceptions(order, "OPEN")).extracting(e -> e.path("kind").asString())
                .doesNotContain("SHORTAGE_UNREFUNDED");
        assertThat(exceptions(order, "HANDLED")).anySatisfy(e -> {
            assertThat(e.path("exceptionNo").asString()).isEqualTo(number);
            assertThat(e.path("reason").asString()).isEqualTo("native settled in cash");
        });
    }

    /** 上一条的单后来在订单中心把剩下的一元也退了：钱都退完了，缺货那条自动了结，不用人处理 */
    @Test
    void shortageClosesItselfOnceTheWholeOrderIsRefunded() throws Exception {
        var order = order();
        String number = shortageUnrefunded(order).path("exceptionNo").asString();
        refundDirectly(order, ONE_DOLLAR);
        var closed = eventually("缺货自动了结", () -> exceptions(order, "HANDLED").stream()
                .filter(e -> number.equals(e.path("exceptionNo").asString())).findFirst().orElse(null));
        assertThat(closed.path("resolution").asString()).as(closed.toString()).isEqualTo("AUTO");
        assertThat(exceptions(order, "OPEN")).extracting(e -> e.path("kind").asString())
                .doesNotContain("SHORTAGE_UNREFUNDED");
    }

    /** 订单中心先退到只剩一元，第一道菜再缺货停做，等到「缺货没退钱」那条出来 */
    private JsonNode shortageUnrefunded(Order order) throws Exception {
        inKitchen(order);
        refundDirectly(order, order.amount() - ONE_DOLLAR);
        step(makeTask(order, 0), "void");
        return eventually("缺货没退成钱", () -> exceptions(order, "OPEN").stream()
                .filter(e -> "SHORTAGE_UNREFUNDED".equals(e.path("kind").asString())).findFirst().orElse(null));
    }

    private void refundDirectly(Order order, long amount) throws Exception {
        host.post("/biz/store-orders/refunds", Map.of("storeOrderNo", order.storeOrder(), "amountMinor", amount,
                "reason", "native direct", "requestKey", host.key()), staff, host.key());
    }

    /** A5.1：渠道没退成，店员再退一次：只退这一次的钱，不多退 */
    @Test
    void refundTheChannelRefusedIsRetriedOnceByTheStaff() throws Exception {
        var order = order();
        inKitchen(order);
        var before = retailMoney();
        doReturn(new CollectionRefundPort.Result("PR-FAILED-" + host.key().substring(0, 8), "FAILED",
                System.currentTimeMillis())).when(refunds).refund(any(), any(), any(), anyLong(), any(), any());
        var asked = host.post("/biz/x/food/batches/" + order.batch() + "/business-returns", Map.of("batchVersion",
                batchVersion(order.batch()), "lines", List.of(Map.of("foodLineNo",
                foodLines(order.batch()).getFirst(), "qty", 1)), "reason", "native return"), staff, host.key());
        // 还没开做的，批准时厨房一并停做
        var refused = host.post("/biz/x/food/return/approve", Map.of("returnNo", asked.path("returnNo").asString(),
                "version", asked.path("version").asLong(), "reason", "native approve"), staff, host.key());
        assertThat(refused.path("status").asString()).as(refused.toString()).isEqualTo("REFUND_FAILED");
        assertThat(retailMoney().since(before).refunded()).isZero();

        doReturn(new CollectionRefundPort.Result("PR-AGAIN-" + host.key().substring(0, 8), "SUCCEEDED",
                System.currentTimeMillis())).when(refunds).refund(any(), any(), any(), anyLong(), any(), any());
        var body = Map.of("returnNo", refused.path("returnNo").asString());
        String key = host.key();
        JsonNode again = host.post("/biz/x/food/return/refund/retry", body, staff, key);
        assertThat(again.path("refund").path("status").asString()).as(again.toString()).isEqualTo("SUCCEEDED");
        assertThat(host.post("/biz/x/food/return/refund/retry", body, staff, host.key()).path("refund")
                .path("status").asString()).as("再点一次不会多退").isEqualTo("SUCCEEDED");
        assertThat(retailMoney().since(before).refunded()).isEqualTo(order.amount() / 2);
    }
}

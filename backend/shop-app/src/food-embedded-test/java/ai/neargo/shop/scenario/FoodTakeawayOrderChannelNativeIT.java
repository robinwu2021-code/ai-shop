package ai.neargo.shop.scenario;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 店员代下的外带算门店订单（X45）：先付、后付都在「门店订单」里只列一张，合计和日结只算一次 */
@TestPropertySource(properties = "shop.food.takeaway-postpay-enabled=true")
class FoodTakeawayOrderChannelNativeIT extends FoodPayFlowNativeSupport {
    @Override
    String payPolicy() { return "POSTPAY"; }

    @Test
    void prepaidTakeawayPaidInCashIsOneStoreOrder() throws Exception {
        dropLegacyPartyChecks();
        allowWalkInOrders();
        // 测试库照旧迁移建，这列不可空；正式建库脚本 n_trade/V1 可空，现金退款没有支付单号
        sql.execute("ALTER TABLE ord_refund_obligation MODIFY payload_json MEDIUMTEXT NULL");
        var before = totals();
        var placed = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("payMode", "PREPAY", "partyName", "王小姐"));
        String batch = placed.path("batchNo").asString(), order = placed.path("subOrderNo").asString();
        long amount = placed.path("amountMinor").asLong();
        assertThat(row(order).path("payState").asString()).as("没付款就列出来").isEqualTo("UNPAID");

        payCash(order, amount);
        acceptPaid(batch, order);

        assertThat(row(order).path("payState").asString()).isEqualTo("PAID");
        assertThat(listed("ONLINE", order)).isEmpty();
        assertThat(totals().since(before)).isEqualTo(new Totals(1, amount, amount, 0));

        var refund = stopAndReturn(batch, foodLines(batch).getLast()).path("refund");
        assertThat(refund.path("status").asString()).as(refund.toString()).isEqualTo("SUCCEEDED");
        long refunded = refund.path("amountMinor").asLong();
        assertThat(refunded).isPositive();
        assertThat(totals().since(before)).as("退的钱也只算一次").isEqualTo(new Totals(1, amount, amount, refunded));
        assertThat(row(order).path("payState").asString()).isEqualTo("PARTIAL_REFUNDED");
        assertDayClose(6, batch, amount, refunded);
    }

    @Test
    void postpaidTakeawayIsListedAndCountedByItsBillOnly() throws Exception {
        dropLegacyPartyChecks();
        allowWalkInOrders();
        var before = totals();
        var placed = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("partyName", "李先生"));
        String batch = placed.path("batchNo").asString(), order = placed.path("subOrderNo").asString();
        assertThat(sql.queryForObject("SELECT CONCAT(order_channel,'|',order_kind) FROM ord_store_order"
                + " WHERE store_order_no=?", String.class, order)).isEqualTo("STORE|DINE_BATCH");

        var settlement = host.post("/biz/x/food/batch/settlement/create", Map.of("batchNo", batch, "version",
                batchVersion(batch)), staff, host.key());
        String bill = settlement.path("storeOrderNo").asString();
        long due = settlement.path("dueMinor").asLong();
        payCash(bill, due);
        assertThat(await("PAID", "SELECT pay_state FROM ord_store_order WHERE store_order_no=?", order))
                .isEqualTo("PAID");

        assertThat(row(bill).path("payState").asString()).isEqualTo("PAID");
        assertThat(listed("STORE", order)).as("点菜单不再列一次").isEmpty();
        assertThat(listed("ONLINE", order)).isEmpty();
        assertThat(totals().since(before)).isEqualTo(new Totals(1, due, due, 0));
        toKitchen(batch);
        assertDayClose(8, batch, due, 0);
    }

    /** 把这一单挪到几天前那个营业日，日结的数与它对得上 */
    private void assertDayClose(int daysAgo, String batch, long collected, long refunded) throws Exception {
        var day = LocalDate.now(ZoneOffset.UTC).minusDays(daysAgo);
        moveToEndedDay(day, List.of(batch), List.of());
        var money = previewDay(day).path("report").path("money");
        assertThat(money.path("collectedMinor").asLong()).as(money.toString()).isEqualTo(collected);
        assertThat(money.path("refundedMinor").asLong()).as(money.toString()).isEqualTo(refunded);
    }

    private JsonNode row(String order) throws Exception {
        var rows = listed("STORE", order);
        assertThat(rows).as("门店订单里只有一张 " + order).hasSize(1);
        return rows.getFirst();
    }

    private List<JsonNode> listed(String channel, String order) throws Exception {
        return host.ok("GET", "/biz/order?orderChannel=" + channel + "&size=50", null, staff).path("items")
                .valueStream().filter(row -> order.equals(row.path("storeOrderNo").asString())).toList();
    }

    private void payCash(String order, long amount) throws Exception {
        host.post("/biz/payment/offline-records", Map.of("amountMinor", amount, "currency", "TWD", "method", "CASH",
                "orderNo", order), staff, host.key());
    }

    private record Totals(long orders, long sold, long collected, long refunded) {
        Totals since(Totals before) {
            return new Totals(orders - before.orders, sold - before.sold, collected - before.collected,
                    refunded - before.refunded);
        }
    }

    /** 今天的金额合计；这家店只有门店订单，线上不该冒出任何一笔 */
    private Totals totals() throws Exception {
        var today = LocalDate.now(ZoneOffset.UTC);
        var summary = host.ok("GET", "/biz/order/money-summary?from=" + today.minusDays(1) + "&to=" + today.plusDays(1),
                null, staff);
        for (String part : List.of("sold", "money"))
            assertThat(summary.path(part).valueStream().map(r -> r.path("orderChannel").asString("")).toList())
                    .as(part).doesNotContain("ONLINE");
        for (var t : summary.path("totals"))
            if ("TWD".equals(t.path("currency").asString()))
                return new Totals(t.path("soldCount").asLong(), t.path("soldMinor").asLong(),
                        t.path("collectedMinor").asLong(), t.path("refundedMinor").asLong());
        return new Totals(0, 0, 0, 0);
    }
}

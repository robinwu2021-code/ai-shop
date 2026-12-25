package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/** 日结的「收银另收」：同一天只算收银卖的，按餐饮营业日（04:00 切日）归天，关帐后不再变（TDD-餐饮日结收银另收 §4）。 */
class FoodPosSalesNativeIT extends FoodPayFlowNativeSupport {
    @Override String payPolicy() { return "POSTPAY"; }

    @BeforeEach
    void matchTheRealTradeSchema() {
        dropLegacyPartyChecks();
        allowWalkInOrders();
    }

    @Test
    void onlyCounterSalesOfTheBusinessDayAreListed() throws Exception {
        var day = LocalDate.now(ZoneOffset.UTC).minusDays(6);
        // 餐饮的两种单：外带先付、后付一桌
        var takeaway = staffPlace(Map.of("fulfillment", "PICKUP"), Map.of("payMode", "PREPAY", "partyName", "王小姐"));
        String takeawayBatch = takeaway.path("batchNo").asString(), takeawayOrder = takeaway.path("subOrderNo").asString();
        collect(takeawayOrder, takeaway.path("amountMinor").asLong());
        acceptPaid(takeawayBatch, takeawayOrder);
        var table = seat();
        String tableBatch = staffPlace(Map.of("checkNo", table.check()), Map.of("buyerNo", table.buyer().userNo()))
                .path("batchNo").asString();
        serveAll(tableBatch);
        var bill = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", table.check()), staff, host.key());
        String tableOrder = bill.path("storeOrderNo").asString();
        collect(tableOrder, bill.path("dueMinor").asLong());
        assertClosed(table.check());
        moveToEndedDay(day, List.of(takeawayBatch, tableBatch), List.of(table.check()));
        paidOn(day, table.check());
        at(takeawayOrder, day.atTime(12, 0));
        at(tableOrder, day.atTime(12, 30));
        assertThat(reportOf(day).path("posSales")).as("餐饮自己的单不算")
                .isEqualTo(pos(0, 0, 0));

        // 收银卖一笔，凌晨三点收的算前一个营业日
        String sold = sell(6000);
        at(sold, day.plusDays(1).atTime(3, 0));
        assertThat(reportOf(day).path("posSales")).isEqualTo(pos(1, 6000, 0));
        assertThat(reportOf(day.plusDays(1)).path("posSales")).isEqualTo(pos(0, 0, 0));
        var preview = previewDay(day);
        assertThat(preview.path("report").path("posSales")).isEqualTo(pos(1, 6000, 0));

        // 预览后又卖一笔，不用重新预览；关帐存下的是那时候的数
        at(sell(3000), day.atTime(20, 0));
        var signed = signDay(preview, true);
        assertThat(signed.path("code").asInt()).as(signed.toString()).isZero();
        assertThat(signed.path("data").path("report").path("posSales")).isEqualTo(pos(2, 9000, 0));

        // 关了以后再卖再退：这天不变，退的算在退的那天
        at(sell(2000), day.atTime(21, 0));
        var refund = host.post("/biz/store-orders/refunds", Map.of("storeOrderNo", sold, "amountMinor", 1000,
                "reason", "退一件", "requestKey", host.key()), staff, host.key());
        assertThat(sql.update("UPDATE ord_payment SET received_at=? WHERE store_order_no=? AND purpose='REFUND'",
                day.plusDays(1).atTime(5, 0), sold)).as(refund.toString()).isOne();
        assertThat(reportOf(day).path("posSales")).isEqualTo(pos(2, 9000, 0));
        assertThat(reportOf(day.plusDays(1)).path("posSales")).isEqualTo(pos(0, 0, 1000));
    }

    private String sell(long amount) throws Exception {
        String order = host.post("/biz/store-orders", Map.of("clientOrderNo", host.key(), "channel", "POS",
                "currency", "TWD", "lines", List.of(Map.of("kind", "CUSTOM", "name", "罐头", "quantity", 1,
                        "unitPriceMinor", amount))), staff, host.key()).path("storeOrderNo").asString();
        collect(order, amount);
        return order;
    }

    /** 把这张单的收款挪到那个时刻（UTC，门店时区也是 UTC） */
    private void at(String order, LocalDateTime moment) {
        assertThat(sql.update("UPDATE ord_payment SET received_at=? WHERE store_order_no=? AND purpose='PAY'",
                moment, order)).isOne();
    }

    private JsonNode pos(long count, long collected, long refunded) {
        return json.readTree("{\"count\":%d,\"collectedMinor\":%d,\"refundedMinor\":%d}"
                .formatted(count, collected, refunded));
    }

    private JsonNode reportOf(LocalDate day) throws Exception {
        return host.post("/biz/x/food/business-day/report/get", Map.of("businessDate", day.toString(), "currency", "TWD"),
                staff, host.key());
    }
}

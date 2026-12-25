package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Kind;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Method;
import ai.neargo.shop.trade.service.MerchantOrderService;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 先吃后付的附加费整链：整桌结帐时算一次。功能缺省关着（shop.food.fees.enabled），只在这个类里打开 */
@TestPropertySource(properties = "shop.food.fees.enabled=true")
class FoodPostpayFeeNativeIT extends FoodPayFlowNativeSupport {
    @Override
    String payPolicy() { return "POSTPAY"; }

    private static final long TABLE_FEE = 3000;
    private static final long TEA = 500;

    /** 送厨建点菜单：送厨三次只收一次 */
    @Test
    void feesAreChargedOnceAcrossThreeRounds() throws Exception {
        threeRoundsThenPay(true);
    }

    /** 「后付不建零售订单」打开：一样只收一次（原来会收三次） */
    @Test
    void feesAreChargedOnceWithoutRetailOrders() throws Exception {
        deferRetailOrder(true);
        try {
            threeRoundsThenPay(false);
        } finally {
            deferRetailOrder(false);
        }
    }

    /**
     * 固定服务费、按人收的茶位、不够低消的差额；送厨三次，付清，门店订单一项一行。
     *
     * @param served 菜都上完再结，付清后关桌；不建零售订单时出库是事后补的，这里不上菜
     */
    private void threeRoundsThenPay(boolean served) throws Exception {
        dropLegacyPartyChecks();
        var table = seat();
        long goods = 6 * dishPrice(), minimum = goods + 1000;
        chargeFee(table.check(), Kind.SERVICE, Method.FIXED, "TABLE", TABLE_FEE, null);
        chargeFee(table.check(), Kind.TEA, Method.PER_QUANTITY, "PERSON", TEA, null);
        chargeFee(table.check(), Kind.MINIMUM, Method.MINIMUM, "TABLE", minimum, null);
        var batches = new ArrayList<String>();
        for (int round = 0; round < 3; round++) {
            String batch = staffPlace(Map.of("checkNo", table.check()), Map.of("buyerNo", table.buyer().userNo()))
                    .path("batchNo").asString();
            batches.add(batch);
            toKitchen(batch);
            if (served) serveAll(batch);
        }
        long fee = TABLE_FEE + people(table.check()) * TEA + 1000;
        var shown = bill(table);
        assertThat(List.of(shown.path("goodsMinor").asLong(), shown.path("feeMinor").asLong(),
                shown.path("payableMinor").asLong())).containsExactly(goods, fee, goods + fee);
        assertThat(shown.has("feesUnknown")).isFalse();

        var settlement = host.post("/biz/x/food/checks/checkout", Map.of("checkNo", table.check()), staff, host.key());
        String order = settlement.path("storeOrderNo").asString();
        assertThat(settlement.path("dueMinor").asLong()).as("结帐与顾客看到的一致").isEqualTo(goods + fee);
        assertThat(tradeSql().queryForList("SELECT CONCAT(title,':',price,':',tax_class) FROM ord_item"
                + " WHERE store_order_no=? AND source_batch_no IS NULL ORDER BY price DESC", String.class,
                order)).containsExactlyInAnyOrder(
                        "服务费:" + TABLE_FEE + ":STANDARD", "茶位费:" + people(table.check()) * TEA + ":STANDARD",
                        "低消补差:1000:STANDARD");
        long daily = dailyTraded();
        if (served) assertThat(retailReported("ORDER_TABLE_FEE_AMOUNT", batches)).as("没付清不算").isZero();
        collect(order, goods + fee);
        assertThat(dailyTraded() - daily).as("零售日报的成交本来就是应收").isEqualTo(goods + fee);
        // 不建零售订单的批次，零售的报表来源还不认，见 TDD-餐饮后付不建零售单-C方案 §3.6
        if (served) {
            assertThat(retailReported("ORDER_TRANSACTED_AMOUNT", batches)).isEqualTo(goods);
            assertThat(retailReported("ORDER_TABLE_FEE_AMOUNT", batches)).as("收三批只算一次").isEqualTo(fee);
            assertThat(retailReported("ORDER_TABLE_FEE_AMOUNT", List.of(batches.getLast()))).as("归第一批的那天").isZero();
        }
        if (served) assertClosed(table.check());
        else assertThat(await("SETTLED", "SELECT status FROM fnb_settlement WHERE settlement_no=?",
                settlement.path("settlementNo").asString())).isEqualTo("SETTLED");
        // 付清后退一道菜：只退菜钱，附加费不退
        var refund = returnLine(batches.getLast(), foodLines(batches.getLast()).getLast(), "CANCEL").path("refund");
        assertThat(refund.path("amountMinor").asLong()).as(refund.toString()).isEqualTo(dishPrice());
    }

    /** 并桌：固定费只收留下那桌的一份，茶位照合并后的人数（用户 2026-12-24） */
    @Test
    void mergedTablesPayOneSetOfFees() throws Exception {
        dropLegacyPartyChecks();
        var from = seat();
        var into = seat();
        for (var table : List.of(from, into)) {
            chargeFee(table.check(), Kind.SERVICE, Method.FIXED, "TABLE", TABLE_FEE, null);
            chargeFee(table.check(), Kind.TEA, Method.PER_QUANTITY, "PERSON", TEA, null);
            toKitchen(staffPlace(Map.of("checkNo", table.check()), Map.of("buyerNo", table.buyer().userNo()))
                    .path("batchNo").asString());
        }
        int people = people(from.check()) + people(into.check());
        host.post("/biz/x/food/check/merge", Map.of("source", Map.of("checkNo", from.check(), "version",
                host.checkVersion(from.check())), "target", Map.of("checkNo", into.check(), "version",
                host.checkVersion(into.check())), "reason", "native merge"), staff, host.key());
        assertThat(people(into.check())).isEqualTo(people);
        assertThat(bill(into).path("feeMinor").asLong()).isEqualTo(TABLE_FEE + people * TEA);
    }

    /** 零售日报（{@code /biz/report/daily} 的底数）今天的成交 */
    private long dailyTraded() {
        var today = BusinessCalendar.current().today();
        return context.getBean(MerchantOrderService.class).dailyStoreAggregates(today, today).stream()
                .filter(day -> STORE.equals(day.storeNo())).mapToLong(MerchantOrderService.DailyAgg::gmvMinor).sum();
    }

    private int people(String check) {
        return sql.queryForObject("SELECT party_size FROM " + ind("fnb_check") + " WHERE check_no=?", Integer.class,
                check);
    }
}

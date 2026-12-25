package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import ai.neargo.shop.food.service.DiningTransactionRecoveryService;
import ai.neargo.shop.spi.food.FoodOutboxRouting;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

/**
 * 先付堂食的菜上完，零售门店订单走不走得到完成（TDD-餐饮先付换桌与完成 §1）。
 * 退过一部分的，退掉的份数不用再交，剩下的上完就完成。
 */
class FoodPrepayCompletionNativeIT extends FoodPayFlowNativeSupport {
    @MockitoSpyBean IndustryFulfillmentPort fulfillment;
    @Autowired DiningTransactionRecoveryService recovery;

    @Override String payPolicy() { return "PREPAY"; }

    /** 最后一次「已上」时零售不通：恢复后一轮内完成，物料不多出 */
    @Test
    void aReportRetailMissedIsSentByTheNextRecoveryRound() throws Exception {
        var order = paid();
        for (String dish : List.of(order.first(), order.last())) cook(dish, order.batch());
        serve(order.batch(), order.first());
        var stock = ledgerOnHand();
        doThrow(new IllegalStateException("retail down")).when(fulfillment).fulfill(any(), any());
        assertThat(handover(order.batch(), order.last()).path("code").asInt()).isNotZero();
        ageHandovers(order.batch());
        recovery.recoverDue(100);
        assertThat(storeOrderStatus(order.storeOrder())).as("零售还不通").isEqualTo("WAIT_FULFILL");

        doCallRealMethod().when(fulfillment).fulfill(any(), any());
        recovery.recoverDue(100);
        assertThat(storeOrderStatus(order.storeOrder())).isEqualTo("COMPLETED");
        assertThat(reportedHandovers(order.batch())).isEqualTo(2);
        recovery.recoverDue(100);
        assertThat(ledgerOnHand()).isEqualByComparingTo(stock);
    }

    /** 零售那张单占着没处理完的售后时不收上菜回报：留着，处理完自动报上。餐饮自己的退款不占售后号，这里直接写上 */
    @Test
    void aReportWaitsForTheOpenAfterSale() throws Exception {
        var order = paid();
        for (String dish : List.of(order.first(), order.last())) cook(dish, order.batch());
        String afterSale = "UPDATE ord_store_order SET open_after_sale_no=? WHERE store_order_no=?";
        assertThat(sql.update(afterSale, "AS-NATIVE", order.storeOrder())).isEqualTo(1);
        assertThat(handover(order.batch(), order.first(), order.last()).path("code").asInt()).isNotZero();
        ageHandovers(order.batch());
        recovery.recoverDue(100);
        assertThat(reportedHandovers(order.batch())).isZero();
        assertThat(storeOrderStatus(order.storeOrder())).isEqualTo("WAIT_FULFILL");

        assertThat(sql.update(afterSale, null, order.storeOrder())).isEqualTo(1);
        recovery.recoverDue(100);
        assertThat(reportedHandovers(order.batch())).isEqualTo(1);
        assertThat(storeOrderStatus(order.storeOrder())).isEqualTo("COMPLETED");
    }

    /** 上过的一道没报成就退掉了，再上另一道：累计交接数比剩下的多，零售照收 */
    @Test
    void aDishReturnedAfterItsMissedReportStillCompletes() throws Exception {
        var order = paid();
        for (String dish : List.of(order.first(), order.last())) cook(dish, order.batch());
        doThrow(new IllegalStateException("retail down")).when(fulfillment).fulfill(any(), any());
        handover(order.batch(), order.first());
        doCallRealMethod().when(fulfillment).fulfill(any(), any());
        refunded(stopAndReturn(order.batch(), order.first()));
        serve(order.batch(), order.last());
        assertThat(storeOrderStatus(order.storeOrder())).isEqualTo("COMPLETED");
        assertThat(reportedHandovers(order.batch())).isEqualTo(2);
    }

    @Test
    void servedInTwoRoundsCompletesOnTheLastOne() throws Exception {
        var order = paid();
        cook(order.first(), order.batch());
        cook(order.last(), order.batch());
        serve(order.batch(), order.first());
        assertThat(storeOrderStatus(order.storeOrder())).as("还有一道没上").isEqualTo("WAIT_FULFILL");
        serve(order.batch(), order.last());
        assertThat(storeOrderStatus(order.storeOrder())).isEqualTo("COMPLETED");
    }

    /** 都上完、单已完成，客人再退一道 */
    @Test
    void aDishCanBeReturnedAfterTheOrderCompleted() throws Exception {
        var order = paid();
        for (String dish : List.of(order.first(), order.last())) cook(dish, order.batch());
        serve(order.batch(), order.first(), order.last());
        assertThat(storeOrderStatus(order.storeOrder())).isEqualTo("COMPLETED");
        refunded(stopAndReturn(order.batch(), order.last()));
    }

    /** 等叫的菜没叫起，单不完成；叫起做完上完才完成 */
    @Test
    void aHeldDishKeepsTheOrderOpenUntilItIsFiredAndServed() throws Exception {
        var order = paid();
        act(makeTask(order.last()), "hold");
        cook(order.first(), order.batch());
        serve(order.batch(), order.first());
        assertThat(storeOrderStatus(order.storeOrder())).isEqualTo("WAIT_FULFILL");
        act(makeTask(order.last()), "fire");
        cook(order.last(), order.batch());
        serve(order.batch(), order.last());
        assertThat(storeOrderStatus(order.storeOrder())).isEqualTo("COMPLETED");
    }

    /** 先退一道，剩下的上完 */
    @Test
    void returnedThenTheRestServed() throws Exception {
        var order = paid();
        cook(order.first(), order.batch());
        refunded(stopAndReturn(order.batch(), order.last()));
        serve(order.batch(), order.first());
        assertThat(storeOrderStatus(order.storeOrder())).isEqualTo("COMPLETED");
    }

    /** 先上一道，剩下的退掉：退款成功就收尾，不用再上菜 */
    @Test
    void servedThenTheRestReturned() throws Exception {
        var order = paid();
        cook(order.first(), order.batch());
        serve(order.batch(), order.first());
        refunded(stopAndReturn(order.batch(), order.last()));
        assertThat(storeOrderStatus(order.storeOrder())).isEqualTo("COMPLETED");
    }

    /** 缺货停做：厨房停做生成退菜，批准退款后把剩下的上完 */
    @Test
    void shortageStoppedThenTheRestServed() throws Exception {
        var order = paid();
        cook(order.first(), order.batch());
        act(makeTask(order.last()), "void");
        host.deliver(sql.queryForObject("SELECT event_no FROM sys_outbox WHERE event_type='DINING_SERVICE_EVENT'"
                + " AND payload LIKE ? AND payload LIKE '%VOID%' ORDER BY id DESC LIMIT 1", String.class,
                "%" + order.batch() + "%"), FoodOutboxRouting.SHORTAGE_RETURN_HANDLER);
        String returnNo = sql.queryForObject("SELECT return_no FROM fnb_return WHERE batch_no=?",
                String.class, order.batch());
        refunded(approve(host.ok("GET", "/biz/x/food/business-returns/" + returnNo, null, staff)));
        serve(order.batch(), order.first());
        assertThat(storeOrderStatus(order.storeOrder())).isEqualTo("COMPLETED");
    }

    /** 换菜 = 退旧的 + 另下一张新单：两张单各自完成 */
    @Test
    void exchangedDishCompletesOnItsOwnNewOrder() throws Exception {
        var old = paid();
        cook(old.first(), old.batch());
        refunded(stopAndReturn(old.batch(), old.last()));
        serve(old.batch(), old.first());
        var fresh = paid(old.tableNo());
        for (String dish : List.of(fresh.first(), fresh.last())) cook(dish, fresh.batch());
        serve(fresh.batch(), fresh.first(), fresh.last());
        assertThat(storeOrderStatus(fresh.storeOrder())).isEqualTo("COMPLETED");
        assertThat(storeOrderStatus(old.storeOrder())).isEqualTo("COMPLETED");
    }

    @Test
    void everythingReturnedEndsAsRefunded() throws Exception {
        var order = paid();
        for (String dish : List.of(order.first(), order.last())) refunded(stopAndReturn(order.batch(), dish));
        assertThat(storeOrderStatus(order.storeOrder())).isEqualTo("REFUNDED");
    }

    private record Paid(String batch, String storeOrder, String tableNo, String first, String last) { }

    private Paid paid() throws Exception {
        return paid(host.table(staff).path("tableNo").asString());
    }

    private Paid paid(String tableNo) throws Exception {
        var placed = staffPlace(Map.of(), Map.of("buyerNo", buyer().userNo(), "tableNo", tableNo));
        String batch = placed.path("batchNo").asString();
        String storeOrder = placed.path("subOrderNo").asString();
        collect(storeOrder, placed.path("amountMinor").asLong());
        acceptPaid(batch, storeOrder);
        var dishes = foodLines(batch);
        return new Paid(batch, storeOrder, tableNo, dishes.getFirst(), dishes.getLast());
    }

    private String makeTask(String dish) {
        return sql.queryForObject("SELECT MIN(task_no) FROM " + ind("fnb_kitchen_task")
                + " WHERE food_line_no=? AND task_role='MAKE'", String.class, dish);
    }

    private static void refunded(JsonNode result) {
        assertThat(result.path("refund").path("status").asString()).as(result.toString()).isEqualTo("SUCCEEDED");
    }
}

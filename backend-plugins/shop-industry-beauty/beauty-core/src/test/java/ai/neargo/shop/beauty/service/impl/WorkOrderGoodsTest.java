package ai.neargo.shop.beauty.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.beauty.dto.WorkOrderGoodsVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 随单买的商品：付没付由送审推出，改件数只动没出账的那一行。 */
class WorkOrderGoodsTest {
    private final AppointmentPersistence db =
            new AppointmentPersistence(null, null, null, null, JsonMapper.builder().build(), null, null);

    @Test
    void stateFollowsTheSubmissionThatCarriesTheLine() {
        var expected = Map.of(TradeState.PLACING, WorkOrderGoodsVO.UNPAID, TradeState.UNKNOWN, WorkOrderGoodsVO.UNPAID,
                TradeState.AWAITING_PAYMENT, WorkOrderGoodsVO.UNPAID, TradeState.CANCELLING, WorkOrderGoodsVO.UNPAID,
                TradeState.PAID, WorkOrderGoodsVO.PAID, TradeState.REFUNDED, WorkOrderGoodsVO.REFUNDED,
                TradeState.REJECTED, WorkOrderGoodsVO.UNBILLED, TradeState.CANCELLED, WorkOrderGoodsVO.UNBILLED);
        assertThat(expected.keySet()).containsExactlyInAnyOrderElementsOf(TradeState.ALL);
        var order = order(line("L1", "CREAM", 2), line("L2", "MASK", 1));
        expected.forEach((trade, state) -> assertThat(WorkOrderGoods.stated(db, order, List.of(sale(trade, "L1"))))
                .as(trade).extracting(WorkOrderGoods.Stated::state).containsExactly(state, WorkOrderGoodsVO.UNBILLED));
        // 取消过又重新出账：看还有效的那次
        assertThat(WorkOrderGoods.stated(db, order,
                List.of(sale(TradeState.PAID, "L1", "L2"), sale(TradeState.CANCELLED, "L1", "L2"))))
                .extracting(WorkOrderGoods.Stated::state).containsOnly(WorkOrderGoodsVO.PAID);
        assertThat(WorkOrderGoods.stated(db, new BtyWorkOrder(), List.of())).isEmpty();
    }

    @Test
    void changingTheQuantityLeavesPaidLinesAlone() {
        var order = order(line("L1", "CREAM", 2), line("L2", "MASK", 1), line("L3", "CREAM", 1));
        var goods = WorkOrderGoods.stated(db, order, List.of(sale(TradeState.PAID, "L1")));
        assertThat(WorkOrderItemServiceImpl.changed(goods, "CREAM", 4))
                .containsExactly(line("L1", "CREAM", 2), line("L2", "MASK", 1), line("L3", "CREAM", 4));
        assertThat(WorkOrderItemServiceImpl.changed(goods, "CREAM", 0))
                .containsExactly(line("L1", "CREAM", 2), line("L2", "MASK", 1));
        assertThat(WorkOrderItemServiceImpl.changed(goods, "SERUM", 0)).hasSize(3);
        assertThat(WorkOrderItemServiceImpl.changed(goods, "SERUM", 1)).hasSize(4).last()
                .satisfies(added -> assertThat(added.lineRef()).startsWith("BTGL"));
        // 付过的再买一件：另起一行，付过的那行不变
        var paidOnly = WorkOrderGoods.stated(db, order(line("L1", "CREAM", 2)), List.of(sale(TradeState.PAID, "L1")));
        assertThat(WorkOrderItemServiceImpl.changed(paidOnly, "CREAM", 1)).hasSize(2)
                .first().isEqualTo(line("L1", "CREAM", 2));
    }

    private BtyWorkOrder order(WorkOrderGoods.Line... lines) {
        var order = new BtyWorkOrder();
        order.setGoods(db.json.writeValueAsString(lines));
        return order;
    }

    private static WorkOrderGoods.Line line(String ref, String sku, int quantity) {
        return new WorkOrderGoods.Line(ref, sku, quantity);
    }

    private BtyServiceSubmission sale(String tradeState, String... lineRefs) {
        var lines = List.of(lineRefs).stream().map(ref -> line(ref, "SKU", 1)).toList();
        var row = new BtyServiceSubmission();
        row.setTradeState(tradeState);
        row.setRequestKeyHash("N");
        row.setFrozenCommand(db.json.writeValueAsString(new StoreSaleCheckout.Frozen(4, "N", "K", "R", "S",
                "A", 1, 1, "GUEST", null, List.of(), null, null, lines)));
        return row;
    }
}

package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.dto.WorkOrderGoodsVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;

/**
 * 工单上随单买的商品（{@code bty_work_order.goods}，TDD-美业随单买商品）。工单只记要什么、几件；付没付由带着这一行的送审推出，
 * 所以取消、被拒之后自动回到未出账，不用回写。
 */
final class WorkOrderGoods {
    private WorkOrderGoods() {}

    /** @param lineRef 行标识，也是零售订单行的 {@code source_batch_no}；重新出账不变 */
    record Line(String lineRef, String skuNo, int quantity) {}

    /** @param state 取值见 {@link WorkOrderGoodsVO} */
    record Stated(Line line, String state) {
        WorkOrderGoodsVO view() {
            return new WorkOrderGoodsVO(line.skuNo(), line.quantity(), state);
        }
    }

    /** 在调用者的行业库读或事务内：查这张工单的送审，推出每行的状态。没有商品的工单不多查。 */
    static List<Stated> read(AppointmentPersistence db, BeautyMappers.ServiceSubmissionMapper submissions,
            BtyWorkOrder order) {
        return order.getGoods() == null ? List.of() : stated(db, order, submissions.selectBilledForWorkOrder(
                order.getEntityNo(), order.getStoreNo(), order.getWorkOrderNo()));
    }

    /** @param rows 这张工单的送审行；被拒、已取消的不算数 */
    static List<Stated> stated(AppointmentPersistence db, BtyWorkOrder order, Collection<BtyServiceSubmission> rows) {
        if (order.getGoods() == null) return List.of();
        var states = new HashMap<String, String>();
        for (var row : rows) {
            String state = state(row.getTradeState());
            if (state == null) continue;
            StoreSaleCheckout.frozen(db, row).goods().forEach(line -> states.put(line.lineRef(), state));
        }
        return List.of(db.json.readValue(order.getGoods(), Line[].class)).stream()
                .map(line -> new Stated(line, states.getOrDefault(line.lineRef(), WorkOrderGoodsVO.UNBILLED)))
                .toList();
    }

    /** 送审的交易进度对商品意味着什么；不占着商品的（被拒、已取消）为空。 */
    private static String state(String tradeState) {
        if (TradeState.PAID.equals(tradeState)) return WorkOrderGoodsVO.PAID;
        if (TradeState.REFUNDED.equals(tradeState)) return WorkOrderGoodsVO.REFUNDED;
        return TradeState.ACTIVE.contains(tradeState) ? WorkOrderGoodsVO.UNPAID : null;
    }

    static List<Line> unbilled(List<Stated> goods) {
        return goods.stream().filter(row -> WorkOrderGoodsVO.UNBILLED.equals(row.state())).map(Stated::line).toList();
    }
}

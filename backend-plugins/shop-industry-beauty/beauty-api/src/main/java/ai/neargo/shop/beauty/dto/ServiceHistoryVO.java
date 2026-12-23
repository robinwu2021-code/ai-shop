package ai.neargo.shop.beauty.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 顾客做过的服务，一行是一张服务单（TDD-美业当日概览与服务历史）。
 *
 * @param openedAt 开单，也就是到店的时间；开始与结束没到那一步时为空
 * @param orders 这张服务单的付款，含预约时线上付的；没有看金额的权限时为空
 */
public record ServiceHistoryVO(String workOrderNo, String appointmentNo, String storeNo, String status,
        Instant openedAt, Instant startedAt, Instant finishedAt, List<Item> items, List<Order> orders) {

    /** @param personnelNos 实际做这一项的技师；顾客看时为空 */
    public record Item(String skuNo, String status, BigDecimal qty, BigDecimal doneQty, Instant startedAt,
            Instant finishedAt, List<String> personnelNos) {}

    /** 零售门店订单。零售暂时查不到时只有单号与已知的已付金额。 */
    public record Order(String storeOrderNo, String status, String currency, Long totalMinor, Long paidMinor,
            Long refundedMinor) {}
}

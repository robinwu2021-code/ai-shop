package ai.neargo.shop.beauty.dto;

import java.time.Instant;

/**
 * 收退款异常待办的一条（TDD-美业收退款异常待办）：由现有状态查出来，处理好了自己消失。
 *
 * @param kind          {@link #PAID_UNUSED} 收了款没用上；{@link #REFUND_UNSETTLED} 退了款没收尾
 * @param appointmentNo 有预约才给
 * @param workOrderNo   已开单才给
 * @param currency      与两项金额一起取自零售那张单；零售暂时查不到时三项都为空
 * @param slotStartAt   还占着的时段，只有 {@link #REFUND_UNSETTLED} 且时段没放出来时有
 * @param observedAt    系统最近一次核对的时刻
 */
public record TradeExceptionVO(
        String kind,
        String storeOrderNo,
        String appointmentNo,
        String workOrderNo,
        String currency,
        Long paidMinor,
        Long refundedMinor,
        Instant slotStartAt,
        Instant slotEndAt,
        Instant observedAt) {
    /** 门店订单已付，却没有对应到任何服务：由门店退款。 */
    public static final String PAID_UNUSED = "PAID_UNUSED";
    /** 退款已记下，时段、工单或预约还没收尾：系统在重试。 */
    public static final String REFUND_UNSETTLED = "REFUND_UNSETTLED";
}

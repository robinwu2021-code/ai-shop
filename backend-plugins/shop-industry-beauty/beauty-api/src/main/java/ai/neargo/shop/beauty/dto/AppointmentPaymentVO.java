package ai.neargo.shop.beauty.dto;

/**
 * 预约挂着的零售门店订单（H5 预约线上付，TDD-美业结账改走零售门店订单 AC12、AC14）：只读投影。
 * 交易进度是美业对零售订单的观察值；金额取自零售那张单，钱的真相在零售。
 *
 * @param storeOrderNo 门店订单号；还在建单、建单结果不明或被拒时为空
 * @param tradeState   PLACING / UNKNOWN / REJECTED / AWAITING_PAYMENT / CANCELLING / PAID / CANCELLED / REFUNDED
 * @param currency     币种；没有门店订单或零售暂时查不到时为空
 * @param dueMinor     应付（门店订单总额）；同上为空；看不了订单的人也为空
 * @param paidMinor    已收；同上取最近一次观察值
 */
public record AppointmentPaymentVO(String storeOrderNo, String tradeState, String currency, Long dueMinor,
        Long paidMinor) {
    /** 只留付没付，去掉金额：给看不了订单的人。 */
    public AppointmentPaymentVO withoutAmounts() {
        return new AppointmentPaymentVO(storeOrderNo, tradeState, currency, null, null);
    }
}

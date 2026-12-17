package ai.neargo.shop.trade.order.machine.payment;

/**
 * 支付单（ord_pay_group）状态。名字与库里的字符串逐字一致。
 * 外部渠道导入的单写 {@code WAIT_CHANNEL_PAY}：钱由外部平台收，不经这台状态机，故意不列在这里。
 */
public enum PaymentStatus {
    POINTS_PENDING, WAIT_PAY, WAIT_OFFLINE_PAY, PAID, CANCELLED, CLOSED
}

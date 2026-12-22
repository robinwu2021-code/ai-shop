package ai.neargo.shop.trade.order.machine.payment;

/** 支付单事件（完整方案 §2 P1–P6；P7 门店当面收齐，餐饮点餐 M9 步骤 7c）。 */
public enum PaymentEvent {
    PLACE, POINTS_STAGE, POINTS_READY, PAY_SUCCEEDED, OFFLINE_CONFIRMED, COUNTER_COLLECTED, CANCEL, PAY_TIMEOUT, LATE_PAY_SUCCEEDED
}

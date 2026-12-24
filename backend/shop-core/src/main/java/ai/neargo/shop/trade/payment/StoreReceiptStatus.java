package ai.neargo.shop.trade.payment;

/** 订单详情里一笔收款对外的状态（TDD-Pocket只读数据补充 §7.3） */
public enum StoreReceiptStatus {
    /** 已收 */
    RECEIVED,
    PARTIAL_REFUNDED,
    REFUNDED,
    /** 记错作废，没收过钱 */
    VOIDED,
    /** 异常收款：钱收到了，不算在这张单里，待退回 */
    ABNORMAL,
    /** 异常收款，已整笔退回 */
    RETURNED
}

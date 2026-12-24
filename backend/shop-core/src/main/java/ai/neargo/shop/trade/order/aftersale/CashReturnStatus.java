package ai.neargo.shop.trade.order.aftersale;

/** 售后要退的当面现金退了没有 */
public enum CashReturnStatus {
    /** 等店员确认退款，把现金退给顾客 */
    PENDING,
    /** 店员已经退了，记在他名下 */
    RETURNED
}

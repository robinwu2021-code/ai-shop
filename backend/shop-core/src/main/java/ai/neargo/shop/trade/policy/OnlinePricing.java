package ai.neargo.shop.trade.policy;

/** 线上下单的优惠怎么算：{@code shop.trade.online-pricing}（TDD-试算与报价统一 §6.7） */
public enum OnlinePricing {
    /** 线上原来的算法 */
    LEGACY,
    /** 按原来的算法下单，同时用统一入口算一遍，不一样的写日志 */
    COMPARE,
    /** 与柜台同一个入口 {@code OrderBenefitPort}，建单落一套报价 */
    UNIFIED
}

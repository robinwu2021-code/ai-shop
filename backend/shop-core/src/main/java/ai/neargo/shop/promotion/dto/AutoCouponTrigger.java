package ai.neargo.shop.promotion.dto;

/** 自动发券的三种规则。 */
public enum AutoCouponTrigger {
    /** 会员生日当天 */
    BIRTHDAY,
    /** 上次下单满 N 天没再来，一次沉睡发一次 */
    IDLE,
    /** 上次下单刚满 N 天，一次下单发一次 */
    REPURCHASE
}

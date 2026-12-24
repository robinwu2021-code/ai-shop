package ai.neargo.shop.promotion.dto;

/** 付清了的次卡为什么没发出去，记在 {@code ent_grant.reason_code}。 */
public enum TimesCardIssueReason {
    /** 订单没有买家，不知道发给谁 */
    NO_BUYER,
    /** 下单时这个规格没绑次卡定义，不知道发什么 */
    NO_CARD,
    /** 发的时候出错，会自动再试 */
    ISSUE_FAILED
}

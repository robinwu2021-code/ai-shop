package ai.neargo.shop.trade.order.aftersale;

/** 店员现在为什么不能同意或确认这张售后的退款；给端上区分用，文案由端上写 */
public enum StaffRefundBlock {
    /** 统一退款没有开，新的售后退不出钱（{@code shop.trade.after-sale.unified-refund}） */
    REFUND_OFF,
    /** 退款正在办，等结果就行，不用再点 */
    REFUND_IN_PROGRESS,
    /** 旧执行退失败了，店员再点也不会重新退，要平台处理 */
    FORMER_REFUND_FAILED,
    /** 等买家把货寄回 */
    WAITING_RETURN,
    /** 平台正在裁决 */
    PLATFORM_DECIDING,
    /** 这一步不归店员：协商中、线下退款登记中 */
    NOT_STAFF_STEP,
    /** 换货不退钱 */
    EXCHANGE,
    /** 单里的次卡已经用过 */
    TIMES_CARD_USED,
    /** 已退款、已驳回或已关闭 */
    ENDED
}

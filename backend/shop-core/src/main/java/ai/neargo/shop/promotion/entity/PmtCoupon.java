package ai.neargo.shop.promotion.entity;

/** 券规则的取值。券存在 {@code ent_template} / {@code ent_instance}，这里只有它们用到的几组常量。 */
public final class PmtCoupon {

    private PmtCoupon() {
    }

    /** 现金：{@code benefitValue} 是面额（分） */
    public static final String CASH = "CASH";
    /** 折扣：{@code benefitValue} 是<b>万分比</b>，8500 = 八五折 */
    public static final String PERCENT = "PERCENT";
    /** 兑换：{@code benefitRef} 是兑换品。优惠金额记 0 —— 它减的不是钱 */
    public static final String GIFT = "GIFT";
    public static final String FREE_SHIP = "FREE_SHIP";

    public static final String SCOPE_ALL = "ALL";
    public static final String SCOPE_STORE = "STORE";
    public static final String SCOPE_CATEGORY = "CATEGORY";
    public static final String SCOPE_GOODS = "GOODS";

    public static final String ABSOLUTE = "ABSOLUTE";
    /** 领取后 N 天有效 —— 唤回券的标准形态（「给你 3 天，别再放着」） */
    public static final String RELATIVE = "RELATIVE";

    public static final String ISSUE_CENTER = "CENTER";
    public static final String ISSUE_TARGETED = "TARGETED";
    public static final String ISSUE_ACTIVITY = "ACTIVITY";

    /** 下单自动抵扣 */
    public static final String REDEEM_ORDER = "ORDER";
    /** 到店出示核销。<b>不参与下单算价</b> —— 一张券两条路一定会被用两次 */
    public static final String REDEEM_STORE_CODE = "STORE_CODE";

    public static final String ACTIVE = "ACTIVE";
    public static final String PAUSED = "PAUSED";
    public static final String ENDED = "ENDED";

    public static final String BY_PLATFORM = "PLATFORM";
    public static final String BY_MERCHANT = "MERCHANT";
}

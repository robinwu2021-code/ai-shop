package ai.neargo.shop.spi.marketing;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一个活动为什么用不上（TDD-收银读端补字段与小修 §2.11）。会员营销判的时候顺手给出，零售只透传，不重判。
 *
 * <p>随 {@code ACTIVITY_CHOICE_UNAVAILABLE}（40035）的 {@code data} 回给收银端；取值只在 {@link Reason} 一处登记。
 *
 * @param shortMinor 差多少金额到门槛，最小货币单位；只有金额门槛没到时有
 * @param shortQty   差几件到门槛；只有件数门槛没到时有
 */
public record ActivityRefusal(Reason reason, Long shortMinor, Integer shortQty) {

    public enum Reason {
        /** 已经结束或下架 */
        ENDED,
        /** 暂停了，或还没发布 */
        NOT_RUNNING,
        /** 还没开始，或不在每周的那几个时段里 */
        NOT_IN_PERIOD,
        /** 名额用完 */
        QUOTA_USED_UP,
        /** 预算不够这一单减的 */
        BUDGET_SHORT,
        /** 这一单没有顾客，而活动要看是谁 */
        MEMBER_REQUIRED,
        /** 选了会员，但他还没有顾客账号，而活动要看是谁、或要按人数次数 */
        MEMBER_ACCOUNT_REQUIRED,
        /** 这位顾客不在活动的人群里 */
        CUSTOMER_NOT_ELIGIBLE,
        /** 这位顾客已经用满每人的次数 */
        CUSTOMER_LIMIT_REACHED,
        /** 本店不参加 */
        STORE_NOT_INCLUDED,
        /** 车里没有参加活动的货 */
        GOODS_NOT_ELIGIBLE,
        /** 金额或件数没到门槛 */
        THRESHOLD_NOT_MET,
        /** 能参加的货，价已经不高于活动价，或减不到能收的最小一笔 */
        NO_REDUCTION,
        /** 能参加的行，店员都改过价，不再给单品优惠 */
        LINES_REPRICED,
        /** 能参加的行已经享受别的单品优惠，剩下的不够用它 */
        LINES_HAVE_ITEM_OFFER,
        /** 与已选的另一个整单活动不同用，一单至多一个；与报价里 {@code unavailable[].reason} 同一个词 */
        EXCLUSIVE,
        /** 活动还能用，但减的金额与报价时不同了 */
        AMOUNT_CHANGED,
        /** 分不清 */
        UNKNOWN
    }

    public static ActivityRefusal of(Reason reason) {
        return new ActivityRefusal(reason, null, null);
    }

    public static ActivityRefusal amountShort(long minor) {
        return new ActivityRefusal(Reason.THRESHOLD_NOT_MET, minor, null);
    }

    public static ActivityRefusal quantityShort(int quantity) {
        return new ActivityRefusal(Reason.THRESHOLD_NOT_MET, null, quantity);
    }

    /** 同一个「差多少」，换一个原因 */
    public ActivityRefusal because(Reason other) {
        return new ActivityRefusal(other, shortMinor, shortQty);
    }

    /** 错误出参里的一条；没有的数不给键 */
    public Map<String, Object> details(String activityNo) {
        var out = new LinkedHashMap<String, Object>();
        out.put("activityNo", activityNo);
        out.put("reason", reason.name());
        if (shortMinor != null) out.put("shortMinor", shortMinor);
        if (shortQty != null) out.put("shortQty", shortQty);
        return out;
    }
}

package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * 一桌结帐选的会员、活动、券（TDD-行业结账用活动和券 §2.3）与人工折扣；都可空，金额由服务端算。
 *
 * @param activityMode {@code AUTO} 自动带出 / {@code EXPLICIT} 只用 {@code activityNos} / {@code NONE} 不用；
 *                     空 = 有 {@code activityNos} 按点名，没有就不用
 * @param couponNo     顾客持有的那张券的号，要同时给会员号
 * @param manual       人工折扣，不能和券一起用
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DiningCheckoutBenefit(String memberNo, String activityMode, List<String> activityNos,
        String couponNo, DiningManualDiscount manual) {

    public DiningCheckoutBenefit(String memberNo, String activityMode, List<String> activityNos, String couponNo) {
        this(memberNo, activityMode, activityNos, couponNo, null);
    }

    /** 什么都没选时为空：与不带这些字段的旧请求是同一件事 */
    public static DiningCheckoutBenefit of(String memberNo, String activityMode, List<String> activityNos,
            String couponNo, DiningManualDiscount manual) {
        var named = activityNos == null || activityNos.isEmpty() ? null : List.copyOf(activityNos);
        return memberNo == null && activityMode == null && named == null && couponNo == null && manual == null ? null
                : new DiningCheckoutBenefit(memberNo, activityMode, named, couponNo, manual);
    }
}

package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 店员下单时能不能给人工折扣（零售-先付单用活动券与整单折扣 §3）。报价里没有人工折扣就用不到。
 * 不算进请求摘要：重送时可以换一张授权单。
 *
 * @param reprice     调用方已核过操作人自己有改价权限
 * @param grantNo     没有权限时带的店长授权单
 * @param requesterNo 申请授权的员工号（{@code mch_account_no}），有授权单时必带
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DiningPlaceAuthority(boolean reprice, String grantNo, String requesterNo) {
    /** 不能给折扣；没说清楚就当作这一种 */
    public static final DiningPlaceAuthority NONE = new DiningPlaceAuthority(false, null, null);
    /** 操作人自己能改价 */
    public static final DiningPlaceAuthority REPRICE = new DiningPlaceAuthority(true, null, null);
}

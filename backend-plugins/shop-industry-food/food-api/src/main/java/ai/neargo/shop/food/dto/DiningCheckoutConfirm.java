package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 店员按下结帐时确认的事；都可空，不影响算价，也不算进请求摘要（重送时可以换一张授权单）。
 *
 * @param expectedDueMinor 在试算里看到的应收，空 = 不核对
 * @param grantNo          打折用的店长授权单；空 = 调用方已核过操作人自己能打折
 * @param requesterNo      申请授权的员工号（{@code mch_account_no}），有授权单时必带
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DiningCheckoutConfirm(Long expectedDueMinor, String grantNo, String requesterNo) {
    /** 只核对应收 */
    public static DiningCheckoutConfirm due(long expectedDueMinor) {
        return new DiningCheckoutConfirm(expectedDueMinor, null, null);
    }
}

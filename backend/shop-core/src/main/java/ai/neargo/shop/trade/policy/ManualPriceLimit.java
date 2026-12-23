package ai.neargo.shop.trade.policy;

import ai.neargo.shop.trade.entity.OrdManualPricePolicy;
import java.math.BigInteger;

/** 一笔整单改价过不过门店配置的限额（{@code ord_manual_price_policy}）；只判断，不查权限、不送审。 */
public enum ManualPriceLimit {
    /** 直接生效 */
    DIRECT,
    /** 送店主审批 */
    NEEDS_APPROVAL,
    /** 超过这家店允许的最多减额，或实付低于最低比例：店主也不能过 */
    REJECTED;

    /**
     * @param base 减之前的金额
     * @param owner 是不是店主本人提出的
     */
    public static ManualPriceLimit judge(OrdManualPricePolicy policy, long discount, long base, boolean owner) {
        if (!Boolean.TRUE.equals(policy.getEnabled()) || discount <= 0 || discount > policy.getMaxLimitMinor()
                || BigInteger.valueOf(base - discount).multiply(BigInteger.valueOf(10_000)).compareTo(
                        BigInteger.valueOf(base).multiply(BigInteger.valueOf(policy.getMinPayableRateBp()))) < 0)
            return REJECTED;
        return owner || discount <= policy.getSelfLimitMinor() ? DIRECT : NEEDS_APPROVAL;
    }
}

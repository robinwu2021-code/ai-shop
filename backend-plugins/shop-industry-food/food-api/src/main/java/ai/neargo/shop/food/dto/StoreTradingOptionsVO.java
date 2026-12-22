package ai.neargo.shop.food.dto;

/** 一家店当前的交易开关；{@code payPolicy} 只读，由商家设定，先付堂食要它是 {@code PREPAY} 才用得上。 */
public record StoreTradingOptionsVO(String entityNo, String storeNo, String payPolicy, boolean prepayDineIn,
        int prepayDiningMinutes, boolean postpayDeferRetailOrder, long version) {
    public static StoreTradingOptionsVO of(String entityNo, String storeNo, StoreOperationPolicyResultVO policy) {
        var capabilities = policy.capabilities();
        return new StoreTradingOptionsVO(entityNo, storeNo, policy.payPolicy(),
                capabilities.contains(StoreTradingOptions.PREPAY_DINE_IN),
                StoreTradingOptions.prepayDiningMinutes(capabilities),
                capabilities.contains(StoreTradingOptions.POSTPAY_DEFER_RETAIL_ORDER), policy.version());
    }
}

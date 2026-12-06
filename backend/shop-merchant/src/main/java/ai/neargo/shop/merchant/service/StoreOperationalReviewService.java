package ai.neargo.shop.merchant.service;

/** Store operating admission, independent of legal qualification and payment onboarding. */
public interface StoreOperationalReviewService {
    record ReviewVO(String storeNo, String status, String review, String source, String orderNo, Long decidedAt, Long submittedAt) {}
    ReviewVO read(String storeNo);
    ReviewVO submit(String storeNo);
    /**
     * 建店后立即送审（台湾 P0 S1a，T18）：新店进入 PENDING_OPEN + PENDING，等方案订单履约时
     * {@link #activatePaid} 开通。只动从未送审的新店（ACTIVE 且 review 为空），加入调用方事务。
     */
    ReviewVO submitCreated(String entityNo, String storeNo);
    ReviewVO decide(String storeNo, boolean approved, String reason);
    /** Trusted paid-fulfillment boundary; joins the caller transaction. */
    void activatePaid(String tenantNo, String entityNo, String storeNo, String model, String orderNo, long purchasedAt, long at);
}

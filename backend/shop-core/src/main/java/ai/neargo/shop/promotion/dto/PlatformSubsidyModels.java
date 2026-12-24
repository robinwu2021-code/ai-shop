package ai.neargo.shop.promotion.dto;

import java.time.LocalDateTime;
import java.util.Collection;

/** 平台补贴明细的查询与结果。 */
public final class PlatformSubsidyModels {

    private PlatformSubsidyModels() {
    }

    /** 各项为空表示不按它筛 */
    public record Filter(String entityNo, String storeOrderNo, String activityNo, String status) {
    }

    /** @param stores 看得到的门店；为空表示不限 */
    public record MerchantScope(String entityNo, Collection<String> stores) {
    }

    /**
     * @param entryKind     ACCRUAL 应补 / REVERSAL 冲回
     * @param sourceType    ACTIVITY 平台活动 / COUPON 平台券
     * @param subsidyAmount 最小货币单位，冲回为负
     * @param occurredAt    UTC
     * @param status        PENDING 待进结算 / SENT 已送结算 / HELD 线下单，不随结算单
     */
    public record SubsidyVO(String entryNo, String entryKind, String storeOrderNo, String entityNo, String storeNo,
                            String sourceType, String sourceNo, String title, String refundNo, long subsidyAmount,
                            String currency, LocalDateTime occurredAt, String status, LocalDateTime sentAt) {
    }

    /** 一轮送账的结果 */
    public record Dispatched(int sent, int failed) {
    }
}

package ai.neargo.shop.spi.settle;

import java.time.LocalDateTime;

/** 营销 → 支付服务：把一条平台补贴明细交过去，进商家的结算单。 */
public interface PlatformSubsidySettlementPort {

    /** 正常返回表示对方已收下；按 {@code entryNo} 防重，同一条可以重复送。没收下一律抛异常。 */
    void submit(SubsidyEntry entry);

    /**
     * @param entryNo    明细号，幂等键
     * @param payGroupNo 合并支付单号，对方按它找到原来那笔收款和收款账户
     * @param sourceType {@code ACTIVITY} 平台活动 / {@code COUPON} 平台券
     * @param amount     最小货币单位；冲回为负
     * @param occurredAt 付清或冲回的时间，UTC
     */
    record SubsidyEntry(String tenantNo, String entryNo, String storeOrderNo, String payGroupNo, String entityNo,
                        String storeNo, String sourceType, String sourceNo, String title, String refundNo,
                        long amount, String currency, LocalDateTime occurredAt) {
    }
}

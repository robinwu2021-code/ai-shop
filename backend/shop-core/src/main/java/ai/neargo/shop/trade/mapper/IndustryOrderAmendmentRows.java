package ai.neargo.shop.trade.mapper;

import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.Reference;

import java.math.BigDecimal;

public final class IndustryOrderAmendmentRows {
    private IndustryOrderAmendmentRows() {}

    /** @param confirmed 已经算进应收，不会再变 */
    public record Journal(
            Long id,
            String tenantNo,
            String entityNo,
            String storeNo,
            String orderNo,
            String subOrderNo,
            String amendmentNo,
            String operationKey,
            String requestHash,
            String type,
            String sourceReturnNo,
            boolean confirmed,
            String actorNo,
            String reason,
            String currency,
            long receivableDeltaMinor) {}

    public record Line(
            Long orderItemId,
            BigDecimal quantity,
            String disposition,
            long receivableReductionMinor,
            long netReductionMinor,
            long taxReductionMinor) {}

    public record FeeApplication(
            String quoteNo, String ruleNo, String revisionNo, String scopeNo, long feeMinor) {}

    public record FeeLine(Long orderItemId, long amountMinor) {}

    public record Applied(String amendmentNo, String requestHash, String type, long receivableDeltaMinor) {}

    /**
     * @param sourceReturnNo 行业的退菜单号；改费用没有
     * @param closed         记下就办完（改费用），不用等库存放回
     */
    public record Draft(
            Reference reference,
            String amendmentNo,
            String operationKey,
            String requestHash,
            String type,
            String sourceReturnNo,
            boolean closed,
            String actorNo,
            String reason,
            String currency,
            long receivableDeltaMinor,
            long netDeltaMinor,
            long taxDeltaMinor) {}
}

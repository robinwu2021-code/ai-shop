package ai.neargo.shop.beauty.dto;

/** 工单账单按币别的汇总；有来源的金额读不到时该币别不完整、各项为空，不当作零。 */
public record CurrencyBillVO(
        String currency,
        Long dueMinor,
        Long receivedMinor,
        Long refundedMinor,
        Long netReceivedMinor,
        Long outstandingMinor,
        boolean complete,
        String financialVerification) {}

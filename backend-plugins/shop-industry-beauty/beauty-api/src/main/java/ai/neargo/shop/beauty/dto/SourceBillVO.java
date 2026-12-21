package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Safe source workflow projection; observed allocation never grants execution authority.
 *
 * <p>末尾六项只在零售门店订单来源（{@code kind=STORE_SALE}，TDD-美业结账改走零售门店订单 AC8、AC17）上有，旧来源不输出
 * （序列化与原来逐字相同）：{@code storeOrderNo} 门店订单号、{@code status} 零售对外状态
 * （AWAITING_PAYMENT / PAID / CANCELLED / REFUNDED，取自零售）、{@code paidMinor} 零售已收、{@code tradeState} 送审行记的交易进度
 * （美业的观察值，可能落后于 {@code status}）、{@code unusedLines} 已付但没绑到任务的行（「已付未用」，没有则为空表）。
 * 这类来源的 {@code dueMinor} = 订单总额，{@code netReceivedMinor} = 实收；只有零售 {@code PAID}（或已全额退款）才算完整。
 */
public record SourceBillVO(
        String checkoutOperationNo,
        String orderNo,
        String sourceNo,
        String currency,
        Long dueMinor,
        Long receivedMinor,
        Long refundedMinor,
        Long netReceivedMinor,
        Long outstandingMinor,
        String amountScope,
        List<ReceiptSummaryVO> receipts,
        List<SubmissionTaskVO> tasks,
        SourceObservationVO observation,
        boolean complete,
        List<String> blockingReasons,
        String admissionKind,
        String financialVerification,
        ManualReceiptSummaryVO manualReceipt,
        Long manualDeclaredMinor,
        @JsonInclude(JsonInclude.Include.NON_NULL) String kind,
        @JsonInclude(JsonInclude.Include.NON_NULL) String storeOrderNo,
        @JsonInclude(JsonInclude.Include.NON_NULL) String status,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long paidMinor,
        @JsonInclude(JsonInclude.Include.NON_NULL) String tradeState,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<UnusedLineVO> unusedLines) {
    /** 来源类型：零售门店订单（柜台送审、H5 预约线上付建的门店销售单）。 */
    public static final String KIND_STORE_SALE = "STORE_SALE";

    /** 旧来源（资金来源、人工声明）的投影：没有零售门店订单的字段。 */
    public SourceBillVO(
            String checkoutOperationNo,
            String orderNo,
            String sourceNo,
            String currency,
            Long dueMinor,
            Long receivedMinor,
            Long refundedMinor,
            Long netReceivedMinor,
            Long outstandingMinor,
            String amountScope,
            List<ReceiptSummaryVO> receipts,
            List<SubmissionTaskVO> tasks,
            SourceObservationVO observation,
            boolean complete,
            List<String> blockingReasons,
            String admissionKind,
            String financialVerification,
            ManualReceiptSummaryVO manualReceipt,
            Long manualDeclaredMinor) {
        this(
                checkoutOperationNo,
                orderNo,
                sourceNo,
                currency,
                dueMinor,
                receivedMinor,
                refundedMinor,
                netReceivedMinor,
                outstandingMinor,
                amountScope,
                receipts,
                tasks,
                observation,
                complete,
                blockingReasons,
                admissionKind,
                financialVerification,
                manualReceipt,
                manualDeclaredMinor,
                null,
                null,
                null,
                null,
                null,
                null);
    }

    /** Retains the previous public constructor and funded projection defaults. */
    public SourceBillVO(
            String checkoutOperationNo,
            String orderNo,
            String sourceNo,
            String currency,
            Long dueMinor,
            Long receivedMinor,
            Long refundedMinor,
            Long netReceivedMinor,
            Long outstandingMinor,
            String amountScope,
            List<ReceiptSummaryVO> receipts,
            List<SubmissionTaskVO> tasks,
            SourceObservationVO observation,
            boolean complete,
            List<String> blockingReasons) {
        this(
                checkoutOperationNo,
                orderNo,
                sourceNo,
                currency,
                dueMinor,
                receivedMinor,
                refundedMinor,
                netReceivedMinor,
                outstandingMinor,
                amountScope,
                receipts,
                tasks,
                observation,
                complete,
                blockingReasons,
                "LEGACY_FUNDED",
                "VERIFIED_PAYMENT",
                null,
                null);
    }

    public SourceBillVO {
        receipts = List.copyOf(receipts);
        tasks = List.copyOf(tasks);
        blockingReasons = List.copyOf(blockingReasons);
        unusedLines = unusedLines == null ? null : List.copyOf(unusedLines);
    }
}

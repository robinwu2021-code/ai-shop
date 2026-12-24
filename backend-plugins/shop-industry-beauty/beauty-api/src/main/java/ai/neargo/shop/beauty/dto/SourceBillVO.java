package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 工单账单的一个来源 = 一张零售门店订单（TDD-美业结账改走零售门店订单 AC8、AC17），金额与状态取自零售。
 *
 * <p>{@code dueMinor} = 订单总额，{@code netReceivedMinor} = 实收 − 已退；只有零售 {@code PAID}（或已全额退款）才算完整。
 *
 * @param checkoutOperationNo 送审号
 * @param storeOrderNo 门店订单号；还在建单时没有
 * @param status 零售对外状态（AWAITING_PAYMENT / PAID / CANCELLED / REFUNDED）
 * @param paidMinor 零售已收，退款不减
 * @param tradeState 送审行记的交易进度（美业的观察值，可能落后于 {@code status}）
 * @param discountMinor 这张单减了多少（活动、券、改价），{@code dueMinor} 已扣掉它；没有优惠为空
 * @param paymentMethods 收款用过哪几种方式，先收的在前；还没收是空表，零售查不到或是旧版本为空
 * @param unusedLines 已付但没绑到任务的行（「已付未用」），没有则为空表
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
        List<SubmissionTaskVO> tasks,
        boolean complete,
        List<String> blockingReasons,
        String admissionKind,
        String financialVerification,
        String kind,
        @JsonInclude(JsonInclude.Include.NON_NULL) String storeOrderNo,
        @JsonInclude(JsonInclude.Include.NON_NULL) String status,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long paidMinor,
        String tradeState,
        List<UnusedLineVO> unusedLines,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long discountMinor,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<String> paymentMethods) {
    /** 来源类型：零售门店订单（柜台送审、H5 预约线上付建的门店销售单）。 */
    public static final String KIND_STORE_SALE = "STORE_SALE";

    public SourceBillVO {
        tasks = List.copyOf(tasks);
        blockingReasons = List.copyOf(blockingReasons);
        unusedLines = List.copyOf(unusedLines);
    }

    /** 没有优惠 */
    public SourceBillVO(String checkoutOperationNo, String orderNo, String sourceNo, String currency, Long dueMinor,
            Long receivedMinor, Long refundedMinor, Long netReceivedMinor, Long outstandingMinor, String amountScope,
            List<SubmissionTaskVO> tasks, boolean complete, List<String> blockingReasons, String admissionKind,
            String financialVerification, String kind, String storeOrderNo, String status, Long paidMinor,
            String tradeState, List<UnusedLineVO> unusedLines) {
        this(checkoutOperationNo, orderNo, sourceNo, currency, dueMinor, receivedMinor, refundedMinor,
                netReceivedMinor, outstandingMinor, amountScope, tasks, complete, blockingReasons, admissionKind,
                financialVerification, kind, storeOrderNo, status, paidMinor, tradeState, unusedLines, null, null);
    }
}

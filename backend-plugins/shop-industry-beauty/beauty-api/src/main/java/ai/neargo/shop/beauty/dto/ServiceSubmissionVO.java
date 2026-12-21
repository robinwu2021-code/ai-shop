package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.spi.trade.CheckoutPort;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort.CounterCheckoutQuote;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Safe source workflow projection; observed allocation never grants execution authority.
 *
 * <p>{@code tradeState}、{@code storeOrder} 只在零售门店订单送审（{@code STORE_SALE}）上有：送审行的交易进度与那张门店订单；
 * 旧送审不输出这两项（序列化与原来逐字相同）。
 */
public record ServiceSubmissionVO(
        String submissionNo,
        String workOrderNo,
        String action,
        long revision,
        long originalScopeRevision,
        long targetScopeRevision,
        String status,
        String phase,
        String checkoutOperationNo,
        CheckoutPort.CheckoutQuote quote,
        String orderNo,
        String subOrderNo,
        SourceObservationVO source,
        List<SubmissionTaskVO> tasks,
        String recoveryAction,
        List<String> blockingReasons,
        CounterCheckoutQuote counterQuote,
        @JsonInclude(JsonInclude.Include.NON_NULL) String tradeState,
        @JsonInclude(JsonInclude.Include.NON_NULL) StoreOrderVO storeOrder) {
    /** 旧送审的投影：没有交易进度与门店订单。 */
    public ServiceSubmissionVO(
            String submissionNo,
            String workOrderNo,
            String action,
            long revision,
            long originalScopeRevision,
            long targetScopeRevision,
            String status,
            String phase,
            String checkoutOperationNo,
            CheckoutPort.CheckoutQuote quote,
            String orderNo,
            String subOrderNo,
            SourceObservationVO source,
            List<SubmissionTaskVO> tasks,
            String recoveryAction,
            List<String> blockingReasons,
            CounterCheckoutQuote counterQuote) {
        this(
                submissionNo,
                workOrderNo,
                action,
                revision,
                originalScopeRevision,
                targetScopeRevision,
                status,
                phase,
                checkoutOperationNo,
                quote,
                orderNo,
                subOrderNo,
                source,
                tasks,
                recoveryAction,
                blockingReasons,
                counterQuote,
                null,
                null);
    }

    /** Retains the previous public constructor and funded projection defaults. */
    public ServiceSubmissionVO(
            String submissionNo,
            String workOrderNo,
            String action,
            long revision,
            long originalScopeRevision,
            long targetScopeRevision,
            String status,
            String phase,
            String checkoutOperationNo,
            CheckoutPort.CheckoutQuote quote,
            String orderNo,
            String subOrderNo,
            SourceObservationVO source,
            List<SubmissionTaskVO> tasks,
            String recoveryAction,
            List<String> blockingReasons) {
        this(
                submissionNo,
                workOrderNo,
                action,
                revision,
                originalScopeRevision,
                targetScopeRevision,
                status,
                phase,
                checkoutOperationNo,
                quote,
                orderNo,
                subOrderNo,
                source,
                tasks,
                recoveryAction,
                blockingReasons,
                null);
    }

    public ServiceSubmissionVO {
        tasks = List.copyOf(tasks);
        blockingReasons = List.copyOf(blockingReasons);
    }
}

package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 送审投影（TDD-美业结账改走零售门店订单）：一次送审一张零售门店订单。
 *
 * @param action {@link #STORE_SALE} 或 {@link #APPOINTMENT_PREPAY}
 * @param tradeState 送审行记的交易进度（美业的观察值，钱的真相在零售）
 * @param storeOrder 那张门店订单的现状；还在建单时没有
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
        List<SubmissionTaskVO> tasks,
        String recoveryAction,
        List<String> blockingReasons,
        String tradeState,
        @JsonInclude(JsonInclude.Include.NON_NULL) StoreOrderVO storeOrder) {
    /** 柜台送审：一次送审 = 一张零售门店订单。 */
    public static final String STORE_SALE = "STORE_SALE";
    /** H5 预约线上付：预约即建门店订单。 */
    public static final String APPOINTMENT_PREPAY = "APPOINTMENT_PREPAY";

    public ServiceSubmissionVO {
        tasks = List.copyOf(tasks);
        blockingReasons = List.copyOf(blockingReasons);
    }
}

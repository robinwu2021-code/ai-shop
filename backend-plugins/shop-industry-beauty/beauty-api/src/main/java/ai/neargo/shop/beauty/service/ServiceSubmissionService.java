package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.CheckoutQuoteVO;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

/** 工单送审：一次送审建一张零售门店订单；结果不明的由同键重送或恢复任务续做。 */
public interface ServiceSubmissionService {
    ServiceSubmissionVO submitForWorkOrder(
            String entityNo,
            String currentStoreNo,
            String actorNo,
            String workOrderNo,
            SubmitServicesReq req,
            String idempotencyKey);

    /** 收款前的只读试算，见 {@link CheckoutQuoteVO}；独立部署的远程实现还没接，按「暂不支持」拒绝。 */
    default CheckoutQuoteVO quoteForWorkOrder(String entityNo, String currentStoreNo, String actorNo,
            String workOrderNo, SubmitServicesReq req) {
        throw BizException.of(ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION);
    }

    ServiceSubmissionVO getSubmission(
            String entityNo, String currentStoreNo, String actorNo, String submissionNo);
}

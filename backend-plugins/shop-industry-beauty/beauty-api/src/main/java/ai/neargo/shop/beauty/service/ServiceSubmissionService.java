package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;

/** 工单送审：一次送审建一张零售门店订单；结果不明的由同键重送或恢复任务续做。 */
public interface ServiceSubmissionService {
    ServiceSubmissionVO submitForWorkOrder(
            String entityNo,
            String currentStoreNo,
            String actorNo,
            String workOrderNo,
            SubmitServicesReq req,
            String idempotencyKey);

    ServiceSubmissionVO getSubmission(
            String entityNo, String currentStoreNo, String actorNo, String submissionNo);
}

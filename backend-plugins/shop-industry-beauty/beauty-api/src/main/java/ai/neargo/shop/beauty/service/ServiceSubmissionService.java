package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.CheckoutQuoteVO;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import java.util.List;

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

    /** 这张服务单还在进行的结账：建单中、结果不明、待付、取消中，连同没建成的预约线上付；付清和了结的不在里面。远程实现还没接。 */
    default List<ServiceSubmissionVO> listActive(String entityNo, String currentStoreNo, String actorNo,
            String workOrderNo) {
        throw BizException.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
    }

    /** 接着做一次结账：结果不明的用原来的单号再建，不会多出一张；已建好的只回现状。谁都能接，不看原来是谁、哪台机器。远程实现还没接。 */
    default ServiceSubmissionVO resume(String entityNo, String currentStoreNo, String actorNo, String submissionNo) {
        throw BizException.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
    }

    ServiceSubmissionVO getSubmission(
            String entityNo, String currentStoreNo, String actorNo, String submissionNo);
}

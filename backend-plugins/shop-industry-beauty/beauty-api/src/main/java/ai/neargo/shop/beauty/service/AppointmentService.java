package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.AppointmentChangePreviewVO;
import ai.neargo.shop.beauty.dto.AppointmentDetailVO;
import ai.neargo.shop.beauty.dto.AppointmentPreviewVO;
import ai.neargo.shop.beauty.dto.AppointmentQuery;
import ai.neargo.shop.beauty.dto.AppointmentSummaryVO;
import ai.neargo.shop.beauty.dto.AppointmentVO;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.CancellationVO;
import ai.neargo.shop.beauty.dto.ChangeAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.MyAppointmentDetailVO;
import ai.neargo.shop.beauty.dto.MyAppointmentQuery;
import ai.neargo.shop.beauty.dto.MyAppointmentVO;
import ai.neargo.shop.beauty.dto.NoShowVO;
import ai.neargo.shop.beauty.dto.OpenAppointmentWorkOrderReq;
import ai.neargo.shop.beauty.dto.PreviewAppointmentChangeReq;
import ai.neargo.shop.beauty.dto.PreviewAppointmentReq;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentChangeReq;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentReq;
import ai.neargo.shop.beauty.dto.RecordNoShowReq;
import ai.neargo.shop.beauty.dto.RegisterAppointmentCustomerReq;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;

/** Current authenticated scope is verified for every appointment operation. */
public interface AppointmentService {
    /** Every deployment must delegate opening to the same delivered reception owner contract. */
    WorkOrderVO openWorkOrderFromAppointment(
            String entityNo,
            String currentStoreNo,
            String actorNo,
            String appointmentNo,
            OpenAppointmentWorkOrderReq req,
            String idempotencyKey);

    AppointmentPreviewVO previewAppointment(String entityNo, String currentStoreNo, String actorNo,
            PreviewAppointmentReq req);
    AppointmentVO createAppointment(String entityNo, String currentStoreNo, String actorNo, CreateAppointmentReq
            req, String idempotencyKey);
    PageData<AppointmentSummaryVO> listAppointments(String entityNo, String currentStoreNo, String actorNo,
            AppointmentQuery query);
    AppointmentDetailVO getAppointment(String entityNo, String currentStoreNo, String actorNo, String appointmentNo);
    /** 给没登记顾客、还没开单的预约补登记，返回最新详情；独立部署的远程实现还没接。 */
    default AppointmentDetailVO registerCustomer(String entityNo, String currentStoreNo, String actorNo,
            RegisterAppointmentCustomerReq req) {
        throw BizException.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
    }
    AppointmentChangePreviewVO previewAppointmentChange(String entityNo, String currentStoreNo, String actorNo,
            String appointmentNo, PreviewAppointmentChangeReq req);
    AppointmentVO changeAppointment(String entityNo, String currentStoreNo, String actorNo, String appointmentNo,
            ChangeAppointmentReq req, String idempotencyKey);
    CancellationVO cancelAppointment(String entityNo, String currentStoreNo, String actorNo, String appointmentNo,
            CancelAppointmentReq req, String idempotencyKey);
    NoShowVO recordNoShow(String entityNo, String currentStoreNo, String actorNo, String appointmentNo,
            RecordNoShowReq req, String idempotencyKey);
    AppointmentPreviewVO previewMyAppointment(String userNo, PreviewMyAppointmentReq req);
    MyAppointmentVO createMyAppointment(String userNo, CreateMyAppointmentReq req, String idempotencyKey);
    PageData<MyAppointmentVO> listMyAppointments(String userNo, MyAppointmentQuery query);
    MyAppointmentDetailVO getMyAppointment(String userNo, String appointmentNo);
    AppointmentChangePreviewVO previewMyAppointmentChange(String userNo, String appointmentNo,
            PreviewMyAppointmentChangeReq req);
    MyAppointmentVO changeMyAppointment(String userNo, String appointmentNo, ChangeAppointmentReq req, String
            idempotencyKey);
    CancellationVO cancelMyAppointment(String userNo, String appointmentNo, CancelAppointmentReq req, String
            idempotencyKey);

    /**
     * 本人预约的付款链接（H5 线上付，TDD-美业结账改走零售门店订单 AC13、规则 10）：没建门店订单先建（幂等），再向零售要
     * near-pay 付款链接；同一请求键回同一条。已付回 10409 {@code ALREADY_PAID}。
     */
    ai.neargo.shop.beauty.dto.AppointmentPaymentLinkVO payMyAppointment(String userNo, String appointmentNo,
            String idempotencyKey);
}

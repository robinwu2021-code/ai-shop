package ai.neargo.shop.beauty.api.mp;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.api.biz.NoIdBodies.AppointmentTarget;
import ai.neargo.shop.beauty.dto.AppointmentChangePreviewVO;
import ai.neargo.shop.beauty.dto.AppointmentPaymentLinkVO;
import ai.neargo.shop.beauty.dto.AppointmentPreviewVO;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.CancellationVO;
import ai.neargo.shop.beauty.dto.ChangeAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.MyAppointmentDetailVO;
import ai.neargo.shop.beauty.dto.MyAppointmentQuery;
import ai.neargo.shop.beauty.dto.MyAppointmentVO;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentChangeReq;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentReq;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Public ingress derives scope and identity exclusively from the current authenticated context. */
@RestController("beautyMpAppointmentController")
@Validated
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/mp/x/beauty")
public class MpAppointmentController {
    private final ObjectProvider<AppointmentService> appointmentService;
    public MpAppointmentController(ObjectProvider<AppointmentService> appointmentService) {
        this.appointmentService = appointmentService;
    }

    /** previewMyAppointment retains the approved public contract and delegates business authorization. */
    @PostMapping("/appointment/preview")
    public AppointmentPreviewVO previewMyAppointment(@Valid @RequestBody PreviewMyAppointmentReq req) {
        requireConsumer();
        return appointmentService.getObject().previewMyAppointment(SecurityUtils.currentUserNo(), req);
    }

    /** createMyAppointment retains the approved public contract and delegates business authorization. */
    @PostMapping("/appointment/create")
    public MyAppointmentVO createMyAppointment(@Valid @RequestBody CreateMyAppointmentReq req,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        requireConsumer();
        return appointmentService.getObject().createMyAppointment(SecurityUtils.currentUserNo(), req, idempotencyKey);
    }

    /** listMyAppointments retains the approved public contract and delegates business authorization. */
    @GetMapping("/appointment/list")
    public PageData<MyAppointmentVO> listMyAppointments(@Valid @ModelAttribute MyAppointmentQuery query) {
        requireConsumer();
        return appointmentService.getObject().listMyAppointments(SecurityUtils.currentUserNo(), query);
    }

    /** getMyAppointment retains the approved public contract and delegates business authorization. */
    @GetMapping("/appointment/get")
    public MyAppointmentDetailVO getMyAppointment(@RequestParam @NotBlank @Size(max = 32) String appointmentNo) {
        requireConsumer();
        return appointmentService.getObject().getMyAppointment(SecurityUtils.currentUserNo(), appointmentNo);
    }

    /** previewMyAppointmentChange retains the approved public contract and delegates business authorization. */
    @PostMapping("/appointment/change/preview")
    public AppointmentChangePreviewVO previewMyAppointmentChange(@Valid @RequestBody AppointmentTarget<PreviewMyAppointmentChangeReq> req) {
        requireConsumer();
        return appointmentService.getObject().previewMyAppointmentChange(SecurityUtils.currentUserNo(),
                req.getAppointmentNo(), req.getBody());
    }

    /** changeMyAppointment retains the approved public contract and delegates business authorization. */
    @PostMapping("/appointment/change/create")
    public MyAppointmentVO changeMyAppointment(@Valid @RequestBody AppointmentTarget<ChangeAppointmentReq> req, @RequestHeader("Idempotency-Key") String idempotencyKey) {
        requireConsumer();
        return appointmentService.getObject().changeMyAppointment(SecurityUtils.currentUserNo(), req.getAppointmentNo(),
                req.getBody(), idempotencyKey);
    }

    /** cancelMyAppointment retains the approved public contract and delegates business authorization. */
    @PostMapping("/appointment/cancel")
    public CancellationVO cancelMyAppointment(@Valid @RequestBody AppointmentTarget<CancelAppointmentReq> req, @RequestHeader("Idempotency-Key") String idempotencyKey) {
        requireConsumer();
        return appointmentService.getObject().cancelMyAppointment(SecurityUtils.currentUserNo(), req.getAppointmentNo(),
                req.getBody(), idempotencyKey);
    }

    /**
     * 本人预约去付款（H5 线上付，TDD-美业结账改走零售门店订单 AC13）：没建门店订单先建，再要 near-pay 付款链接；
     * 同一 Idempotency-Key 回同一条。已付回 10409 {@code ALREADY_PAID}。
     */
    @PostMapping("/appointment/pay")
    public AppointmentPaymentLinkVO payMyAppointment(@Valid @RequestBody PayMyAppointmentReq req,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        requireConsumer();
        return appointmentService.getObject().payMyAppointment(SecurityUtils.currentUserNo(), req.appointmentNo(),
                idempotencyKey);
    }

    /** 编号在请求体（TDD-接口路径不带参数-全量 §0）。 */
    public record PayMyAppointmentReq(@NotBlank @Size(max = 32) String appointmentNo) { }

    private void requireConsumer() {
        var user = SecurityUtils.requireUser();
        if (!BeautyTenant.NO.equals(user.tenantNo()) || !"CONSUMER".equals(user.realm().name())
                || !"USR".equals(user.subjectKind().name())) { throw BizException.of(ErrorCode.FORBIDDEN); }
    }
}

package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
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
import ai.neargo.shop.beauty.dto.NoShowVO;
import ai.neargo.shop.beauty.dto.OpenAppointmentWorkOrderReq;
import ai.neargo.shop.beauty.dto.PreviewAppointmentChangeReq;
import ai.neargo.shop.beauty.dto.PreviewAppointmentReq;
import ai.neargo.shop.beauty.dto.RecordNoShowReq;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.api.biz.NoIdBodies.AppointmentTarget;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public ingress derives scope and identity exclusively from the current authenticated context.
 * 路径不放编号（09-API设计 §0.6）：查询用 {@code appointmentNo} 查询串，写操作把它放进 JSON body；
 * {@code /appointments/{appointmentNo}/…} 旧路径留给 pocket 旧版与 ai-shop-bapp，两端切换后删。
 */
@RestController("beautyBizAppointmentController")
@Validated
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/biz/x/beauty")
public class BizAppointmentController {
    private static final String STORE = BizContextFilter.STORE_HEADER;
    private final ObjectProvider<AppointmentService> appointmentService;
    private final ObjectProvider<StoreDirectoryPort> directories;
    public BizAppointmentController(ObjectProvider<AppointmentService> appointmentService,
            ObjectProvider<StoreDirectoryPort> directories) {
        this.appointmentService = appointmentService;
        this.directories = directories;
    }

    /** previewAppointment retains the approved public contract and delegates business authorization. */
    @PostMapping("/appointments/previews")
    public AppointmentPreviewVO previewAppointment(@Valid @RequestBody PreviewAppointmentReq req,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return appointmentService.getObject().previewAppointment(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), req);
    }

    /** createAppointment retains the approved public contract and delegates business authorization. */
    @PostMapping("/appointments")
    public AppointmentVO createAppointment(@Valid @RequestBody CreateAppointmentReq req,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return appointmentService.getObject().createAppointment(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), req, idempotencyKey);
    }

    /** listAppointments retains the approved public contract and delegates business authorization. */
    @GetMapping("/appointments")
    public PageData<AppointmentSummaryVO> listAppointments(@Valid @ModelAttribute AppointmentQuery query,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return appointmentService.getObject().listAppointments(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), query);
    }

    /** 预约详情：{@code GET /appointment?appointmentNo=}。 */
    @GetMapping("/appointment")
    public AppointmentDetailVO getAppointment(@RequestParam @NotBlank @Size(max = 32) String appointmentNo,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return appointmentService.getObject().getAppointment(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), appointmentNo);
    }

    /** 改约试算：body {@code {appointmentNo, …}}。 */
    @PostMapping("/appointment/changes/previews")
    public AppointmentChangePreviewVO previewAppointmentChange(
            @Valid @RequestBody AppointmentTarget<PreviewAppointmentChangeReq> req,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return previewChange(req.getAppointmentNo(), req.getBody(), requestedStore);
    }

    /** 改约：body {@code {appointmentNo, previewNo, expectedRevision, …}}。 */
    @PostMapping("/appointment/changes")
    public AppointmentVO changeAppointment(@Valid @RequestBody AppointmentTarget<ChangeAppointmentReq> req,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return change(req.getAppointmentNo(), req.getBody(), idempotencyKey, requestedStore);
    }

    /** 取消：body {@code {appointmentNo, expectedRevision, reason}}。 */
    @PostMapping("/appointment/cancellations")
    public CancellationVO cancelAppointment(@Valid @RequestBody AppointmentTarget<CancelAppointmentReq> req,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return cancel(req.getAppointmentNo(), req.getBody(), idempotencyKey, requestedStore);
    }

    /** 爽约：body {@code {appointmentNo, expectedRevision, reason, evidenceRef?}}。 */
    @PostMapping("/appointment/no-shows")
    public NoShowVO recordNoShow(@Valid @RequestBody AppointmentTarget<RecordNoShowReq> req,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return noShow(req.getAppointmentNo(), req.getBody(), idempotencyKey, requestedStore);
    }

    /** 由预约开工单：body {@code {appointmentNo, expectedRevision, assignments?, startAt?}}。 */
    @PostMapping("/appointment/work-orders")
    public WorkOrderVO openWorkOrderFromAppointment(
            @Valid @RequestBody AppointmentTarget<OpenAppointmentWorkOrderReq> req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return openWorkOrder(req.getAppointmentNo(), req.getBody(), idempotencyKey, requestedStore);
    }

    // ---- 旧路径（编号在路径里），弃用

    @Deprecated
    @GetMapping("/appointments/{appointmentNo}")
    public AppointmentDetailVO legacyGetAppointment(@PathVariable("appointmentNo") String appointmentNo,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return getAppointment(appointmentNo, requestedStore);
    }

    @Deprecated
    @PostMapping("/appointments/{appointmentNo}/changes/previews")
    public AppointmentChangePreviewVO legacyPreviewAppointmentChange(
            @PathVariable("appointmentNo") String appointmentNo,
            @Valid @RequestBody PreviewAppointmentChangeReq req,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return previewChange(appointmentNo, req, requestedStore);
    }

    @Deprecated
    @PostMapping("/appointments/{appointmentNo}/changes")
    public AppointmentVO legacyChangeAppointment(@PathVariable("appointmentNo") String appointmentNo,
            @Valid @RequestBody ChangeAppointmentReq req, @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return change(appointmentNo, req, idempotencyKey, requestedStore);
    }

    @Deprecated
    @PostMapping("/appointments/{appointmentNo}/cancellations")
    public CancellationVO legacyCancelAppointment(@PathVariable("appointmentNo") String appointmentNo,
            @Valid @RequestBody CancelAppointmentReq req, @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return cancel(appointmentNo, req, idempotencyKey, requestedStore);
    }

    @Deprecated
    @PostMapping("/appointments/{appointmentNo}/no-shows")
    public NoShowVO legacyRecordNoShow(@PathVariable("appointmentNo") String appointmentNo,
            @Valid @RequestBody RecordNoShowReq req, @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return noShow(appointmentNo, req, idempotencyKey, requestedStore);
    }

    @Deprecated
    @PostMapping("/appointments/{appointmentNo}/work-orders")
    public WorkOrderVO legacyOpenWorkOrderFromAppointment(
            @PathVariable("appointmentNo") @NotBlank @Size(max = 32) String appointmentNo,
            @Valid @RequestBody OpenAppointmentWorkOrderReq req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return openWorkOrder(appointmentNo, req, idempotencyKey, requestedStore);
    }

    // ---- 新旧路径共用

    private AppointmentChangePreviewVO previewChange(String appointmentNo, PreviewAppointmentChangeReq req,
            String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return appointmentService.getObject().previewAppointmentChange(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), appointmentNo, req);
    }

    private AppointmentVO change(String appointmentNo, ChangeAppointmentReq req, String key, String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return appointmentService.getObject().changeAppointment(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), appointmentNo, req, key);
    }

    private CancellationVO cancel(String appointmentNo, CancelAppointmentReq req, String key, String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return appointmentService.getObject().cancelAppointment(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), appointmentNo, req, key);
    }

    private NoShowVO noShow(String appointmentNo, RecordNoShowReq req, String key, String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return appointmentService.getObject().recordNoShow(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), appointmentNo, req, key);
    }

    /** Opening reuses the existing durable Service; the URL never creates a second business namespace. */
    private WorkOrderVO openWorkOrder(String appointmentNo, OpenAppointmentWorkOrderReq req, String key,
            String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return appointmentService.getObject().openWorkOrderFromAppointment(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), appointmentNo, req, key);
    }
}

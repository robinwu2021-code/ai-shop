package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.api.biz.NoIdBodies.WorkOrderTarget;
import ai.neargo.shop.beauty.api.biz.NoIdBodies.WorkOrderTaskTarget;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.OpenWorkOrderReq;
import ai.neargo.shop.beauty.dto.PrepareServiceTaskReq;
import ai.neargo.shop.beauty.dto.ServiceTaskPreparationVO;
import ai.neargo.shop.beauty.service.ServiceTaskPreparationService;
import org.springframework.beans.factory.annotation.Autowired;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.beauty.dto.WorkOrderBillVO;
import ai.neargo.shop.beauty.dto.WorkOrderDetailVO;
import ai.neargo.shop.beauty.dto.WorkOrderVO;
import ai.neargo.shop.beauty.service.WorkOrderService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Current authenticated identity and trusted store scope are the only authority passed to owners.
 */
@RestController("beautyBizWorkOrderController")
@Validated
@ConditionalOnBeautyWebEnabled
@Profile("api")
@RequestMapping("/biz/x/beauty")
public class BizWorkOrderController {
    private static final String STORE = BizContextFilter.STORE_HEADER;
    private final ObjectProvider<WorkOrderService> workOrderService;
    private ObjectProvider<ServiceTaskPreparationService> taskPreparations;

    @Autowired
    void setTaskPreparations(ObjectProvider<ServiceTaskPreparationService> taskPreparations) {
        this.taskPreparations = taskPreparations;
    }

    private final ObjectProvider<StoreDirectoryPort> directories;

    /** Lazy API dependencies keep disabled and ops assembly free of business writers. */
    public BizWorkOrderController(
            ObjectProvider<WorkOrderService> workOrderService,
            ObjectProvider<StoreDirectoryPort> directories) {
        this.workOrderService = workOrderService;
        this.directories = directories;
    }

    /** Delegates OPEN_WORK_ORDER without creating alternative business state or authority. */
    @PostMapping("/work-orders")
    public WorkOrderVO openWorkOrder(
            @Valid @RequestBody OpenWorkOrderReq req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        BookingStoreScope.requireBodyStore(req.storeNo());
        return workOrderService.getObject().openWorkOrder(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), req, idempotencyKey);
    }

    /** 工单详情：{@code GET /work-order?workOrderNo=}。 */
    @GetMapping("/work-order")
    public WorkOrderDetailVO getWorkOrder(
            @RequestParam @NotBlank @Size(max = 32) String workOrderNo,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return workOrderService.getObject().getWorkOrder(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), workOrderNo);
    }

    /** 提交服务：body {@code {workOrderNo, expectedRevision, expectedScopeRevision, …}}。 */
    @PostMapping("/work-order/service-submissions")
    public ServiceSubmissionVO submitServices(
            @Valid @RequestBody WorkOrderTarget<SubmitServicesReq> req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return submit(req.getWorkOrderNo(), req.getBody(), idempotencyKey, requestedStore);
    }

    /** 任务备料（只备原数量与库存，实际执行仍不可用）：body {@code {workOrderNo, taskNo, …}}。 */
    @PostMapping("/work-order/task-preparations")
    public ServiceTaskPreparationVO prepareTask(
            @Valid @RequestBody WorkOrderTaskTarget<PrepareServiceTaskReq> req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return prepare(req.getWorkOrderNo(), req.getTaskNo(), req.getBody(), idempotencyKey, requestedStore);
    }

    /** 工单账单：{@code GET /work-order/bill?workOrderNo=}。 */
    @GetMapping("/work-order/bill")
    public WorkOrderBillVO getBill(
            @RequestParam @NotBlank @Size(max = 32) String workOrderNo,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return workOrderService.getObject().getBill(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), workOrderNo);
    }

    // ---- 旧路径（编号在路径里），弃用：pocket 旧版与 ai-shop-bapp 切换后删

    @Deprecated
    @GetMapping("/work-orders/{workOrderNo}")
    public WorkOrderDetailVO legacyGetWorkOrder(
            @PathVariable("workOrderNo") @NotBlank @Size(max = 32) String workOrderNo,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return getWorkOrder(workOrderNo, requestedStore);
    }

    @Deprecated
    @PostMapping("/work-orders/{workOrderNo}/service-submissions")
    public ServiceSubmissionVO legacySubmitServices(
            @PathVariable("workOrderNo") @NotBlank @Size(max = 32) String workOrderNo,
            @Valid @RequestBody SubmitServicesReq req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return submit(workOrderNo, req, idempotencyKey, requestedStore);
    }

    @Deprecated
    @PostMapping("/work-orders/{workOrderNo}/tasks/{taskNo}/preparations")
    public ServiceTaskPreparationVO legacyPrepareTask(
            @PathVariable("workOrderNo") @NotBlank @Size(max = 32) String workOrderNo,
            @PathVariable("taskNo") @NotBlank @Size(max = 32) String taskNo,
            @Valid @RequestBody PrepareServiceTaskReq req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return prepare(workOrderNo, taskNo, req, idempotencyKey, requestedStore);
    }

    @Deprecated
    @GetMapping("/work-orders/{workOrderNo}/bill")
    public WorkOrderBillVO legacyGetBill(
            @PathVariable("workOrderNo") @NotBlank @Size(max = 32) String workOrderNo,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return getBill(workOrderNo, requestedStore);
    }

    // ---- 新旧路径共用

    private ServiceSubmissionVO submit(String workOrderNo, SubmitServicesReq req, String key, String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return workOrderService.getObject().submitServices(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), workOrderNo, req, key);
    }

    private ServiceTaskPreparationVO prepare(String workOrderNo, String taskNo, PrepareServiceTaskReq req,
            String key, String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return taskPreparations.getObject().prepareTask(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), workOrderNo, taskNo, req, key);
    }
}

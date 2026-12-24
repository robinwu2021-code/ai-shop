package ai.neargo.shop.beauty.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.api.biz.NoIdBodies.WorkOrderTarget;
import ai.neargo.shop.beauty.api.biz.NoIdBodies.WorkOrderTaskTarget;
import ai.neargo.shop.beauty.config.ConditionalOnBeautyWebEnabled;
import ai.neargo.shop.beauty.dto.AddWorkOrderItemReq;
import ai.neargo.shop.beauty.dto.CancelWorkOrderReq;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.beauty.dto.CloseWorkOrderReq;
import ai.neargo.shop.beauty.dto.CompleteServiceStepReq;
import ai.neargo.shop.beauty.dto.AssignServiceTaskReq;
import ai.neargo.shop.beauty.dto.AssigneeCandidateVO;
import ai.neargo.shop.beauty.dto.ServiceTaskActionReq;
import ai.neargo.shop.beauty.dto.ServiceTaskExtensionVO;
import ai.neargo.shop.beauty.dto.StopServiceTaskReq;
import ai.neargo.shop.beauty.dto.UpdateServiceTaskExtensionReq;
import org.springframework.beans.factory.annotation.Autowired;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.beauty.dto.WorkOrderBillVO;
import ai.neargo.shop.beauty.dto.UpdateWorkOrderGoodsReq;
import ai.neargo.shop.beauty.dto.WorkOrderDetailVO;
import ai.neargo.shop.beauty.service.WorkOrderItemService;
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
import java.util.List;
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
    private ObjectProvider<ServiceTaskWorkflowService> workflows;

    @Autowired
    void setWorkflows(ObjectProvider<ServiceTaskWorkflowService> workflows) {
        this.workflows = workflows;
    }

    private ObjectProvider<WorkOrderItemService> items;

    @Autowired
    void setItems(ObjectProvider<WorkOrderItemService> items) {
        this.items = items;
    }

    private final ObjectProvider<StoreDirectoryPort> directories;

    /** Lazy API dependencies keep disabled and ops assembly free of business writers. */
    public BizWorkOrderController(
            ObjectProvider<WorkOrderService> workOrderService,
            ObjectProvider<StoreDirectoryPort> directories) {
        this.workOrderService = workOrderService;
        this.directories = directories;
    }

    /** 工单详情：{@code GET /work-order/get?workOrderNo=}。 */
    @GetMapping("/work-order/get")
    public WorkOrderDetailVO getWorkOrder(
            @RequestParam @NotBlank @Size(max = 32) String workOrderNo,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return workOrderService.getObject().getWorkOrder(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), workOrderNo);
    }

    /** 提交服务：body {@code {workOrderNo, expectedRevision, expectedScopeRevision, …}}。 */
    @PostMapping("/service-submission/create")
    public ServiceSubmissionVO submitServices(
            @Valid @RequestBody WorkOrderTarget<SubmitServicesReq> req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        return submit(req.getWorkOrderNo(), req.getBody(), idempotencyKey, requestedStore);
    }

    @GetMapping("/service-task/mine")
    public List<ServiceTaskWorkflowService.MyTask> myTasks(
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return workflows.getObject().myTasks(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo());
    }

    /** 开工或恢复（本人任务）：body {@code {workOrderNo, taskNo, expectedVersion}}。 */
    @PostMapping("/service-task/start")
    public WorkOrderDetailVO startTask(
            @Valid @RequestBody WorkOrderTaskTarget<ServiceTaskActionReq> req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return workflows.getObject().startTask(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req.getWorkOrderNo(), req.getTaskNo(), req.getBody(), idempotencyKey);
    }

    /** 暂停（本人任务，不释放资源占用）：body {@code {workOrderNo, taskNo, expectedVersion}}。 */
    @PostMapping("/service-task/pause")
    public WorkOrderDetailVO pauseTask(
            @Valid @RequestBody WorkOrderTaskTarget<ServiceTaskActionReq> req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return workflows.getObject().pauseTask(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req.getWorkOrderNo(), req.getTaskNo(), req.getBody(), idempotencyKey);
    }

    /** 完成一步（本人任务）：body {@code {workOrderNo, taskNo, stepNo, expectedVersion, result}}。 */
    @PostMapping("/service-task/step/complete")
    public WorkOrderDetailVO completeStep(
            @Valid @RequestBody WorkOrderTaskTarget<CompleteServiceStepReq> req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return workflows.getObject().completeStep(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req.getWorkOrderNo(), req.getTaskNo(), req.getBody(), idempotencyKey);
    }

    /** 完工（本人任务，全部步骤完成后）：body {@code {workOrderNo, taskNo, expectedVersion}}。 */
    @PostMapping("/service-task/complete")
    public WorkOrderDetailVO completeTask(
            @Valid @RequestBody WorkOrderTaskTarget<ServiceTaskActionReq> req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return workflows.getObject().completeTask(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req.getWorkOrderNo(), req.getTaskNo(), req.getBody(), idempotencyKey);
    }

    /**
     * 现在能接手的技师（权限同换技师）。{@code includeUnavailable=true} 时接不了的也列在后面，多一格
     * {@code unavailableReason}；不传时与原来相同，旧版 App 会把列出来的每一位都当成能接手。
     */
    @GetMapping("/service-task/assignee-candidate/list")
    public List<AssigneeCandidateVO> listAssigneeCandidates(
            @RequestParam @NotBlank @Size(max = 32) String workOrderNo,
            @RequestParam @NotBlank @Size(max = 32) String taskNo,
            @RequestParam(defaultValue = "false") boolean includeUnavailable,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return workflows.getObject().listAssigneeCandidates(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), workOrderNo, taskNo, includeUnavailable);
    }

    /**
     * 换技师（本人任务，或能管预约的人）：body {@code {workOrderNo, taskNo, expectedTaskRevision, fromPersonnelNo,
     * toPersonnelNo, reason}}。
     */
    @PostMapping("/service-task/assign")
    public WorkOrderDetailVO assignTask(
            @Valid @RequestBody WorkOrderTaskTarget<AssignServiceTaskReq> req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return workflows.getObject().assignTask(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req.getWorkOrderNo(), req.getTaskNo(), req.getBody(), idempotencyKey);
    }

    /** 提前结束（本人任务，或能管预约的人）：body {@code {workOrderNo, taskNo, expectedTaskRevision, doneQty, reason}}。 */
    @PostMapping("/service-task/stop")
    public WorkOrderDetailVO stopTask(
            @Valid @RequestBody WorkOrderTaskTarget<StopServiceTaskReq> req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return workflows.getObject().stopTask(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req.getWorkOrderNo(), req.getTaskNo(), req.getBody(), idempotencyKey);
    }

    /** 延长之前看：预计几点做完、下一位几点（权限同延长）。 */
    @GetMapping("/service-task/extension/get")
    public ServiceTaskExtensionVO getExtension(
            @RequestParam @NotBlank @Size(max = 32) String workOrderNo,
            @RequestParam @NotBlank @Size(max = 32) String taskNo,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return workflows.getObject().getExtension(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), workOrderNo, taskNo);
    }

    /** 延长（本人任务，或能管预约的人）：body {@code {workOrderNo, taskNo, expectedTaskRevision, endAt, allowOverlap}}。 */
    @PostMapping("/service-task/extension/update")
    public WorkOrderDetailVO updateExtension(
            @Valid @RequestBody WorkOrderTaskTarget<UpdateServiceTaskExtensionReq> req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return workflows.getObject().updateExtension(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req.getWorkOrderNo(), req.getTaskNo(), req.getBody(), idempotencyKey);
    }

    /** 关单（与建单同一权限）：body {@code {workOrderNo, expectedVersion}}。 */
    @PostMapping("/work-order/close")
    public WorkOrderDetailVO closeWorkOrder(
            @Valid @RequestBody WorkOrderTarget<CloseWorkOrderReq> req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return workflows.getObject().closeWorkOrder(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req.getWorkOrderNo(), req.getBody(), idempotencyKey);
    }

    /** 到店后加一项：body {@code {workOrderNo, expectedRevision, skuNo, personnelNo?, startAt?}}。 */
    @PostMapping("/work-order-item/create")
    public WorkOrderDetailVO addItem(
            @Valid @RequestBody WorkOrderTarget<AddWorkOrderItemReq> req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return items.getObject().addItem(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req.getWorkOrderNo(), req.getBody(), idempotencyKey);
    }

    /** 随单买商品：body {@code {workOrderNo, expectedRevision, skuNo, quantity}}，把没付的设定成几件，0 = 撤掉。 */
    @PostMapping("/work-order-goods/update")
    public WorkOrderDetailVO updateGoods(
            @Valid @RequestBody WorkOrderTarget<UpdateWorkOrderGoodsReq> req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return items.getObject().updateGoods(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req.getWorkOrderNo(), req.getBody(), idempotencyKey);
    }

    /** 到店后撤单或撤项（没开工、没付的）：body {@code {workOrderNo, expectedRevision, taskNos, reason}}，{@code taskNos} 空 = 整单。 */
    @PostMapping("/work-order/cancel")
    public WorkOrderDetailVO cancelWorkOrder(
            @Valid @RequestBody WorkOrderTarget<CancelWorkOrderReq> req,
            @RequestHeader("Idempotency-Key") @Size(max = 128)
                    @Pattern(regexp = BookingStoreScope.KEY) String idempotencyKey,
            @RequestHeader(value = STORE, required = false) String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return items.getObject().cancel(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                SecurityUtils.currentUserNo(), req.getWorkOrderNo(), req.getBody(), idempotencyKey);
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

    // ---- 共用

    private ServiceSubmissionVO submit(String workOrderNo, SubmitServicesReq req, String key, String requestedStore) {
        BookingStoreScope.require(directories, requestedStore);
        return workOrderService.getObject().submitServices(BizContext.requireMerchantNo(),
                BizContext.requireStoreNo(), SecurityUtils.currentUserNo(), workOrderNo, req, key);
    }
}

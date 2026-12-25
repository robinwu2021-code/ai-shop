package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.AssignServiceTaskReq;
import ai.neargo.shop.beauty.dto.AssigneeCandidateVO;
import ai.neargo.shop.beauty.dto.CloseWorkOrderReq;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.List;
import ai.neargo.shop.beauty.dto.CompleteServiceStepReq;
import ai.neargo.shop.beauty.dto.CustomerAllergyVO;
import ai.neargo.shop.beauty.dto.ServiceTaskActionReq;
import ai.neargo.shop.beauty.dto.ServiceTaskExtensionVO;
import ai.neargo.shop.beauty.dto.StopServiceTaskReq;
import ai.neargo.shop.beauty.dto.UpdateServiceTaskExtensionReq;
import ai.neargo.shop.beauty.dto.WorkOrderDetailVO;

/**
 * 服务执行：开工（或恢复）、暂停、完成步骤、完工、关单（TDD-美业服务执行开工完工）。每个动作在行业库一个事务里写完，
 * 返回动作后的工单详情；同一个 {@code Idempotency-Key} 同参重放回当前详情，异参或版本不对 409。
 */
public interface ServiceTaskWorkflowService {
    /**
     * @param personnelNo   本人的人员编号，交给别人时作 {@code fromPersonnelNo}（技师角色读不到工单）
     * @param expectedEndAt 预计几点做完；只有服务中、暂停的有
     * @param overrun       过了预计结束还没做完
     * @param handover      别人转给我的；不是转来的为空
     * @param serviceName    做什么；暂时查不到为空
     * @param plannedStartAt 这一项约好几点开始、几点结束；没有安排为空
     * @param customerName   顾客称呼；没有顾客资料权限的只看得到首字，没登记过为空
     * @param allergy        顾客的过敏提醒；技师不能删，所以 {@code canDelete} 总是 false
     */
    record MyTask(String workOrderNo, String taskNo, String status, long taskRevision,
            String activeStepNo, boolean canComplete, String personnelNo, OffsetDateTime expectedEndAt,
            boolean overrun, TaskHandover handover, String serviceName, OffsetDateTime plannedStartAt,
            OffsetDateTime plannedEndAt, String customerName,
            @JsonInclude(JsonInclude.Include.NON_NULL) String aftersaleNo,
            @JsonInclude(JsonInclude.Include.NON_NULL) CustomerAllergyVO allergy) {}

    /** @param fromName 谁转的；已不在本店任职时为空 */
    record TaskHandover(String fromName, String reason, OffsetDateTime at) {}

    List<MyTask> myTasks(String entity, String store, String actor);

    WorkOrderDetailVO startTask(String entity, String store, String actor, String workOrder, String task,
            ServiceTaskActionReq request, String requestKey);

    WorkOrderDetailVO pauseTask(String entity, String store, String actor, String workOrder, String task,
            ServiceTaskActionReq request, String requestKey);

    WorkOrderDetailVO completeStep(String entity, String store, String actor, String workOrder, String task,
            CompleteServiceStepReq request, String requestKey);

    WorkOrderDetailVO completeTask(String entity, String store, String actor, String workOrder, String task,
            ServiceTaskActionReq request, String requestKey);

    /**
     * 现在能接手这项任务的技师，不含正在做的；做完、作废的任务为空。{@code includeUnavailable} 时把接不了的也列在后面，
     * 带原因。权限同 {@link #assignTask}。
     */
    List<AssigneeCandidateVO> listAssigneeCandidates(String entity, String store, String actor, String workOrder,
            String task, boolean includeUnavailable);

    /** 换技师，没开工、服务中、暂停的都行，立即生效。技师本人只能换下自己；能管预约的人可以换任何一位。 */
    WorkOrderDetailVO assignTask(String entity, String store, String actor, String workOrder, String task,
            AssignServiceTaskReq request, String requestKey);

    /** 提前结束服务中或暂停的任务：记做了多少，其余作废。技师本人，或能管预约的人。 */
    WorkOrderDetailVO stopTask(String entity, String store, String actor, String workOrder, String task,
            StopServiceTaskReq request, String requestKey);

    /** 延长之前看：预计几点做完、下一位几点。任务须在服务中或暂停。权限同 {@link #updateExtension}。 */
    ServiceTaskExtensionVO getExtension(String entity, String store, String actor, String workOrder, String task);

    /**
     * 改服务中或暂停的任务的预计结束，延长的时段别人约不到。压到别人约好的，没带 {@code allowOverlap} 就 409
     * {@code NEXT_BOOKING_OVERLAP}，带了也不改别人的预约。技师本人，或能管预约的人。
     */
    WorkOrderDetailVO updateExtension(String entity, String store, String actor, String workOrder, String task,
            UpdateServiceTaskExtensionReq request, String requestKey);

    WorkOrderDetailVO closeWorkOrder(String entity, String store, String actor, String workOrder,
            CloseWorkOrderReq request, String requestKey);
}

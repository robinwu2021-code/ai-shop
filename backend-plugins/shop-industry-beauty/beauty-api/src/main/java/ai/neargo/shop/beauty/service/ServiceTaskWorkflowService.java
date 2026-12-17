package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.CloseWorkOrderReq;
import java.util.List;
import ai.neargo.shop.beauty.dto.CompleteServiceStepReq;
import ai.neargo.shop.beauty.dto.ServiceTaskActionReq;
import ai.neargo.shop.beauty.dto.WorkOrderDetailVO;

/**
 * 服务执行：开工（或恢复）、暂停、完成步骤、完工、关单（TDD-美业服务执行开工完工）。每个动作在行业库一个事务里写完，
 * 返回动作后的工单详情；同一个 {@code Idempotency-Key} 同参重放回当前详情，异参或版本不对 409。
 */
public interface ServiceTaskWorkflowService {
    record MyTask(String workOrderNo, String taskNo, String status, long taskRevision,
            String activeStepNo, boolean canComplete) {}

    List<MyTask> myTasks(String entity, String store, String actor);

    WorkOrderDetailVO startTask(String entity, String store, String actor, String workOrder, String task,
            ServiceTaskActionReq request, String requestKey);

    WorkOrderDetailVO pauseTask(String entity, String store, String actor, String workOrder, String task,
            ServiceTaskActionReq request, String requestKey);

    WorkOrderDetailVO completeStep(String entity, String store, String actor, String workOrder, String task,
            CompleteServiceStepReq request, String requestKey);

    WorkOrderDetailVO completeTask(String entity, String store, String actor, String workOrder, String task,
            ServiceTaskActionReq request, String requestKey);

    WorkOrderDetailVO closeWorkOrder(String entity, String store, String actor, String workOrder,
            CloseWorkOrderReq request, String requestKey);
}

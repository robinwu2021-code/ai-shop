package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.AddWorkOrderItemReq;
import ai.neargo.shop.beauty.dto.CancelWorkOrderReq;
import ai.neargo.shop.beauty.dto.WorkOrderDetailVO;

/** 到店后增减工单里的项目（TDD-美业加项撤单与排班维护）；都要预约管理权限，返回改后的工单详情。必须在事务外调用。 */
public interface WorkOrderItemService {
    /**
     * 加一项：先排好技师、占住时段，再建任务；已出账未付的门店订单先取消，之后连新项目一起结账。排不出时段即冲突。
     */
    WorkOrderDetailVO addItem(String entityNo, String storeNo, String actorNo, String workOrderNo,
            AddWorkOrderItemReq request, String idempotencyKey);

    /** 撤掉没开工、没付的项目，放出时段；全撤时工单、预约、占用一起了结。 */
    WorkOrderDetailVO cancel(String entityNo, String storeNo, String actorNo, String workOrderNo,
            CancelWorkOrderReq request, String idempotencyKey);
}

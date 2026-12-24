package ai.neargo.shop.beauty.dto;

import java.util.List;

/** Frozen work-order facts expose no execution or payment permission. {@code goods} 是随单买的商品，按加入顺序。 */
public record WorkOrderDetailVO(WorkOrderVO workOrder, CustomerIdentityVO customer, long originalScopeRevision,
        List<WorkOrderTaskVO> tasks, List<String> availableActions, List<WorkOrderGoodsVO> goods) {
    public WorkOrderDetailVO {
        tasks = List.copyOf(tasks);
        availableActions = List.copyOf(availableActions);
        goods = goods == null ? List.of() : List.copyOf(goods);
    }

    public WorkOrderDetailVO(WorkOrderVO workOrder, CustomerIdentityVO customer, long originalScopeRevision,
            List<WorkOrderTaskVO> tasks, List<String> availableActions) {
        this(workOrder, customer, originalScopeRevision, tasks, availableActions, List.of());
    }
}

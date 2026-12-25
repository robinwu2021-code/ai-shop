package ai.neargo.shop.beauty.dto;

import java.util.List;

/**
 * Frozen work-order facts expose no execution or payment permission. {@code goods} 是随单买的商品，按加入顺序。
 *
 * @param customerGates 门店两个顾客开关；只有读详情（{@code work-order/get}）才给。写接口的回应是 {@code null}，意思是没说，不是关着
 */
public record WorkOrderDetailVO(WorkOrderVO workOrder, CustomerIdentityVO customer, long originalScopeRevision,
        List<WorkOrderTaskVO> tasks, List<String> availableActions, List<WorkOrderGoodsVO> goods,
        CustomerGatesVO customerGates) {
    public WorkOrderDetailVO {
        tasks = List.copyOf(tasks);
        availableActions = List.copyOf(availableActions);
        goods = goods == null ? List.of() : List.copyOf(goods);
    }

    public WorkOrderDetailVO(WorkOrderVO workOrder, CustomerIdentityVO customer, long originalScopeRevision,
            List<WorkOrderTaskVO> tasks, List<String> availableActions) {
        this(workOrder, customer, originalScopeRevision, tasks, availableActions, List.of(), null);
    }

    public WorkOrderDetailVO withCustomerGates(CustomerGatesVO gates) {
        return new WorkOrderDetailVO(workOrder, customer, originalScopeRevision, tasks, availableActions, goods,
                gates);
    }
}

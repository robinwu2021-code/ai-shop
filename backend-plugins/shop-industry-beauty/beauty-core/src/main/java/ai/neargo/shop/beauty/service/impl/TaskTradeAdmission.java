package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyTradeBinding;
import ai.neargo.shop.beauty.mapper.BeautyMappers;

import java.util.List;

/**
 * 任务当前绑定的交易准入（TDD-美业结账改走零售门店订单 规则 5、AC10）：当前绑定版本上是零售门店订单送审
 * （{@code STORE_SALE}）的，开工只看送审行的交易进度、不需要执行准备；其余（旧 {@code MANUAL_OFFLINE} 等、未结）
 * 仍走原来的执行准备。开工闸门与开工准备端点都按这里分流。
 */
public final class TaskTradeAdmission {
    private final AppointmentPersistence db;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final BeautyMappers.TradeBindingMapper bindings;
    private final BeautyMappers.ServiceSubmissionMapper submissions;

    public TaskTradeAdmission(AppointmentPersistence db, BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.TradeBindingMapper bindings, BeautyMappers.ServiceSubmissionMapper submissions) {
        this.db = db;
        this.tasks = tasks;
        this.bindings = bindings;
        this.submissions = submissions;
    }

    /**
     * 任务当前绑定版本上 {@code STORE_SALE} 绑定指向的送审行（一次送审一张门店订单，通常只有一行）；空表示不是
     * 零售门店订单送审。读在调用者的事务或读上下文里做。
     */
    public List<BtyServiceSubmission> storeSales(String store, BtyServiceTask task) {
        return bindings.selectByTaskRevisions(task.getEntityNo(), store, List.of(task.getTaskNo()),
                        task.getBindingRevision()).stream()
                .filter(binding -> BtyTradeBinding.ADMISSION_STORE_SALE.equals(binding.getAdmissionKind()))
                .map(BtyTradeBinding::getSourceNo).distinct()
                .map(storeOrderNo -> submissions.selectByStoreOrder(task.getEntityNo(), storeOrderNo))
                .toList();
    }

    /** 工单下这个任务当前是否绑在零售门店订单送审上；任务不存在时为否（由后续步骤回 NOT_FOUND）。 */
    public boolean storeSale(String entity, String store, String workOrder, String taskNo) {
        return db.read(() -> tasks.selectForWorkOrder(entity, store, workOrder).stream()
                .filter(task -> taskNo.equals(task.getTaskNo())).findFirst()
                .map(task -> !storeSales(store, task).isEmpty()))
                .orElse(false);
    }
}

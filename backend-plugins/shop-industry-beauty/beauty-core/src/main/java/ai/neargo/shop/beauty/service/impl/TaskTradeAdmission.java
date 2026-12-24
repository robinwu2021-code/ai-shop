package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyTradeBinding;
import ai.neargo.shop.beauty.mapper.BeautyMappers;

import java.util.List;

/** 任务当前绑定的零售门店订单送审（TDD-美业结账改走零售门店订单 规则 5）：开工只看它们付清没有。 */
public final class TaskTradeAdmission {
    private final BeautyMappers.TradeBindingMapper bindings;
    private final BeautyMappers.ServiceSubmissionMapper submissions;

    public TaskTradeAdmission(BeautyMappers.TradeBindingMapper bindings,
            BeautyMappers.ServiceSubmissionMapper submissions) {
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
}

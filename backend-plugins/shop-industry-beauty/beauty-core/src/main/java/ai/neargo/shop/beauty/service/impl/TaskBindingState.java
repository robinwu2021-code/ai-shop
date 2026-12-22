package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyTradeBinding;
import ai.neargo.shop.beauty.mapper.BeautyMappers;

import java.util.Collection;
import java.util.Objects;

/**
 * 「任务未结」的唯一定义（TDD-美业结账改走零售门店订单 规则 6、评审修订 R6）：任务当前绑定版本
 * （{@code binding_revision}）上没有绑定行。版本 0 是从没绑过；零售门店订单取消后任务被推到一个没有绑定行的新版本
 * （{@code ServiceTaskMapper#advanceToEmptyBinding}），同样算未结，可以再送审。
 *
 * <p>别处不要再用 {@code binding_revision == 0} 判断未结——由 {@code TaskBindingStateBoundaryTest} 守住。
 */
public final class TaskBindingState {
    private TaskBindingState() {}

    /** 已按任务当前版本读出的绑定行（如 {@code selectCurrentForWorkOrder}）里没有这个任务的。 */
    public static boolean unbound(BtyServiceTask task, Collection<BtyTradeBinding> currentBindings) {
        if (neverBound(task)) return true;
        return currentBindings.stream().noneMatch(binding -> task.getTaskNo().equals(binding.getTaskNo())
                && Objects.equals(task.getBindingRevision(), binding.getBindingRevision()));
    }

    /** 按任务当前版本到库里查绑定行；调用者负责锁序（通常已锁任务行）。 */
    public static boolean unbound(BtyServiceTask task, BeautyMappers.TradeBindingMapper bindings) {
        if (neverBound(task)) return true;
        return bindings.countAtRevision(task.getEntityNo(), task.getTaskNo(), task.getBindingRevision()) == 0;
    }

    /** 未结：待开工、没做过、没作废、没绑到任何来源——还可以送审。 */
    public static boolean open(BtyServiceTask task, BeautyMappers.TradeBindingMapper bindings) {
        return BtyServiceTask.PENDING.equals(task.getStatus()) && task.getStartedAt() == null
                && task.getDoneQty().signum() == 0 && task.getVoidedQty().signum() == 0 && unbound(task, bindings);
    }

    /** 版本 0 不可能有绑定行（绑定版本从 1 起），省一次查询。 */
    private static boolean neverBound(BtyServiceTask task) {
        return task.getBindingRevision() == 0;
    }
}

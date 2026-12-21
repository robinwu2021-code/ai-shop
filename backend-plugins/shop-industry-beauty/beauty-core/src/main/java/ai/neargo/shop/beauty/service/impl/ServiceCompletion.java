package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 工单服务收尾与预约占用的一步：任务完工、全额退款作废未开工任务都可能是「最后一个任务了结」，两边共用这一处。
 * 一律在调用者已锁预约、工单的行业库事务里做。
 */
final class ServiceCompletion {
    private static final Set<String> SETTLED = Set.of(BtyServiceTask.DONE, BtyServiceTask.VOIDED);

    private final AppointmentPersistence db;
    private final BeautyMappers.WorkOrderMapper orders;
    private final BeautyMappers.ServiceTaskMapper tasks;

    ServiceCompletion(AppointmentPersistence db, BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks) {
        this.db = db;
        this.orders = orders;
        this.tasks = tasks;
    }

    /**
     * 服务中的工单，任务已全部完工或作废：冻结范围、进入服务完成，收掉预约的整张占用。还有没了结的任务、或从没开过工
     * 的工单不动。{@code order} 是事务里锁住后读到的行。
     */
    void finishIfSettled(BtyWorkOrder order, BtyAppointment appointment, String actor, LocalDateTime now) {
        String entity = order.getEntityNo(), store = order.getStoreNo(), number = order.getWorkOrderNo();
        if (!BtyWorkOrder.IN_SERVICE.equals(order.getStatus()) || !tasks.selectForWorkOrder(entity, store, number)
                .stream().allMatch(task -> SETTLED.contains(task.getStatus()))) {
            return;
        }
        AppointmentPersistence.require(orders.freezeScope(entity, store, number, order.getVersion(),
                order.getScopeRevision(), actor, now) == 1);
        AppointmentPersistence.require(orders.finishService(entity, store, number, order.getVersion() + 1, now, actor,
                now) == 1);
        if (appointment != null) {
            booking(appointment, (scope, source, target, plan) -> db.booking.finish(scope, source, target));
        }
    }

    @FunctionalInterface
    interface BookingStep {
        BeautyBooking.Outcome apply(BeautyBooking.Scope scope, BeautyBooking.Source source,
                BeautyBooking.Target target, String frozenPlan);
    }

    /** 对预约当前的占用做一步（引擎在本库、同一事务）；引擎拒绝时整笔回滚并带上拒绝原因（如未到预约时间）。 */
    void booking(BtyAppointment appointment, BookingStep step) {
        var scope = AppointmentPersistence.scope(appointment);
        var source = AppointmentPersistence.source(appointment);
        var hold = db.booking.hold(scope, appointment.getHoldNo())
                .orElseThrow(() -> BizException.of(ErrorCode.CONFLICT));
        var arrangement = db.currentArrangement(appointment);
        AppointmentPersistence.require(arrangement != null && appointment.getHoldNo().equals(arrangement.getHoldNo()));
        var target = new BeautyBooking.Target(hold.holdNo(), hold.version());
        var outcome = step.apply(scope, source, target, arrangement.getFrozenPlan());
        if (!outcome.succeeded()) {
            throw BizException.of(ErrorCode.CONFLICT, outcome.rejection());
        }
    }
}

package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.dto.CloseWorkOrderReq;
import ai.neargo.shop.beauty.dto.CompleteServiceStepReq;
import ai.neargo.shop.beauty.dto.ServiceTaskActionReq;
import ai.neargo.shop.beauty.dto.WorkOrderDetailVO;
import ai.neargo.shop.beauty.dto.WorkOrderStepTemplateVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentItem;
import ai.neargo.shop.beauty.entity.BtyServiceExecutionFence;
import ai.neargo.shop.beauty.entity.BtyServiceParticipation;
import ai.neargo.shop.beauty.entity.BtyServiceStep;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.policy.ServiceExecutionAccess;
import ai.neargo.shop.beauty.service.ServiceTaskWorkflowService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.trade.ServiceExecutionPort.ExecutionScope;
import ai.neargo.shop.spi.trade.ServiceExecutionPort.GrantState;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 服务执行（TDD-美业服务执行开工完工 §2.3）：每个动作在行业库一个事务里按「预约 → 工单 → 任务 → 步骤/参与」的锁序写完，
 * 资源占用的开始与结束在同一事务里调本库引擎。防重不另建表：动作的键与参数摘要记在它改的那一行（任务或工单），
 * 同键同参回当前详情，同键异参与版本不对一律 409。
 */
public final class ServiceTaskWorkflowServiceImpl implements ServiceTaskWorkflowService {
    private static final String START = "START";
    private static final String PAUSE = "PAUSE";
    private static final String STEP = "STEP";
    private static final String COMPLETE = "COMPLETE";
    private static final String CLOSE = "CLOSE";

    private final AppointmentPersistence db;
    private final ServiceExecutionAccess execution;
    private final AppointmentAccess access;
    private final BeautyMappers.WorkOrderMapper orders;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final BeautyMappers.ServiceStepMapper steps;
    private final BeautyMappers.ServiceParticipationMapper participations;
    private final BeautyMappers.ServiceExecutionFenceMapper fences;
    private final WorkOrderQuery query;
    private final TaskTradeAdmission admission;
    private final StoreSaleCheckout checkout;
    private final Clock clock;

    public ServiceTaskWorkflowServiceImpl(AppointmentPersistence db, ServiceExecutionAccess execution,
            AppointmentAccess access, BeautyMappers.WorkOrderMapper orders, BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceStepMapper steps, BeautyMappers.ServiceParticipationMapper participations,
            BeautyMappers.ServiceExecutionFenceMapper fences, WorkOrderQuery query, TaskTradeAdmission admission,
            StoreSaleCheckout checkout, Clock clock) {
        this.db = db;
        this.execution = execution;
        this.access = access;
        this.orders = orders;
        this.tasks = tasks;
        this.steps = steps;
        this.participations = participations;
        this.fences = fences;
        this.query = query;
        this.admission = admission;
        this.checkout = checkout;
        this.clock = clock;
    }

    @Override
    public List<MyTask> myTasks(String entity, String store, String actor) {
        var identity = DelegatedIdentityContext.current(actor);
        var current = execution.requireSelf(new ExecutionScope(identity.tenantNo(), entity, store));
        return db.read(() -> tasks.activeTasks(entity, store).stream()
                .filter(task -> task.getExecutionSnapshot() != null)
                .filter(task -> ServiceTaskExecutionServiceImpl.assigned(
                        db.json.readValue(task.getExecutionSnapshot(), WorkOrderCoordinator.TaskExecutionSnapshot.class),
                        task, current))
                .map(task -> project(task, BtyServiceTask.IN_SERVICE.equals(task.getStatus())
                        ? steps.selectForTask(entity, store, task.getWorkOrderNo(), task.getTaskNo()) : List.of()))
                .toList());
    }

    static MyTask project(BtyServiceTask task, List<BtyServiceStep> rows) {
        boolean running = BtyServiceTask.IN_SERVICE.equals(task.getStatus());
        String active = running ? rows.stream().filter(row -> BtyServiceStep.IN_PROGRESS.equals(row.getStatus()))
                .map(BtyServiceStep::getStepNo).findFirst().orElse(null) : null;
        boolean complete = running && rows.stream().allMatch(ServiceTaskWorkflowServiceImpl::finished);
        return new MyTask(task.getWorkOrderNo(), task.getTaskNo(), task.getStatus(), task.getVersion(),
                active, complete);
    }

    private static boolean finished(BtyServiceStep step) {
        return BtyServiceStep.DONE.equals(step.getStatus()) || "SKIPPED".equals(step.getStatus());
    }

    @Override
    public WorkOrderDetailVO startTask(String entity, String store, String actor, String workOrder, String task,
            ServiceTaskActionReq request, String requestKey) {
        return taskAction(entity, store, actor, workOrder, task, START, request.expectedTaskRevision(), "", requestKey,
                this::start);
    }

    @Override
    public WorkOrderDetailVO pauseTask(String entity, String store, String actor, String workOrder, String task,
            ServiceTaskActionReq request, String requestKey) {
        return taskAction(entity, store, actor, workOrder, task, PAUSE, request.expectedTaskRevision(), "", requestKey,
                c -> require(tasks.changeStatus(c.entity, c.store, c.task.getTaskNo(), c.task.getVersion(),
                        c.task.getBindingRevision(), BtyServiceTask.IN_SERVICE, BtyServiceTask.PAUSED, c.now,
                        c.actor, c.now) == 1));
    }

    @Override
    public WorkOrderDetailVO completeStep(String entity, String store, String actor, String workOrder, String task,
            CompleteServiceStepReq request, String requestKey) {
        String result = db.json.writeValueAsString(request.result() == null ? Map.of() : request.result());
        return taskAction(entity, store, actor, workOrder, task, STEP, request.expectedTaskRevision(),
                request.stepNo() + "\n" + result, requestKey, c -> completeStep(c, request.stepNo(), result));
    }

    @Override
    public WorkOrderDetailVO completeTask(String entity, String store, String actor, String workOrder, String task,
            ServiceTaskActionReq request, String requestKey) {
        return taskAction(entity, store, actor, workOrder, task, COMPLETE, request.expectedTaskRevision(), "",
                requestKey, this::complete);
    }

    /** 关单与建单同一权限（§7 Q3）；关单条件全在 {@code closeFrozenScope} 的 SQL 里核对。 */
    @Override
    public WorkOrderDetailVO closeWorkOrder(String entity, String store, String actor, String workOrder,
            CloseWorkOrderReq request, String requestKey) {
        access.merchant(entity, store, actor, true);
        String keyHash = IdempotencyScope.requestHash("BEAUTY_WORK_ORDER_CLOSE_KEY_V1", entity, store, actor,
                requestKey);
        String requestHash = IdempotencyScope.requestHash("BEAUTY_WORK_ORDER_CLOSE_V1", workOrder,
                String.valueOf(request.expectedRevision()));
        var order = requireFound(db.read(() -> orders.selectScoped(entity, store, workOrder)));
        if (!replayed(order.getActionKeyHash(), order.getActionHash(), keyHash, requestHash)) {
            db.industryTx(() -> {
                var appointment = lockAppointment(order);
                var locked = requireFound(orders.selectScopedForUpdate(entity, store, workOrder));
                if (replayed(locked.getActionKeyHash(), locked.getActionHash(), keyHash, requestHash)) return null;
                require(locked.getVersion() == request.expectedRevision());
                var now = now();
                require(orders.closeFrozenScope(entity, store, workOrder, locked.getVersion(),
                        locked.getScopeRevision(), now, actor, now) == 1);
                if (appointment != null) {
                    require(db.roots.advanceService(entity, store, appointment.getAppointmentNo(), workOrder,
                            BtyAppointment.COMPLETED, actor, now) == 1);
                }
                require(orders.stampAction(entity, store, workOrder, locked.getVersion() + 1, keyHash, requestHash,
                        actor, now) == 1);
                return null;
            });
        }
        return detail(entity, store, workOrder);
    }

    // ---------------------------------------------------------------- 任务动作

    /** 一次任务动作锁住的行与动作人。 */
    private record Locked(String entity, String store, String actor, BtyAppointment appointment, BtyWorkOrder order,
            BtyServiceTask task, ServiceExecutionAccess.Current current, LocalDateTime now) {}

    @FunctionalInterface
    private interface Action {
        void apply(Locked locked);
    }

    private WorkOrderDetailVO taskAction(String entity, String store, String actor, String workOrder, String taskNo,
            String action, long expectedVersion, String detail, String requestKey, Action body) {
        var identity = DelegatedIdentityContext.current(actor);
        if (!"MERCHANT".equals(identity.realm()) || !BeautyTenant.NO.equals(identity.tenantNo())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        var current = execution.requireSelf(new ExecutionScope(identity.tenantNo(), entity, store));
        String keyHash = IdempotencyScope.requestHash("BEAUTY_TASK_ACTION_KEY_V1", current.namespaceHash(),
                requestKey);
        String requestHash = IdempotencyScope.requestHash("BEAUTY_TASK_ACTION_V1", action, workOrder, taskNo,
                String.valueOf(expectedVersion), detail);
        var order = requireFound(db.read(() -> orders.selectScoped(entity, store, workOrder)));
        var task = db.read(() -> tasks.selectForWorkOrder(entity, store, workOrder)).stream()
                .filter(t -> taskNo.equals(t.getTaskNo())).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        ServiceTaskExecutionServiceImpl.requireAssigned(db.json, task, current);
        if (!replayed(task.getActionKeyHash(), task.getActionHash(), keyHash, requestHash)) {
            execution.requireSame(new ExecutionScope(identity.tenantNo(), entity, store), current);
            if (START.equals(action)) refreshUnpaid(store, task);
            db.industryTx(() -> {
                var appointment = lockAppointment(order);
                var lockedOrder = requireFound(orders.selectScopedForUpdate(entity, store, workOrder));
                var lockedTask = requireFound(tasks.selectScopedForUpdate(entity, store, taskNo));
                require(workOrder.equals(lockedTask.getWorkOrderNo()));
                if (replayed(lockedTask.getActionKeyHash(), lockedTask.getActionHash(), keyHash, requestHash)) {
                    return null;
                }
                require(lockedTask.getVersion() == expectedVersion);
                var now = now();
                body.apply(new Locked(entity, store, current.identity().actorNo(), appointment, lockedOrder,
                        lockedTask, current, now));
                long version = requireFound(tasks.selectScopedForUpdate(entity, store, taskNo)).getVersion();
                require(tasks.stampAction(entity, taskNo, version, keyHash, requestHash,
                        current.identity().actorNo(), now) == 1);
                return null;
            });
        }
        return detail(entity, store, workOrder);
    }

    /**
     * 待开工：须可开工（{@link #requireStartable}）；建步骤、记本人参与，开始这个项目的资源占用；工单第一个开工时工单、预约进入服务。
     * 暂停中：恢复。
     */
    private void start(Locked c) {
        var task = c.task;
        if (BtyServiceTask.PAUSED.equals(task.getStatus())) {
            require(tasks.changeStatus(c.entity, c.store, task.getTaskNo(), task.getVersion(),
                    task.getBindingRevision(), BtyServiceTask.PAUSED, BtyServiceTask.IN_SERVICE, c.now, c.actor,
                    c.now) == 1);
            return;
        }
        require(BtyServiceTask.PENDING.equals(task.getStatus()));
        requireStartable(c);
        require(tasks.changeStatus(c.entity, c.store, task.getTaskNo(), task.getVersion(), task.getBindingRevision(),
                BtyServiceTask.PENDING, BtyServiceTask.IN_SERVICE, c.now, c.actor, c.now) == 1);
        var snapshot = db.json.readValue(task.getExecutionSnapshot(), WorkOrderCoordinator.TaskExecutionSnapshot.class);
        var template = snapshot.taskSnapshot().stepsTemplate().stream()
                .sorted(Comparator.comparingInt(WorkOrderStepTemplateVO::sequenceNo)).toList();
        require(!template.isEmpty());
        for (int i = 0; i < template.size(); i++) {
            var row = new BtyServiceStep();
            row.setEntityNo(c.entity);
            row.setStepNo(BizKey.next("BTSS"));
            row.setTaskNo(task.getTaskNo());
            row.setStepCode(template.get(i).stepCode());
            row.setSequenceNo(template.get(i).sequenceNo());
            row.setStatus(i == 0 ? BtyServiceStep.IN_PROGRESS : BtyServiceStep.PENDING);
            row.setStartedAt(i == 0 ? c.now : null);
            require(steps.insert(row) == 1);
        }
        var participation = new BtyServiceParticipation();
        participation.setEntityNo(c.entity);
        participation.setStoreNo(c.store);
        participation.setDesignated(designated(task, c.current.personnel().personnelNo()) ? 1 : 0);
        participation.setParticipationNo(BizKey.next("BTSP"));
        participation.setTaskNo(task.getTaskNo());
        participation.setPersonnelNo(c.current.personnel().personnelNo());
        participation.setAssignmentNo(c.current.personnel().assignmentNo());
        participation.setRoleCode("TECHNICIAN");
        participation.setOccupationNo(c.appointment == null ? null : c.appointment.getHoldNo());
        participation.setStartedAt(c.now);
        require(participations.insert(participation) == 1);
        if (BtyWorkOrder.OPEN.equals(c.order.getStatus())) {
            require(orders.markInService(c.entity, c.store, c.order.getWorkOrderNo(), c.order.getVersion(), c.now,
                    c.actor, c.now) == 1);
            if (c.appointment != null) {
                require(db.roots.advanceService(c.entity, c.store, c.appointment.getAppointmentNo(),
                        c.order.getWorkOrderNo(), BtyAppointment.IN_SERVICE, c.actor, c.now) == 1);
            }
        }
        if (c.appointment != null) {
            booking(c.appointment, (scope, source, target, plan) ->
                    db.booking.start(scope, source, target, plan, task.getAppointmentItemNo()));
        }
    }

    /** 顾客在预约项目上指定的就是开工的这个人（ind_assignment.designated，提成依据）。 */
    private boolean designated(BtyServiceTask task, String personnelNo) {
        if (task.getAppointmentItemNo() == null) { return false; }
        var item = db.items.selectOne(Wrappers.<BtyAppointmentItem>lambdaQuery()
                .eq(BtyAppointmentItem::getTenantNo, BeautyTenant.NO)
                .eq(BtyAppointmentItem::getEntityNo, task.getEntityNo())
                .eq(BtyAppointmentItem::getAppointmentItemNo, task.getAppointmentItemNo())
                .eq(BtyAppointmentItem::getDeleted, 0));
        return item != null && personnelNo.equals(item.getRequestedPersonnelNo());
    }

    /**
     * 开工闸门在事务外的一半（评审修订 R9）：待开工任务绑在零售门店订单送审上、送审行还没记已付时，先向零售查一次
     * （付款事件可能丢了，规则 5）。事务内只核送审行，不调零售。
     */
    private void refreshUnpaid(String store, BtyServiceTask task) {
        if (!BtyServiceTask.PENDING.equals(task.getStatus())) return;
        for (var row : db.read(() -> admission.storeSales(store, task))) {
            if (!TradeState.PAID.equals(row.getTradeState())) {
                checkout.refresh(row.getEntityNo(), store, row.getStoreOrderNo());
            }
        }
    }

    /**
     * 按任务当前绑定的准入类型分流（规则 5、AC10）：零售门店订单送审的，门店订单都已付才放行（AC5）；
     * 其余（旧 {@code MANUAL_OFFLINE} 等）照旧要求执行准备。
     */
    private void requireStartable(Locked c) {
        var sales = admission.storeSales(c.store, c.task);
        if (sales.isEmpty()) {
            requirePrepared(c);
        } else if (!sales.stream().allMatch(row -> TradeState.PAID.equals(row.getTradeState()))) {
            throw BizException.of(ErrorCode.CONFLICT, "TRADE_ORDER_UNPAID");
        }
    }

    /** 开工前准备已落定：围栏意向为「已见准备」、许可为 PREPARED、没有暂停意向，且是当前绑定版本。 */
    private void requirePrepared(Locked c) {
        var fence = fences.findTask(c.entity, c.store, c.task.getTaskNo());
        if (fence == null || !BtyServiceTask.PREPARED_OBSERVED.equals(fence.getIntentState())
                || !BtyServiceExecutionFence.grantCode(GrantState.PREPARED).equals(fence.getObservedGrantState())
                || fence.getSuspensionIntentRevision() != null
                || !Objects.equals(fence.getBindingRevision(), c.task.getBindingRevision())) {
            throw BizException.of(ErrorCode.CONFLICT, "EXECUTION_NOT_PREPARED");
        }
    }

    /** 完成进行中的这一步，按顺序开始下一步。 */
    private void completeStep(Locked c, String stepNo, String result) {
        var rows = sortedSteps(c);
        var step = rows.stream().filter(s -> stepNo.equals(s.getStepNo())).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        require(steps.completeStep(c.entity, c.store, stepNo, c.task.getTaskNo(), step.getVersion(), c.now, result,
                c.actor, c.now) == 1);
        rows.stream().filter(s -> BtyServiceStep.PENDING.equals(s.getStatus())).findFirst().ifPresent(next ->
                require(steps.startStep(c.entity, next.getStepNo(), c.task.getTaskNo(), c.now, c.actor, c.now) == 1));
    }

    /** 全部步骤完成后完工（剩余数量一次做完，§7 Q2）；结束参与段与这个项目的资源占用；工单下任务全部完工或作废时冻结范围、收掉整张占用。 */
    private void complete(Locked c) {
        var task = c.task;
        if (!sortedSteps(c).stream().allMatch(ServiceTaskWorkflowServiceImpl::finished)) {
            throw BizException.of(ErrorCode.CONFLICT, "STEPS_UNFINISHED");
        }
        BigDecimal remaining = task.getQty().subtract(task.getVoidedQty()).subtract(task.getDoneQty());
        require(remaining.signum() > 0);
        require(tasks.recordCompletion(c.entity, c.store, task.getTaskNo(), task.getVersion(),
                task.getBindingRevision(), remaining, c.now, c.actor, c.now) == 1);
        for (var p : participations.selectForTask(c.entity, c.store, c.order.getWorkOrderNo(), task.getTaskNo())) {
            if (p.getEndedAt() == null) {
                require(participations.endParticipation(c.entity, c.store, p.getParticipationNo(), p.getVersion(),
                        c.now, "TASK_DONE", c.actor, c.now) == 1);
            }
        }
        if (c.appointment != null) {
            booking(c.appointment, (scope, source, target, plan) ->
                    db.booking.end(scope, source, target, plan, task.getAppointmentItemNo()));
        }
        var all = tasks.selectForWorkOrder(c.entity, c.store, c.order.getWorkOrderNo());
        if (all.stream().allMatch(t -> List.of(BtyServiceTask.DONE, BtyServiceTask.VOIDED).contains(t.getStatus()))) {
            var order = c.order;
            require(orders.freezeScope(c.entity, c.store, order.getWorkOrderNo(), order.getVersion(),
                    order.getScopeRevision(), c.actor, c.now) == 1);
            require(orders.finishService(c.entity, c.store, order.getWorkOrderNo(), order.getVersion() + 1, c.now,
                    c.actor, c.now) == 1);
            if (c.appointment != null) {
                booking(c.appointment, (scope, source, target, plan) -> db.booking.finish(scope, source, target));
            }
        }
    }

    @FunctionalInterface
    private interface BookingStep {
        BeautyBooking.Outcome apply(BeautyBooking.Scope scope, BeautyBooking.Source source,
                BeautyBooking.Target target, String frozenPlan);
    }

    /** 对预约当前的占用做一步（引擎在本库、同一事务）；引擎拒绝时整笔回滚并带上拒绝原因（如未到预约时间）。 */
    private void booking(BtyAppointment appointment, BookingStep step) {
        var scope = AppointmentPersistence.scope(appointment);
        var source = AppointmentPersistence.source(appointment);
        var hold = db.booking.hold(scope, appointment.getHoldNo())
                .orElseThrow(() -> BizException.of(ErrorCode.CONFLICT));
        var arrangement = db.currentArrangement(appointment);
        require(arrangement != null && appointment.getHoldNo().equals(arrangement.getHoldNo()));
        var target = new BeautyBooking.Target(hold.holdNo(), hold.version());
        var outcome = step.apply(scope, source, target, arrangement.getFrozenPlan());
        if (!outcome.succeeded()) {
            throw BizException.of(ErrorCode.CONFLICT, outcome.rejection());
        }
    }

    // ---------------------------------------------------------------- 共用

    private List<BtyServiceStep> sortedSteps(Locked c) {
        return steps.selectForTask(c.entity, c.store, c.order.getWorkOrderNo(), c.task.getTaskNo()).stream()
                .sorted(Comparator.comparingInt(BtyServiceStep::getSequenceNo)).toList();
    }

    private BtyAppointment lockAppointment(BtyWorkOrder order) {
        if (order.getAppointmentNo() == null) return null;
        return requireFound(db.roots.selectScopedForUpdate(order.getEntityNo(), order.getStoreNo(),
                order.getAppointmentNo()));
    }

    /** 同键：参数相同是重放，不同是冲突；不同键不是重放。 */
    private static boolean replayed(String storedKey, String storedHash, String keyHash, String requestHash) {
        if (!keyHash.equals(storedKey)) return false;
        if (!requestHash.equals(storedHash)) throw BizException.of(ErrorCode.CONFLICT);
        return true;
    }

    private WorkOrderDetailVO detail(String entity, String store, String workOrder) {
        return query.detail(requireFound(db.read(() -> orders.selectScoped(entity, store, workOrder))));
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant().truncatedTo(ChronoUnit.MILLIS), ZoneOffset.UTC);
    }

    private static <T> T requireFound(T value) {
        if (value == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return value;
    }

    private static void require(boolean condition) {
        AppointmentPersistence.require(condition);
    }
}

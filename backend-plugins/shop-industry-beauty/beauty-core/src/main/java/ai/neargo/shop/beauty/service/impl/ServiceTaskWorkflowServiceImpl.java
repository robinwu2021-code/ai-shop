package ai.neargo.shop.beauty.service.impl;

import java.time.OffsetDateTime;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.beauty.policy.ReceptionIdentity.VerifiedIdentity;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentVO;
import ai.neargo.shop.beauty.dto.AssignServiceTaskReq;
import ai.neargo.shop.beauty.dto.AssigneeCandidateVO;
import ai.neargo.shop.beauty.dto.CloseWorkOrderReq;
import ai.neargo.shop.beauty.dto.CompleteServiceStepReq;
import ai.neargo.shop.beauty.dto.CustomerAllergyVO;
import ai.neargo.shop.beauty.dto.ServiceTaskActionReq;
import ai.neargo.shop.beauty.dto.ServiceTaskExtensionVO;
import ai.neargo.shop.beauty.dto.StopServiceTaskReq;
import ai.neargo.shop.beauty.dto.UpdateServiceTaskExtensionReq;
import ai.neargo.shop.beauty.dto.WorkOrderDetailVO;
import ai.neargo.shop.beauty.dto.WorkOrderStepTemplateVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentItem;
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
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import ai.neargo.shop.spi.security.DelegatedIdentity;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 服务执行（TDD-美业服务执行开工完工 §2.3）：每个动作在行业库一个事务里按「预约 → 工单 → 任务 → 步骤/参与」的锁序写完，
 * 资源占用的开始与结束在同一事务里调本库引擎。防重不另建表：动作的键与参数摘要记在它改的那一行（任务或工单），
 * 同键同参回当前详情，同键异参与版本不对一律 409。
 */
public final class ServiceTaskWorkflowServiceImpl implements ServiceTaskWorkflowService {
    private static final String START = "START";
    /** 10409 明细：随单买的商品还没付，不能关单。 */
    public static final String GOODS_UNPAID = BeautyReasons.GOODS_UNPAID;
    private static final String PAUSE = "PAUSE";
    private static final String STEP = "STEP";
    private static final String COMPLETE = "COMPLETE";
    private static final String STOP = "STOP";
    private static final String ASSIGN = "ASSIGN";
    private static final String EXTEND = "EXTEND";
    private static final String ASSIGNED = "ASSIGNED";
    /** 已开工、还没了结的任务。 */
    private static final Set<String> RUNNING = Set.of(BtyServiceTask.IN_SERVICE, BtyServiceTask.PAUSED);
    /** 让任务了结的动作：之后要向零售记履约。 */
    private static final Set<String> SETTLING = Set.of(COMPLETE, STOP);

    private final AppointmentPersistence db;
    private final ServiceExecutionAccess execution;
    private final AppointmentAccess access;
    private final BeautyMappers.WorkOrderMapper orders;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final BeautyMappers.ServiceStepMapper steps;
    private final BeautyMappers.ServiceParticipationMapper participations;
    private final WorkOrderQuery query;
    private final TaskTradeAdmission admission;
    private final StoreSaleCheckout checkout;
    private final Clock clock;
    private final TaskReassignment reassignment;
    private final OverrunReader overruns;
    private final BeautyNotices notices;
    private final ObjectProvider<PersonnelFactsPort> personnel;
    private final DisplayNames displayNames;
    private final RedoAppointments redos;
    private final CustomerAllergyServiceImpl allergies;
    private final ServiceCompletion completion;

    public ServiceTaskWorkflowServiceImpl(AppointmentPersistence db, ServiceExecutionAccess execution,
            AppointmentAccess access, BeautyMappers.WorkOrderMapper orders, BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceStepMapper steps, BeautyMappers.ServiceParticipationMapper participations,
            WorkOrderQuery query, TaskTradeAdmission admission,
            StoreSaleCheckout checkout, TaskReassignment reassignment, OverrunReader overruns,
            BeautyNotices notices, ObjectProvider<PersonnelFactsPort> personnel, DisplayNames displayNames,
            RedoAppointments redos, CustomerAllergyServiceImpl allergies, Clock clock) {
        this.db = db;
        this.execution = execution;
        this.access = access;
        this.orders = orders;
        this.tasks = tasks;
        this.steps = steps;
        this.participations = participations;
        this.query = query;
        this.admission = admission;
        this.checkout = checkout;
        this.reassignment = reassignment;
        this.overruns = overruns;
        this.notices = notices;
        this.personnel = personnel;
        this.displayNames = displayNames;
        this.redos = redos;
        this.allergies = allergies;
        this.clock = clock;
        this.completion = new ServiceCompletion(db, orders, tasks);
    }

    @Override
    public List<MyTask> myTasks(String entity, String store, String actor) {
        DelegatedIdentityContext.current(actor);
        var current = execution.requireSelf(entity, store);
        String me = current.personnel().personnelNo();
        var mine = db.read(() -> tasks.activeTasks(entity, store)).stream()
                .filter(task -> task.getExecutionSnapshot() != null)
                .filter(task -> assigned(snapshot(task), task, current)).toList();
        var received = new HashMap<String, WorkOrderCoordinator.Handover>();
        for (var task : mine) {
            var handover = snapshot(task).handover();
            if (handover != null && me.equals(handover.toPersonnelNo())) received.put(task.getTaskNo(), handover);
        }
        var names = names(entity, store, received.values().stream()
                .map(WorkOrderCoordinator.Handover::fromPersonnelNo).collect(Collectors.toSet()));
        var services = displayNames.services(entity, store, mine.stream()
                .map(task -> snapshot(task).taskSnapshot().goodsNo()).toList());
        var identities = identities(entity, mine);
        var customers = customers(entity, store, actor, identities);
        var warnings = allergies.forTasks(entity, store, identities);
        var free = free(entity, mine);
        return mine.stream().map(task -> project(task, BtyServiceTask.IN_SERVICE.equals(task.getStatus())
                ? db.read(() -> steps.selectForTask(entity, store, task.getWorkOrderNo(), task.getTaskNo())) : List.of(),
                me, RUNNING.contains(task.getStatus()) ? expectedEnd(task, store) : null, clock.instant(),
                received.containsKey(task.getTaskNo()) ? handover(received.get(task.getTaskNo()), names) : null,
                shown(snapshot(task), services, customers.get(task.getWorkOrderNo()), free.get(task.getTaskNo()),
                        warnings.get(task.getWorkOrderNo()))))
                .toList();
    }

    /** 任务号 → 它在给哪条售后免费补做；要付款的不在里面。 */
    private Map<String, String> free(String entity, List<BtyServiceTask> mine) {
        if (mine.isEmpty()) return Map.of();
        var appointments = db.read(() -> orders.selectList(Wrappers.<BtyWorkOrder>lambdaQuery()
                        .eq(BtyWorkOrder::getTenantNo, BeautyTenant.NO).eq(BtyWorkOrder::getEntityNo, entity)
                        .in(BtyWorkOrder::getWorkOrderNo, mine.stream().map(BtyServiceTask::getWorkOrderNo).toList())
                        .isNotNull(BtyWorkOrder::getAppointmentNo))).stream()
                .collect(Collectors.toMap(BtyWorkOrder::getWorkOrderNo, BtyWorkOrder::getAppointmentNo));
        var aftersales = redos.aftersales(List.of(entity), appointments.values());
        var free = new HashMap<String, String>();
        for (var task : mine) {
            String aftersale = aftersales.get(appointments.get(task.getWorkOrderNo()));
            if (RedoAppointments.free(aftersale, task)) free.put(task.getTaskNo(), aftersale);
        }
        return free;
    }

    /** 服务单号 → 单上记的顾客。 */
    private Map<String, VerifiedIdentity> identities(String entity, List<BtyServiceTask> mine) {
        if (mine.isEmpty()) return Map.of();
        return db.read(() -> orders.selectList(Wrappers.<BtyWorkOrder>lambdaQuery()
                        .eq(BtyWorkOrder::getTenantNo, BeautyTenant.NO).eq(BtyWorkOrder::getEntityNo, entity)
                        .in(BtyWorkOrder::getWorkOrderNo, mine.stream().map(BtyServiceTask::getWorkOrderNo)
                                .collect(Collectors.toSet()))
                        .isNotNull(BtyWorkOrder::getIdentityKind))).stream()
                .collect(Collectors.toMap(BtyWorkOrder::getWorkOrderNo,
                        order -> new VerifiedIdentity(order.getIdentityKind(), order.getIdentityRef())));
    }

    /** 服务单号 → 顾客称呼；没有顾客资料权限的只给首字。电话一律不给。 */
    private Map<String, String> customers(String entity, String store, String actor,
            Map<String, VerifiedIdentity> identities) {
        if (identities.isEmpty()) return Map.of();
        var briefs = displayNames.customers(entity, store, identities.values());
        boolean full = access.can(entity, store, actor, BizPerms.CUSTOMER);
        var shown = new HashMap<String, String>();
        identities.forEach((order, who) -> {
            var brief = briefs.get(who);
            if (brief != null) shown.put(order, full ? brief.name() : DisplayNames.maskedName(brief.name()));
        });
        return shown;
    }

    private static TaskHandover handover(WorkOrderCoordinator.Handover handover, Map<String, String> names) {
        return new TaskHandover(names.get(handover.fromPersonnelNo()), handover.reason(), handover.at());
    }

    /** 人员的显示名；已离职或没有名字的不在结果里。要问平台，必须在事务外。 */
    private Map<String, String> names(String entity, String store, Set<String> people) {
        if (people.isEmpty()) return Map.of();
        return personnel.getObject().getBatch(new PersonnelFactsPort.Query(BeautyTenant.NO, entity, store, people,
                clock.instant())).stream().filter(fact -> fact.displayName() != null && !fact.displayName().isBlank())
                .collect(Collectors.toMap(PersonnelFactsPort.PersonnelFact::personnelNo,
                        PersonnelFactsPort.PersonnelFact::displayName));
    }

    /** 正在做的一项预计几点做完；没有预约或没有占用时为空。 */
    private Instant expectedEnd(BtyServiceTask task, String store) {
        var order = db.read(() -> orders.selectScoped(task.getEntityNo(), store, task.getWorkOrderNo()));
        var appointment = order.getAppointmentNo() == null ? null
                : db.root(task.getEntityNo(), store, order.getAppointmentNo());
        return appointment == null ? null : db.booking.inUse(AppointmentPersistence.scope(appointment),
                appointment.getHoldNo()).stream().filter(use -> use.itemNo().equals(task.getAppointmentItemNo()))
                .map(BeautyBooking.InUse::expectedEndAt).max(Comparator.naturalOrder()).orElse(null);
    }

    /** 给技师看的：做什么、约好几点、给谁做、是不是免费补做、顾客的过敏提醒。 */
    record Shown(String serviceName, OffsetDateTime startAt, OffsetDateTime endAt, String customerName,
            String aftersaleNo, CustomerAllergyVO allergy) { }

    private static Shown shown(WorkOrderCoordinator.TaskExecutionSnapshot plan, Map<String, String> services,
            String customer, String aftersale, CustomerAllergyVO allergy) {
        return new Shown(services.get(plan.taskSnapshot().goodsNo()), plan.plannedStartAt(), plan.plannedEndAt(),
                customer, aftersale, allergy);
    }

    static MyTask project(BtyServiceTask task, List<BtyServiceStep> rows, String personnelNo, Instant expectedEndAt,
            Instant now, TaskHandover handover, Shown shown) {
        boolean running = BtyServiceTask.IN_SERVICE.equals(task.getStatus());
        String active = running ? rows.stream().filter(row -> BtyServiceStep.IN_PROGRESS.equals(row.getStatus()))
                .map(BtyServiceStep::getStepNo).findFirst().orElse(null) : null;
        boolean complete = running && rows.stream().allMatch(ServiceTaskWorkflowServiceImpl::finished);
        return new MyTask(task.getWorkOrderNo(), task.getTaskNo(), task.getStatus(), task.getVersion(),
                active, complete, personnelNo, expectedEndAt == null ? null : expectedEndAt.atOffset(ZoneOffset.UTC),
                expectedEndAt != null && expectedEndAt.isBefore(now), handover,
                shown.serviceName(), shown.startAt(), shown.endAt(), shown.customerName(), shown.aftersaleNo(),
                shown.allergy());
    }

    private static boolean finished(BtyServiceStep step) {
        return BtyServiceStep.DONE.equals(step.getStatus()) || BtyServiceStep.SKIPPED.equals(step.getStatus());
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
                this::pause);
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

    @Override
    public List<AssigneeCandidateVO> listAssigneeCandidates(String entity, String store, String actor,
            String workOrder, String taskNo, boolean includeUnavailable) {
        merchant(actor);
        var order = requireFound(db.read(() -> orders.selectScoped(entity, store, workOrder)));
        var task = task(entity, store, workOrder, taskNo);
        var operator = requireOperator(entity, store, actor, task);
        var from = operator != null ? Set.of(operator.personnel().personnelNo())
                : snapshot(task).assignments().stream().map(AppointmentAssignmentVO::personnelNo)
                        .filter(Objects::nonNull).collect(Collectors.toSet());
        return reassignment.candidates(order.getAppointmentNo() == null ? null
                : db.root(entity, store, order.getAppointmentNo()), task, from, includeUnavailable);
    }

    @Override
    public WorkOrderDetailVO assignTask(String entity, String store, String actor, String workOrder, String task,
            AssignServiceTaskReq request, String requestKey) {
        String from = request.fromPersonnelNo();
        return staffAction(entity, store, actor, workOrder, task, ASSIGN, request.expectedTaskRevision(),
                String.join("\n", from, request.toPersonnelNo(), request.reason()), requestKey, from, () -> {
                    var to = reassignment.assignee(entity, store, request.toPersonnelNo());
                    // 能管预约的人派的才告诉被换下的那位；自己转出去的不用
                    boolean byself = !access.canManage(entity, store, actor);
                    return c -> assign(c, from, to, request.reason(), byself);
                });
    }

    @Override
    public WorkOrderDetailVO stopTask(String entity, String store, String actor, String workOrder, String task,
            StopServiceTaskReq request, String requestKey) {
        return staffAction(entity, store, actor, workOrder, task, STOP, request.expectedTaskRevision(),
                request.doneQty().stripTrailingZeros().toPlainString() + "\n" + request.reason(), requestKey, null,
                () -> c -> stop(c, request.doneQty(), request.reason()));
    }

    @Override
    public ServiceTaskExtensionVO getExtension(String entity, String store, String actor, String workOrder,
            String taskNo) {
        merchant(actor);
        var order = requireFound(db.read(() -> orders.selectScoped(entity, store, workOrder)));
        var task = task(entity, store, workOrder, taskNo);
        requireOperator(entity, store, actor, task);
        require(RUNNING.contains(task.getStatus()) && order.getAppointmentNo() != null);
        var appointment = db.root(entity, store, order.getAppointmentNo());
        var mine = db.booking.inUse(AppointmentPersistence.scope(appointment), appointment.getHoldNo()).stream()
                .filter(use -> use.itemNo().equals(task.getAppointmentItemNo())).toList();
        var expected = mine.stream().map(BeautyBooking.InUse::expectedEndAt).max(Comparator.naturalOrder())
                .orElseThrow(() -> BizException.of(ErrorCode.CONFLICT));
        var now = clock.instant();
        return new ServiceTaskExtensionVO(expected.atOffset(ZoneOffset.UTC), expected.isBefore(now),
                overruns.nextBooked(entity, store, appointment.getAppointmentNo(), mine, now)
                        .map(at -> at.atOffset(ZoneOffset.UTC)).orElse(null));
    }

    @Override
    public WorkOrderDetailVO updateExtension(String entity, String store, String actor, String workOrder, String task,
            UpdateServiceTaskExtensionReq request, String requestKey) {
        var endAt = request.endAt().toInstant();
        boolean allowOverlap = Boolean.TRUE.equals(request.allowOverlap());
        return staffAction(entity, store, actor, workOrder, task, EXTEND, request.expectedTaskRevision(),
                endAt + "\n" + allowOverlap, requestKey, null, () -> c -> prolong(c, endAt, allowOverlap));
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
                // 商品付清就是交付了，不用等；没付的要先收款或撤掉
                if (query.goods(locked).stream().anyMatch(goods -> goods.view().owed())) {
                    throw BeautyReasons.conflict(GOODS_UNPAID);
                }
                var now = now();
                require(orders.closeFrozenScope(entity, store, workOrder, locked.getVersion(),
                        locked.getScopeRevision(), now, actor, now) == 1);
                if (appointment != null) {
                    require(db.roots.advanceService(entity, store, appointment.getAppointmentNo(), workOrder,
                            BtyAppointment.COMPLETED, actor, now) == 1);
                }
                require(orders.stampAction(entity, store, workOrder, locked.getVersion() + 1, keyHash, requestHash,
                        actor, now) == 1);
                db.audit.record(BeautyAudit.Action.WORK_ORDER_CLOSE, entity, store, workOrder, null,
                        BeautyAudit.facts("workOrderNo", workOrder, "appointmentNo", locked.getAppointmentNo()));
                return null;
            });
        }
        return detail(entity, store, workOrder);
    }

    // ---------------------------------------------------------------- 任务动作

    /** 一次任务动作锁住的行与动作人；{@code current} 是本人关联的技师，提前结束、换技师、延长时为空。 */
    private record Locked(String entity, String store, String actor, BtyAppointment appointment, BtyWorkOrder order,
            BtyServiceTask task, ServiceExecutionAccess.Current current, LocalDateTime now) {}

    @FunctionalInterface
    private interface Action {
        void apply(Locked locked);
    }

    private WorkOrderDetailVO taskAction(String entity, String store, String actor, String workOrder, String taskNo,
            String action, long expectedVersion, String detail, String requestKey, Action body) {
        merchant(actor);
        var current = execution.requireSelf(entity, store);
        var request = request(current.namespaceHash(), action, workOrder, taskNo, expectedVersion, detail, requestKey);
        var order = requireFound(db.read(() -> orders.selectScoped(entity, store, workOrder)));
        var task = task(entity, store, workOrder, taskNo);
        requireAssigned(task, current);
        if (!request.replays(task)) {
            if (START.equals(action)) refreshSales(store, task);
            execution.requireSame(entity, store, current); // 向零售查询之后再核一次本人关联
            perform(order, taskNo, request, current.identity().actorNo(), current, body);
        }
        return detail(entity, store, workOrder);
    }

    /**
     * 提前结束、换技师、延长：技师动自己的，能管预约的人可以动本店任何一项。先认重放再核是不是本人：换人成功之后前一位重试，
     * 已经不是他的任务了。{@code from} 是要换下的人，技师只能换下自己。{@code body} 在核过权限之后、事务之外准备。
     */
    private WorkOrderDetailVO staffAction(String entity, String store, String actor, String workOrder, String taskNo,
            String action, long expectedVersion, String detail, String requestKey, String from,
            Supplier<Action> body) {
        var identity = merchant(actor);
        var request = request(ServiceExecutionAccess.namespace(identity, entity, store), action, workOrder, taskNo,
                expectedVersion, detail, requestKey);
        var order = requireFound(db.read(() -> orders.selectScoped(entity, store, workOrder)));
        var task = task(entity, store, workOrder, taskNo);
        if (request.replays(task)) return detail(entity, store, workOrder);
        var operator = requireOperator(entity, store, actor, task);
        if (operator != null && from != null && !from.equals(operator.personnel().personnelNo())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        perform(order, taskNo, request, identity.actorNo(), null, body.get());
        return detail(entity, store, workOrder);
    }

    /** 能管预约的人回空；技师本人回他自己，任务须是他的。 */
    private ServiceExecutionAccess.Current requireOperator(String entity, String store, String actor,
            BtyServiceTask task) {
        if (access.canManage(entity, store, actor)) return null;
        var current = execution.requireSelf(entity, store);
        requireAssigned(task, current);
        return current;
    }

    /** 一个事务里做完一个动作并记下请求键；任务因此了结的，事务后向零售记履约。 */
    private void perform(BtyWorkOrder order, String taskNo, Request request, String actor,
            ServiceExecutionAccess.Current current, Action body) {
        String entity = order.getEntityNo(), store = order.getStoreNo(), workOrder = order.getWorkOrderNo();
        db.industryTx(() -> {
            var appointment = lockAppointment(order);
            var lockedOrder = requireFound(orders.selectScopedForUpdate(entity, store, workOrder));
            var lockedTask = requireFound(tasks.selectScopedForUpdate(entity, store, taskNo));
            require(workOrder.equals(lockedTask.getWorkOrderNo()));
            if (request.replays(lockedTask)) return null;
            require(lockedTask.getVersion() == request.expectedVersion());
            var now = now();
            body.apply(new Locked(entity, store, actor, appointment, lockedOrder, lockedTask, current, now));
            long version = requireFound(tasks.selectScopedForUpdate(entity, store, taskNo)).getVersion();
            require(tasks.stampAction(entity, taskNo, version, request.keyHash(), request.hash(), actor, now) == 1);
            return null;
        });
        if (SETTLING.contains(request.action())) checkout.recordCompletion(entity, store, workOrder, taskNo);
    }

    /** 一次动作的请求键与参数摘要。 */
    private record Request(String action, long expectedVersion, String keyHash, String hash) {
        boolean replays(BtyServiceTask task) {
            return replayed(task.getActionKeyHash(), task.getActionHash(), keyHash, hash);
        }
    }

    private static Request request(String namespace, String action, String workOrder, String taskNo,
            long expectedVersion, String detail, String requestKey) {
        return new Request(action, expectedVersion,
                IdempotencyScope.requestHash("BEAUTY_TASK_ACTION_KEY_V1", namespace, requestKey),
                IdempotencyScope.requestHash("BEAUTY_TASK_ACTION_V1", action, workOrder, taskNo,
                        String.valueOf(expectedVersion), detail));
    }

    private static DelegatedIdentity merchant(String actor) {
        var identity = DelegatedIdentityContext.current(actor);
        if (!"MERCHANT".equals(identity.realm()) || !BeautyTenant.NO.equals(identity.tenantNo())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        return identity;
    }

    private BtyServiceTask task(String entity, String store, String workOrder, String taskNo) {
        return db.read(() -> tasks.selectForWorkOrder(entity, store, workOrder)).stream()
                .filter(t -> taskNo.equals(t.getTaskNo())).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
    }

    /**
     * 待开工：须可开工（{@link #requireStartable}）；建步骤、记本人参与，开始这个项目的资源占用；工单第一个开工时工单、预约进入服务。
     * 暂停中：恢复，参与另起一段（暂停的时间不算参与）。
     */
    private void start(Locked c) {
        var task = c.task;
        if (BtyServiceTask.PAUSED.equals(task.getStatus())) {
            require(tasks.changeStatus(c.entity, c.store, task.getTaskNo(), task.getVersion(),
                    task.getBindingRevision(), BtyServiceTask.PAUSED, BtyServiceTask.IN_SERVICE, c.now, c.actor,
                    c.now) == 1);
            // 暂停时参与段已经结束，继续做另起一段；早先版本暂停时没结束的，接着用那一段
            var past = participations(c);
            if (past.stream().noneMatch(p -> p.getEndedAt() == null)) {
                joinTask(c, past.isEmpty() ? null : past.getLast().getParticipationNo());
            }
            return;
        }
        require(BtyServiceTask.PENDING.equals(task.getStatus()));
        requireStartable(c);
        require(tasks.changeStatus(c.entity, c.store, task.getTaskNo(), task.getVersion(), task.getBindingRevision(),
                BtyServiceTask.PENDING, BtyServiceTask.IN_SERVICE, c.now, c.actor, c.now) == 1);
        var snapshot = snapshot(task);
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
        joinTask(c, null);
        if (BtyWorkOrder.OPEN.equals(c.order.getStatus())) {
            require(orders.markInService(c.entity, c.store, c.order.getWorkOrderNo(), c.order.getVersion(), c.now,
                    c.actor, c.now) == 1);
            if (c.appointment != null) {
                require(db.roots.advanceService(c.entity, c.store, c.appointment.getAppointmentNo(),
                        c.order.getWorkOrderNo(), BtyAppointment.IN_SERVICE, c.actor, c.now) == 1);
            }
        }
        if (c.appointment != null) {
            completion.booking(c.appointment, (scope, source, target, plan) ->
                    db.booking.start(scope, source, target, plan, task.getAppointmentItemNo()));
        }
    }

    private void joinTask(Locked c, String previous) {
        join(c, c.current.personnel().personnelNo(), c.current.personnel().assignmentNo(), previous);
    }

    /** 从此刻起由 {@code personnelNo} 做：新开一个参与段，接在 {@code previous} 后面。 */
    private void join(Locked c, String personnelNo, String employment, String previous) {
        var participation = new BtyServiceParticipation();
        participation.setEntityNo(c.entity);
        participation.setStoreNo(c.store);
        participation.setDesignated(designated(c.task, personnelNo) ? 1 : 0);
        participation.setParticipationNo(BizKey.next("BTSP"));
        participation.setTaskNo(c.task.getTaskNo());
        participation.setPersonnelNo(personnelNo);
        participation.setAssignmentNo(employment);
        participation.setRoleCode("TECHNICIAN");
        participation.setOccupationNo(c.appointment == null ? null : c.appointment.getHoldNo());
        participation.setHandoverFromNo(previous);
        participation.setStartedAt(c.now);
        require(participations.insert(participation) == 1);
    }

    private List<BtyServiceParticipation> participations(Locked c) {
        return participations.selectForTask(c.entity, c.store, c.order.getWorkOrderNo(), c.task.getTaskNo());
    }

    /** 结束还开着的参与段；都已经结束（暂停中）时原因补在最后一段上，由 {@code whenEnded} 决定要不要补。 */
    private void leave(Locked c, List<BtyServiceParticipation> parts, String reason, boolean whenEnded) {
        var open = parts.stream().filter(p -> p.getEndedAt() == null).toList();
        for (var p : open) {
            require(participations.endParticipation(c.entity, c.store, p.getParticipationNo(), p.getVersion(), c.now,
                    reason, c.actor, c.now) == 1);
        }
        if (whenEnded && open.isEmpty() && !parts.isEmpty()) {
            var last = parts.getLast();
            require(participations.recordReason(c.entity, last.getParticipationNo(), last.getVersion(), reason,
                    c.actor, c.now) == 1);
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
     * 开工闸门在事务外的一半（评审修订 R9）：待开工任务绑在零售门店订单送审上时，向零售核实一次整单状态——还没记已付的
     * 看是不是已经付了（付款事件可能丢了，规则 5），已付的看是不是退掉了；再看这一项有没有退掉，退掉的作废、开不了工。
     * 每张单只查一次整单状态。事务内只核送审行，不调零售。
     */
    private void refreshSales(String store, BtyServiceTask task) {
        if (!BtyServiceTask.PENDING.equals(task.getStatus())) return;
        for (var row : db.read(() -> admission.storeSales(store, task))) {
            boolean unpaid = !TradeState.PAID.equals(row.getTradeState());
            if (unpaid) checkout.refresh(row.getEntityNo(), store, row.getStoreOrderNo());
            checkout.voidRefundedQuietly(row.getEntityNo(), row.getStoreOrderNo(), unpaid);
        }
    }

    /**
     * 开工条件只有一条：任务当前绑定的零售门店订单都已付（规则 5、AC5）；没绑到门店订单的（未结、旧准入）同样不放行。
     * 唯一例外是批准了的免费补做。
     */
    private void requireStartable(Locked c) {
        if (RedoAppointments.free(redos.aftersaleOf(c.order), c.task)) return;
        var sales = admission.storeSales(c.store, c.task);
        if (sales.isEmpty() || !sales.stream().allMatch(row -> TradeState.PAID.equals(row.getTradeState()))) {
            throw BeautyReasons.conflict(BeautyReasons.TRADE_ORDER_UNPAID);
        }
    }

    /** 暂停：占用不动，参与段到此结束。 */
    private void pause(Locked c) {
        require(tasks.changeStatus(c.entity, c.store, c.task.getTaskNo(), c.task.getVersion(),
                c.task.getBindingRevision(), BtyServiceTask.IN_SERVICE, BtyServiceTask.PAUSED, c.now, c.actor,
                c.now) == 1);
        leave(c, participations(c), BtyServiceParticipation.TASK_PAUSED, false);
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

    /** 全部步骤完成后完工（剩余数量一次做完，§7 Q2）；结束参与段与这个项目的资源占用；最后由 {@link ServiceCompletion#finishIfSettled} 看工单能否收尾，能就收掉整张占用。 */
    private void complete(Locked c) {
        var task = c.task;
        if (!sortedSteps(c).stream().allMatch(ServiceTaskWorkflowServiceImpl::finished)) {
            throw BeautyReasons.conflict(BeautyReasons.STEPS_UNFINISHED);
        }
        BigDecimal remaining = task.getQty().subtract(task.getVoidedQty()).subtract(task.getDoneQty());
        require(remaining.signum() > 0);
        require(tasks.recordCompletion(c.entity, c.store, task.getTaskNo(), task.getVersion(),
                task.getBindingRevision(), remaining, c.now, c.actor, c.now) == 1);
        leave(c, participations(c), BtyServiceParticipation.TASK_DONE, false);
        redos.done(c.order, task, c.actor, c.now);
        settle(c);
    }

    /**
     * 换技师。服务中的，前一位的参与到此为止，后一位从此刻接上；暂停中的，前一位那段已经结束，补上原因，后一位等继续时才开始；
     * 没开工的没有参与段。
     */
    private void assign(Locked c, String from, TaskReassignment.Assignee to, String reason, boolean byself) {
        reassignment.reassign(c.appointment, c.task, from, to, reason, c.actor, c.now);
        audit(c, BeautyAudit.Action.TASK_ASSIGN, reason, "fromPersonnelNo", from, "toPersonnelNo", to.personnelNo());
        notices.handedOver(c.appointment, c.task, from, to, reason, byself);
        if (BtyServiceTask.PENDING.equals(c.task.getStatus())) return;
        var done = participations(c).stream().filter(p -> from.equals(p.getPersonnelNo())).toList();
        leave(c, done, reason, true);
        if (BtyServiceTask.IN_SERVICE.equals(c.task.getStatus())) {
            join(c, to.personnelNo(), to.employmentNo(), done.isEmpty() ? null : done.getLast().getParticipationNo());
        }
    }

    /** 提前结束：没做完的步骤跳过，记做了多少、其余作废，之后与完工一样收尾。 */
    private void stop(Locked c, BigDecimal doneQty, String reason) {
        var task = c.task;
        require(RUNNING.contains(task.getStatus()));
        if (doneQty.compareTo(task.getQty()) >= 0) throw BizException.of(ErrorCode.BAD_REQUEST);
        steps.skipUnfinished(c.entity, task.getTaskNo(), c.actor, c.now);
        require(tasks.stop(c.entity, c.store, task.getTaskNo(), task.getVersion(), doneQty, c.now, c.actor) == 1);
        leave(c, participations(c), reason, true);
        if (doneQty.signum() > 0) redos.done(c.order, task, c.actor, c.now);
        audit(c, BeautyAudit.Action.TASK_STOP, reason, "qty", task.getQty(), "doneQty", doneQty);
        settle(c);
    }

    /** 延长或改早：只改这一项占用的预计结束，压到的下一位不动。 */
    private void prolong(Locked c, Instant endAt, boolean allowOverlap) {
        require(RUNNING.contains(c.task.getStatus()) && c.appointment != null);
        var now = c.now.toInstant(ZoneOffset.UTC);
        if (!endAt.equals(endAt.truncatedTo(ChronoUnit.MINUTES)) || !endAt.isAfter(now)
                || endAt.isAfter(now.plus(OverrunReader.MAX_EXTENSION))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        completion.booking(c.appointment, (scope, source, target, plan) -> db.booking.prolong(scope, source, target,
                plan, c.task.getAppointmentItemNo(), endAt, allowOverlap));
        audit(c, BeautyAudit.Action.TASK_EXTEND, null, "endAt", endAt.toString(), "allowOverlap", allowOverlap);
    }

    private void audit(Locked c, BeautyAudit.Action action, String reason, Object... more) {
        var facts = BeautyAudit.facts("workOrderNo", c.order.getWorkOrderNo(),
                "appointmentNo", c.order.getAppointmentNo(), "taskNo", c.task.getTaskNo(),
                "skuNo", c.task.getSkuNo());
        facts.putAll(BeautyAudit.facts(more));
        db.audit.record(action, c.entity, c.store, c.order.getWorkOrderNo(), reason, facts);
    }

    /** 任务了结之后：结束这个项目的占用，剩下的时段立即可约；工单能收尾就收掉整张占用。 */
    private void settle(Locked c) {
        if (c.appointment != null) {
            completion.booking(c.appointment, (scope, source, target, plan) ->
                    db.booking.end(scope, source, target, plan, c.task.getAppointmentItemNo()));
        }
        if (completion.finishIfSettled(c.order, c.actor, c.now) && c.appointment != null) {
            completion.booking(c.appointment, (scope, source, target, plan) ->
                    db.booking.finish(scope, source, target));
        }
    }

    // ---------------------------------------------------------------- 共用

    private WorkOrderCoordinator.TaskExecutionSnapshot snapshot(BtyServiceTask task) {
        return db.json.readValue(task.getExecutionSnapshot(), WorkOrderCoordinator.TaskExecutionSnapshot.class);
    }

    /** 任务冻结的安排里有当前人员（本人任务）。 */
    private void requireAssigned(BtyServiceTask task, ServiceExecutionAccess.Current current) {
        var snapshot = snapshot(task);
        if (snapshot.schemaVersion() != 1) throw BizException.of(ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION);
        if (!ASSIGNED.equals(snapshot.assignmentState()) || snapshot.assignments() == null
                || snapshot.assignments().isEmpty()) {
            throw BeautyReasons.of(ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION,
                    BeautyReasons.RESOURCE_PLAN_REQUIRED);
        }
        if (!assigned(snapshot, task, current)) throw BizException.of(ErrorCode.FORBIDDEN);
    }

    static boolean assigned(WorkOrderCoordinator.TaskExecutionSnapshot snapshot, BtyServiceTask task,
            ServiceExecutionAccess.Current current) {
        return snapshot != null && snapshot.schemaVersion() == 1 && ASSIGNED.equals(snapshot.assignmentState())
                && snapshot.assignments() != null && task.getAppointmentItemNo() != null
                && snapshot.assignments().stream().anyMatch(a -> a != null
                        && task.getAppointmentItemNo().equals(a.appointmentItemNo())
                        && current.personnel().personnelNo().equals(a.personnelNo()));
    }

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
    static boolean replayed(String storedKey, String storedHash, String keyHash, String requestHash) {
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

    static <T> T requireFound(T value) {
        if (value == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return value;
    }

    private static void require(boolean condition) {
        AppointmentPersistence.require(condition);
    }
}

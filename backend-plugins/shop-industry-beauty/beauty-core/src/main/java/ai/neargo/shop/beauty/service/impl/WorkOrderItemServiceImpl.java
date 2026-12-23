package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.booking.policy.ResourcePlanContract;
import ai.neargo.shop.beauty.dto.AddWorkOrderItemReq;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentVO;
import ai.neargo.shop.beauty.dto.CancelWorkOrderReq;
import ai.neargo.shop.beauty.dto.UpdateWorkOrderGoodsReq;
import ai.neargo.shop.beauty.dto.WorkOrderDetailVO;
import ai.neargo.shop.beauty.dto.WorkOrderGoodsVO;
import ai.neargo.shop.beauty.dto.WorkOrderTaskSnapshotVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.service.WorkOrderItemService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;

import org.springframework.dao.DuplicateKeyException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 到店后加项、撤单（TDD-美业加项撤单与排班维护）与改随单买的商品（TDD-美业随单买商品）。前两件都先在事务外把未付的零售门店订单取消，再在一个行业库事务里改
 * 预约、工单、任务与占用，锁序 预约 → 工单 → 任务。
 *
 * <p>加项写成预约的新一版安排：开工、完工都从当前那一版的计划里取自己那一项，所以新项目必须并进同一版。
 */
public final class WorkOrderItemServiceImpl implements WorkOrderItemService {
    /** 加项那一版修订的动作。 */
    private static final String ADD_ITEM = BtyAppointmentArrangement.ADD_ITEM;
    /** 10409 明细：没有预约的工单没有占用，加不了项。 */
    public static final String RESOURCE_PLAN_REQUIRED = BeautyReasons.RESOURCE_PLAN_REQUIRED;
    /** 10409 明细：要撤的项目已经开工或做完。 */
    public static final String TASK_STARTED = BeautyReasons.TASK_STARTED;
    /** 10409 明细：一张工单最多这么多项。 */
    public static final String TOO_MANY_ITEMS = BeautyReasons.TOO_MANY_ITEMS;
    /** 到店撤单释放占用、取消零售订单时记的原因。 */
    static final String STORE_CANCELLED = "BEAUTY_WORK_ORDER_CANCELLED";
    static final String ITEM_ADDED = "BEAUTY_WORK_ORDER_ITEM_ADDED";
    static final String GOODS_CHANGED = "BEAUTY_WORK_ORDER_GOODS_CHANGED";
    private static final int MAX_ITEMS = 10;
    /** 一张工单最多这么多行商品。 */
    private static final int MAX_GOODS = 50;
    private static final String ASSIGNED = "ASSIGNED";
    private static final Set<String> UNSETTLED =
            Set.of(BtyServiceTask.PENDING, BtyServiceTask.IN_SERVICE, BtyServiceTask.PAUSED);

    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final AppointmentMatching matching;
    private final AppointmentCoordinator coordinator;
    private final WorkOrderPreparation preparation;
    private final BeautyMappers.WorkOrderMapper orders;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final BeautyMappers.TradeBindingMapper bindings;
    private final StoreSaleCheckout checkout;
    private final WorkOrderQuery query;
    private final StorePrices prices;
    private final BeautyNotices notices;
    private final Clock clock;

    public WorkOrderItemServiceImpl(AppointmentPersistence db, AppointmentAccess access, AppointmentMatching matching,
            AppointmentCoordinator coordinator, WorkOrderPreparation preparation, BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks, BeautyMappers.TradeBindingMapper bindings,
            StoreSaleCheckout checkout, WorkOrderQuery query, StorePrices prices, BeautyNotices notices,
            Clock clock) {
        this.db = db;
        this.access = access;
        this.matching = matching;
        this.coordinator = coordinator;
        this.preparation = preparation;
        this.orders = orders;
        this.tasks = tasks;
        this.bindings = bindings;
        this.checkout = checkout;
        this.query = query;
        this.prices = prices;
        this.notices = notices;
        this.clock = clock;
    }

    @Override
    public WorkOrderDetailVO addItem(String entity, String store, String actor, String workOrder,
            AddWorkOrderItemReq request, String requestKey) {
        access.merchant(entity, store, actor, true);
        String keyHash = IdempotencyScope.requestHash("BEAUTY_WORK_ORDER_ADD_KEY_V1", entity, store, actor,
                requestKey);
        String requestHash = IdempotencyScope.requestHash("BEAUTY_WORK_ORDER_ADD_V1", workOrder,
                String.valueOf(request.expectedRevision()), request.skuNo(), Objects.toString(request.personnelNo(), ""),
                request.startAt() == null ? "" : request.startAt().toInstant().toString(),
                Objects.toString(request.requestedPersonnelNo(), ""));
        var order = find(entity, store, workOrder);
        if (db.accepted(entity, store, ADD_ITEM, keyHash, requestHash) != null) return query.detail(order);
        AppointmentPersistence.require(order.getVersion() == request.expectedRevision());
        requireWorking(order);
        if (order.getAppointmentNo() == null) throw BeautyReasons.conflict(RESOURCE_PLAN_REQUIRED);
        var existing = db.read(() -> tasks.selectForWorkOrder(entity, store, workOrder));
        if (existing.stream().filter(task -> !voided(task)).count() >= MAX_ITEMS) throw BeautyReasons.conflict(TOO_MANY_ITEMS);

        var at = clock.instant();
        var match = matching.matchAddition(matching.scope(store), request.skuNo(),
                request.personnelNo() == null ? request.requestedPersonnelNo() : request.personnelNo(),
                request.startAt(), busyUntil(order, existing, at), at);
        var definition = preparation.taskSnapshot(match.scope(), match.snapshot().items().getFirst());
        checkout.reverseWorkOrder(entity, store, workOrder, null, ITEM_ADDED);
        try {
            db.industryTx(() -> {
                append(order, match, definition, request.requestedPersonnelNo(), actor, keyHash, requestHash);
                return null;
            });
        } catch (DuplicateKeyException race) {
            // 同键并发：另一次已经加上；不是它就照常抛
            if (db.accepted(entity, store, ADD_ITEM, keyHash, requestHash) == null) throw race;
        }
        return query.detail(find(entity, store, workOrder));
    }

    /** 新项目计入现有占用，写成预约的新一版安排，再建好带技师时段的任务。 */
    private void append(BtyWorkOrder observed, AppointmentMatching.Matched match, WorkOrderTaskSnapshotVO definition,
            String requestedPersonnelNo, String actor, String keyHash, String requestHash) {
        String entity = observed.getEntityNo(), store = observed.getStoreNo();
        var root = lockAppointment(observed);
        var order = orders.selectScopedForUpdate(entity, store, observed.getWorkOrderNo());
        requireWorking(order);
        AppointmentPersistence.require(BtyAppointment.ARRIVED.equals(root.getStatus())
                || BtyAppointment.IN_SERVICE.equals(root.getStatus()));
        var current = db.currentArrangement(root);
        AppointmentPersistence.require(current != null && Objects.equals(root.getHoldNo(), current.getHoldNo()));

        var scope = AppointmentPersistence.scope(root);
        var hold = db.booking.hold(scope, root.getHoldNo()).orElseThrow(() -> BizException.of(ErrorCode.CONFLICT));
        var extended = db.booking.extend(scope, AppointmentPersistence.source(root),
                new BeautyBooking.Target(hold.holdNo(), hold.version()), match.plan());
        if (!extended.succeeded()) throw BeautyReasons.conflict(extended.rejection());

        var before = db.json.readValue(current.getSnapshot(), AppointmentMatching.Snapshot.class);
        var added = match.snapshot().items().getFirst();
        var merged = new AppointmentMatching.Snapshot(join(before.items(), match.snapshot().items()),
                join(before.assignments(), match.snapshot().assignments()),
                Math.addExact(before.priceMinor(), match.snapshot().priceMinor()), before.cancelRule(),
                before.requestedPersonnelNo(), before.requestedByItem());
        db.advance(root, current, BtyAppointmentArrangement.ADD_ITEM, access.actor(), merged,
                mergePlans(current.getFrozenPlan(), match.plan()), latest(root.getEndAt(), utc(match.endAt())),
                keyHash, requestHash);
        coordinator.insertItem(root, added, before.items().size(), requestedPersonnelNo);

        AppointmentPersistence.require(orders.advanceScope(entity, store, order.getWorkOrderNo(), order.getVersion(),
                order.getScopeRevision(), actor, now()) == 1);
        var task = WorkOrderCoordinator.pendingTask(db.json, entity, order.getWorkOrderNo(),
                order.getScopeRevision() + 1, added, ASSIGNED, definition, match.snapshot().assignments());
        AppointmentPersistence.require(tasks.insert(task) == 1);
        notices.tasksOpened(store, root.getAppointmentNo(), List.of(task));
        db.audit.record(BeautyAudit.Action.WORK_ORDER_ADD_ITEM, entity, store, order.getWorkOrderNo(), null,
                BeautyAudit.facts("workOrderNo", order.getWorkOrderNo(), "appointmentNo", root.getAppointmentNo(),
                        "skuNo", added.skuNo(), "priceMinor", added.priceMinor()));
    }

    @Override
    public WorkOrderDetailVO cancel(String entity, String store, String actor, String workOrder,
            CancelWorkOrderReq request, String requestKey) {
        access.merchant(entity, store, actor, true);
        String keyHash = IdempotencyScope.requestHash("BEAUTY_WORK_ORDER_CANCEL_KEY_V1", entity, store, actor,
                requestKey);
        var wanted = new TreeSet<>(request.taskNos());
        String requestHash = IdempotencyScope.requestHash("BEAUTY_WORK_ORDER_CANCEL_V1", workOrder,
                String.valueOf(request.expectedRevision()), request.reason(), String.join(",", wanted));
        var order = find(entity, store, workOrder);
        if (replayed(order, keyHash, requestHash)) return query.detail(order);
        AppointmentPersistence.require(order.getVersion() == request.expectedRevision());
        requireWorking(order);
        var all = db.read(() -> tasks.selectForWorkOrder(entity, store, workOrder));
        var targets = targets(all, wanted);
        checkout.reverseWorkOrder(entity, store, workOrder, targets, STORE_CANCELLED);
        // 全撤：只有商品、没付的单也没人要了
        if (all.stream().filter(task -> !voided(task)).count() == targets.size()) {
            checkout.reverseWorkOrder(entity, store, workOrder, null, STORE_CANCELLED);
        }
        db.industryTx(() -> {
            var appointment = order.getAppointmentNo() == null ? null : lockAppointment(order);
            var locked = orders.selectScopedForUpdate(entity, store, workOrder);
            if (replayed(locked, keyHash, requestHash)) return null;
            requireWorking(locked);
            var voided = new ArrayList<BtyServiceTask>();
            for (String taskNo : targets) { // 按任务号升序加锁
                var task = tasks.selectScopedForUpdate(entity, store, taskNo);
                if (!BtyServiceTask.PENDING.equals(task.getStatus())) throw BeautyReasons.conflict(TASK_STARTED);
                // 取消零售订单之后又被送审或付掉的不能撤
                AppointmentPersistence.require(TaskBindingState.open(task, bindings));
                AppointmentPersistence.require(tasks.voidUnstarted(entity, store, taskNo, task.getVersion(),
                        task.getBindingRevision(), actor, now()) == 1);
                voided.add(task);
            }
            // 只有整张预约随之取消时才会写进库
            if (appointment != null) appointment.setCancelReason(request.reason());
            AppointmentPersistence.require(
                    checkout.settleVoided(locked, appointment, voided, STORE_CANCELLED, actor));
            var after = orders.selectScopedForUpdate(entity, store, workOrder);
            AppointmentPersistence.require(orders.stampAction(entity, store, workOrder, after.getVersion(), keyHash,
                    requestHash, actor, now()) == 1);
            db.audit.record(BeautyAudit.Action.WORK_ORDER_CANCEL, entity, store, workOrder, request.reason(),
                    BeautyAudit.facts("workOrderNo", workOrder, "appointmentNo", order.getAppointmentNo(),
                            "taskNos", targets, "whole", wanted.isEmpty()));
            return null;
        });
        return query.detail(find(entity, store, workOrder));
    }

    @Override
    public WorkOrderDetailVO updateGoods(String entity, String store, String actor, String workOrder,
            UpdateWorkOrderGoodsReq request, String requestKey) {
        access.merchant(entity, store, actor, true);
        String keyHash = IdempotencyScope.requestHash("BEAUTY_WORK_ORDER_GOODS_KEY_V1", entity, store, actor,
                requestKey);
        String requestHash = IdempotencyScope.requestHash("BEAUTY_WORK_ORDER_GOODS_V1", workOrder,
                String.valueOf(request.expectedRevision()), request.skuNo(), String.valueOf(request.quantity()));
        var order = find(entity, store, workOrder);
        if (replayed(order, keyHash, requestHash)) return query.detail(order);
        AppointmentPersistence.require(order.getVersion() == request.expectedRevision() && order.billable());
        // 卖不了的（下架、不是实物、停售）现在就说，不等到结账；库存与限量结账时才判
        if (request.quantity() > 0) prices.requireAddable(entity, store, request.skuNo());
        checkout.reverseWorkOrder(entity, store, workOrder, null, GOODS_CHANGED);
        db.industryTx(() -> {
            var locked = orders.selectScopedForUpdate(entity, store, workOrder);
            if (replayed(locked, keyHash, requestHash)) return null;
            var goods = query.goods(locked);
            // 取消之后又被送审的：那张单按现在的件数建好了，不能改
            if (goods.stream().anyMatch(row -> WorkOrderGoodsVO.UNPAID.equals(row.state()))) {
                throw BeautyReasons.conflict(StoreSaleCheckout.PAYMENT_IN_PROGRESS);
            }
            var lines = changed(goods, request.skuNo(), request.quantity());
            if (lines.size() > MAX_GOODS) throw BeautyReasons.conflict(TOO_MANY_ITEMS);
            AppointmentPersistence.require(orders.updateGoods(entity, store, workOrder, locked.getVersion(),
                    lines.isEmpty() ? null : db.json.writeValueAsString(lines), keyHash, requestHash, actor,
                    now()) == 1);
            db.audit.record(BeautyAudit.Action.WORK_ORDER_GOODS, entity, store, workOrder, null,
                    BeautyAudit.facts("workOrderNo", workOrder, "skuNo", request.skuNo(),
                            "quantity", request.quantity()));
            return null;
        });
        return query.detail(find(entity, store, workOrder));
    }

    /** 这样商品没出账的那一行设成 {@code quantity} 件（0 = 去掉），没有就加在最后；付过、退过的行原样留着。 */
    static List<WorkOrderGoods.Line> changed(List<WorkOrderGoods.Stated> goods, String skuNo, int quantity) {
        var lines = new ArrayList<WorkOrderGoods.Line>();
        boolean found = false;
        for (var row : goods) {
            var line = row.line();
            if (!WorkOrderGoodsVO.UNBILLED.equals(row.state()) || !skuNo.equals(line.skuNo())) {
                lines.add(line);
                continue;
            }
            found = true;
            if (quantity > 0) lines.add(new WorkOrderGoods.Line(line.lineRef(), skuNo, quantity));
        }
        if (!found && quantity > 0) lines.add(new WorkOrderGoods.Line(BizKey.next("BTGL"), skuNo, quantity));
        return lines;
    }

    /** 要撤的任务：没指定就是整单还没作废的；有一项开工了就一项都不撤。 */
    private static Set<String> targets(List<BtyServiceTask> all, Set<String> wanted) {
        var live = all.stream().filter(task -> !voided(task))
                .filter(task -> wanted.isEmpty() || wanted.contains(task.getTaskNo())).toList();
        if (live.isEmpty() || !wanted.isEmpty() && live.size() != wanted.size()) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        if (!live.stream().allMatch(task -> BtyServiceTask.PENDING.equals(task.getStatus()))) {
            throw BeautyReasons.conflict(TASK_STARTED);
        }
        var result = new TreeSet<String>();
        live.forEach(task -> result.add(task.getTaskNo()));
        return result;
    }

    // ---------------------------------------------------------------- 共用

    /**
     * 顾客现在能接着做下一项的时刻：现在，或还没做完的项目里最晚的占用结束（正在做的看占用现在的预计结束，延长过就更晚；
     * 没开工的看安排）；进到下一个五分钟格，前一项占着的那一格不能再约。
     */
    private Instant busyUntil(BtyWorkOrder order, List<BtyServiceTask> all, Instant at) {
        var root = db.root(order.getEntityNo(), order.getStoreNo(), order.getAppointmentNo());
        var using = db.booking.inUse(AppointmentPersistence.scope(root), root.getHoldNo()).stream()
                .collect(Collectors.groupingBy(BeautyBooking.InUse::itemNo));
        var latest = all.stream().filter(task -> UNSETTLED.contains(task.getStatus()))
                .flatMap(task -> using.containsKey(task.getAppointmentItemNo())
                        ? using.get(task.getAppointmentItemNo()).stream().map(BeautyBooking.InUse::expectedEndAt)
                        : arrangedEnds(task))
                .reduce(at, (left, right) -> right.isAfter(left) ? right : left);
        return Instant.ofEpochSecond(Math.ceilDiv(latest.getEpochSecond(), 300L) * 300);
    }

    private Stream<Instant> arrangedEnds(BtyServiceTask task) {
        var assignments = db.json.readValue(task.getExecutionSnapshot(),
                WorkOrderCoordinator.TaskExecutionSnapshot.class).assignments();
        return assignments == null ? Stream.of() : assignments.stream().map(AppointmentAssignmentVO::endAt)
                .filter(Objects::nonNull).map(OffsetDateTime::toInstant);
    }

    private static String mergePlans(String current, String added) {
        var before = ResourcePlanContract.decode(current);
        var after = ResourcePlanContract.decode(added);
        var resources = new HashSet<String>();
        Stream.concat(before.demands().stream(), after.demands().stream())
                .forEach(demand -> resources.add(demand.resourceNo()));
        if (resources.size() > MAX_ITEMS) throw BeautyReasons.conflict(TOO_MANY_ITEMS); // 一份计划最多十个资源
        return ResourcePlanContract.encode(join(before.demands(), after.demands()),
                join(before.qualifications(), after.qualifications()));
    }

    private static <T> List<T> join(List<T> left, List<T> right) {
        return Stream.concat(left.stream(), right.stream()).toList();
    }

    private static LocalDateTime latest(LocalDateTime left, LocalDateTime right) {
        return right.isAfter(left) ? right : left;
    }

    private static LocalDateTime utc(OffsetDateTime value) {
        return value.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    private static boolean voided(BtyServiceTask task) {
        return BtyServiceTask.VOIDED.equals(task.getStatus());
    }

    private static void requireWorking(BtyWorkOrder order) {
        AppointmentPersistence.require(order != null && !order.getScopeFrozen()
                && (BtyWorkOrder.OPEN.equals(order.getStatus()) || BtyWorkOrder.IN_SERVICE.equals(order.getStatus())));
    }

    private static boolean replayed(BtyWorkOrder order, String keyHash, String requestHash) {
        return ServiceTaskWorkflowServiceImpl.replayed(order.getActionKeyHash(), order.getActionHash(), keyHash,
                requestHash);
    }

    private BtyAppointment lockAppointment(BtyWorkOrder order) {
        return ServiceTaskWorkflowServiceImpl.requireFound(db.roots.selectScopedForUpdate(order.getEntityNo(),
                order.getStoreNo(), order.getAppointmentNo()));
    }

    private BtyWorkOrder find(String entity, String store, String workOrder) {
        return ServiceTaskWorkflowServiceImpl.requireFound(
                db.read(() -> orders.selectScoped(entity, store, workOrder)));
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant().truncatedTo(ChronoUnit.MILLIS), ZoneOffset.UTC);
    }
}

package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.booking.entity.RsvResource;
import ai.neargo.shop.beauty.booking.mapper.BookingMappers;
import ai.neargo.shop.beauty.booking.policy.ItemReplacement;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentVO;
import ai.neargo.shop.beauty.dto.AppointmentPlanItemVO;
import ai.neargo.shop.beauty.dto.AssigneeCandidateVO;
import ai.neargo.shop.beauty.dto.AssigneeUnavailableReason;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 一项服务换技师时占用、预约安排与任务安排怎么变（TDD-美业换人接手与提前结束 规则 1–4）。参与段由任务流程自己记，
 * 见 {@link ServiceTaskWorkflowServiceImpl}。当前是谁在做，只认任务执行快照里的安排。
 */
public final class TaskReassignment {
    /** 10409 明细：接手的人不在职、不会做、请了假、不在班或没空。 */
    public static final String STAFF_UNAVAILABLE = BeautyReasons.STAFF_UNAVAILABLE;
    /** 10409 明细：当前技师已经不是要换下的那位。 */
    public static final String STAFF_CHANGED = BeautyReasons.STAFF_CHANGED;
    /** 查任职一次最多问这么多人。 */
    private static final int PERSONNEL_BATCH = 200;

    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final BookingMappers.ResourceMapper resources;
    private final ObjectProvider<PersonnelFactsPort> personnel;
    private final ServiceCompletion completion;
    private final Clock clock;

    public TaskReassignment(AppointmentPersistence db, AppointmentAccess access, BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks, BookingMappers.ResourceMapper resources,
            ObjectProvider<PersonnelFactsPort> personnel, Clock clock) {
        this.db = db;
        this.access = access;
        this.tasks = tasks;
        this.resources = resources;
        this.personnel = personnel;
        this.completion = new ServiceCompletion(db, orders, tasks);
        this.clock = clock;
    }

    /** 接手的人：本店在职，名下有可约资源。 */
    record Assignee(String personnelNo, String displayName, String employmentNo, String resourceNo) { }

    /** 按人找接手的人；不在职或没有排班资源时没空可接。要问平台，必须在事务外。 */
    Assignee assignee(String entity, String store, String personnelNo) {
        var rows = db.read(() -> resources.selectList(Wrappers.<RsvResource>lambdaQuery()
                .eq(RsvResource::getTenantNo, BeautyTenant.NO).eq(RsvResource::getEntityNo, entity)
                .eq(RsvResource::getPersonnelNo, personnelNo)));
        return employed(entity, store, rows).stream().findFirst().orElseThrow(TaskReassignment::staffUnavailable);
    }

    private List<Assignee> employed(String entity, String store, Collection<RsvResource> staff) {
        var byPerson = staff.stream().filter(row -> row.getPersonnelNo() != null)
                .collect(Collectors.toMap(RsvResource::getPersonnelNo, RsvResource::getResourceNo));
        var people = List.copyOf(byPerson.keySet());
        List<Assignee> result = new ArrayList<>();
        for (int i = 0; i < people.size(); i += PERSONNEL_BATCH) {
            var batch = Set.copyOf(people.subList(i, Math.min(people.size(), i + PERSONNEL_BATCH)));
            for (var fact : personnel.getObject().getBatch(new PersonnelFactsPort.Query(BeautyTenant.NO, entity, store,
                    batch, clock.instant()))) {
                if (!batch.contains(fact.personnelNo())) continue;
                String name = fact.displayName() == null || fact.displayName().isBlank() ? fact.personnelNo()
                        : fact.displayName();
                result.add(new Assignee(fact.personnelNo(), name, fact.assignmentNo(), byPerson.get(fact.personnelNo())));
            }
        }
        return result;
    }

    /**
     * 现在能接手的人，按名字排；{@code from} 是可以换下的人（几位一起做的，能换下其中任何一位就算）。做完、作废的任务没有。
     * 与提交同一套核对，只是不加锁。{@code includeUnavailable} 时接不了的也列在后面，带原因。必须在事务外。
     */
    List<AssigneeCandidateVO> candidates(BtyAppointment appointment, BtyServiceTask task, Set<String> from,
            boolean includeUnavailable) {
        var arrangement = appointment == null ? null : db.currentArrangement(appointment);
        if (arrangement == null || !BtyServiceTask.UNFINISHED.contains(task.getStatus())) return List.of();
        String entity = appointment.getEntityNo(), store = appointment.getStoreNo();
        var assigned = assignments(task);
        var working = assigned.stream().map(AppointmentAssignmentVO::personnelNo).collect(Collectors.toSet());
        var replaceable = assigned.stream().filter(a -> a.personnelNo() != null && from.contains(a.personnelNo()))
                .map(AppointmentAssignmentVO::resourceNo).distinct().toList();
        if (replaceable.isEmpty()) return List.of();
        var staff = db.read(() -> resources.selectCandidateRows(BeautyTenant.NO, entity, store)).stream()
                .filter(row -> row.getPersonnelNo() != null && !working.contains(row.getPersonnelNo())).toList();
        return employed(entity, store, staff).stream()
                .map(person -> new AssigneeCandidateVO(person.personnelNo(), person.displayName(),
                        obstacle(appointment, arrangement, task, replaceable, person.resourceNo())))
                .filter(person -> includeUnavailable || person.unavailableReason() == null)
                .sorted(Comparator.comparing((AssigneeCandidateVO person) -> person.unavailableReason() != null)
                        .thenComparing(AssigneeCandidateVO::displayName)
                        .thenComparing(AssigneeCandidateVO::personnelNo)).toList();
    }

    /** 能换下其中任何一位就为空；都不行时说换下第一位时的原因。 */
    private AssigneeUnavailableReason obstacle(BtyAppointment appointment, BtyAppointmentArrangement arrangement,
            BtyServiceTask task, List<String> replaceable, String to) {
        AssigneeUnavailableReason first = null;
        for (var from : replaceable) {
            var reason = obstacle(appointment, arrangement, task, from, to);
            if (reason == null) return null;
            if (first == null) first = reason;
        }
        return first;
    }

    private AssigneeUnavailableReason obstacle(BtyAppointment appointment, BtyAppointmentArrangement arrangement,
            BtyServiceTask task, String from, String to) {
        var scope = AppointmentPersistence.scope(appointment);
        String item = task.getAppointmentItemNo(), plan = arrangement.getFrozenPlan();
        if (!BtyServiceTask.PENDING.equals(task.getStatus())) {
            return db.booking.handOverObstacle(scope, appointment.getHoldNo(), plan, item,
                    new BeautyBooking.HandOver(from, to, null));
        }
        var next = ItemReplacement.of(plan, item, from, to, clock.instant());
        return next == null ? AssigneeUnavailableReason.OTHER
                : db.booking.reassignObstacle(scope, appointment.getHoldNo(), plan, next.plan(), item, to);
    }

    /**
     * 换人：占用、预约安排（没开工的才写新的一版）与任务安排。调用者已锁预约、工单与任务，并且在行业库事务里；拒绝时整笔回滚。
     */
    void reassign(BtyAppointment appointment, BtyServiceTask task, String fromPersonnel, Assignee to, String reason,
            String actor, LocalDateTime now) {
        var assigned = assignments(task);
        var from = assigned.stream().filter(a -> fromPersonnel.equals(a.personnelNo()))
                .map(AppointmentAssignmentVO::resourceNo).collect(Collectors.toSet());
        if (appointment == null || from.size() != 1) throw BeautyReasons.conflict(STAFF_CHANGED);
        if (assigned.stream().anyMatch(a -> to.personnelNo().equals(a.personnelNo()))) throw staffUnavailable();
        String replaced = from.iterator().next();
        var handover = new WorkOrderCoordinator.Handover(fromPersonnel, to.personnelNo(), reason,
                now.atOffset(ZoneOffset.UTC));
        if (BtyServiceTask.PENDING.equals(task.getStatus())) {
            reassignUnstarted(appointment, task, replaced, to, handover, actor, now);
        } else {
            completion.booking(appointment, (scope, source, target, plan) -> staffOutcome(db.booking.handOver(scope,
                    source, target, plan, task.getAppointmentItemNo(),
                    new BeautyBooking.HandOver(replaced, to.resourceNo(), reason))));
            save(task, swap(assigned, replaced, to, null), null, handover, actor, now);
        }
    }

    private void reassignUnstarted(BtyAppointment appointment, BtyServiceTask task, String from, Assignee to,
            WorkOrderCoordinator.Handover handover, String actor, LocalDateTime now) {
        String item = task.getAppointmentItemNo();
        var current = db.currentArrangement(appointment);
        AppointmentPersistence.require(current != null);
        var next = ItemReplacement.of(current.getFrozenPlan(), item, from, to.resourceNo(),
                now.toInstant(ZoneOffset.UTC));
        if (next == null) throw staffUnavailable();
        completion.booking(appointment, (scope, source, target, plan) -> staffOutcome(
                db.booking.reassignItem(scope, source, target, plan, next.plan(), item)));

        var before = db.json.readValue(current.getSnapshot(), AppointmentMatching.Snapshot.class);
        var items = before.items().stream()
                .map(i -> item.equals(i.appointmentItemNo()) ? shifted(i, next) : i).toList();
        var arranged = before.assignments().stream().map(a -> item.equals(a.appointmentItemNo())
                ? swap(a, from, to, next) : a).toList();
        var end = items.stream().map(i -> i.serviceEndAt().withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime())
                .max(Comparator.naturalOrder()).orElseThrow();
        db.advance(appointment, current, BtyAppointmentArrangement.CHANGE_STAFF, access.actor(),
                new AppointmentMatching.Snapshot(items, arranged, before.priceMinor(), before.cancelRule(),
                        before.requestedPersonnelNo()),
                next.plan(), end.isAfter(appointment.getEndAt()) ? end : appointment.getEndAt(), null, null);
        save(task, swap(assignments(task), from, to, next), next, handover, actor, now);
    }

    private static List<AppointmentAssignmentVO> swap(List<AppointmentAssignmentVO> assignments, String from,
            Assignee to, ItemReplacement next) {
        return assignments.stream().map(a -> swap(a, from, to, next)).toList();
    }

    /** {@code next} 为空时只换人，时间照旧。 */
    private static AppointmentAssignmentVO swap(AppointmentAssignmentVO a, String from, Assignee to,
            ItemReplacement next) {
        boolean replaced = from.equals(a.resourceNo());
        return new AppointmentAssignmentVO(a.appointmentItemNo(), a.requirementNo(),
                replaced ? to.personnelNo() : a.personnelNo(), replaced ? to.resourceNo() : a.resourceNo(),
                next == null ? a.startAt() : utc(next.start(a.startAt().toInstant(), replaced)),
                next == null ? a.endAt() : utc(next.end(a.endAt().toInstant())));
    }

    private static AppointmentPlanItemVO shifted(AppointmentPlanItemVO i, ItemReplacement next) {
        return new AppointmentPlanItemVO(i.appointmentItemNo(), i.skuNo(), i.goodsNo(), i.definitionVersionNo(),
                i.qty(), i.priceMinor(), i.durationMin(), i.serviceStartAt().plus(next.shift()),
                i.serviceEndAt().plus(next.shift()), i.goodsRevision(), i.skuRevision(), i.requestedPersonnelNo());
    }

    private void save(BtyServiceTask task, List<AppointmentAssignmentVO> assignments, ItemReplacement next,
            WorkOrderCoordinator.Handover handover, String actor, LocalDateTime now) {
        var old = snapshot(task);
        var value = new WorkOrderCoordinator.TaskExecutionSnapshot(old.schemaVersion(), old.assignmentState(),
                old.taskSnapshot(), assignments,
                next == null ? old.plannedStartAt() : old.plannedStartAt().plus(next.shift()),
                next == null ? old.plannedEndAt() : old.plannedEndAt().plus(next.shift()), handover);
        AppointmentPersistence.require(tasks.changeAssignments(task.getEntityNo(), task.getTaskNo(),
                task.getVersion(), db.json.writeValueAsString(value), actor, now) == 1);
    }

    private List<AppointmentAssignmentVO> assignments(BtyServiceTask task) {
        var assignments = snapshot(task).assignments();
        return assignments == null ? List.of() : assignments;
    }

    private WorkOrderCoordinator.TaskExecutionSnapshot snapshot(BtyServiceTask task) {
        return db.json.readValue(task.getExecutionSnapshot(), WorkOrderCoordinator.TaskExecutionSnapshot.class);
    }

    /** 引擎拒绝换人，对店里都是同一句：这位现在接不了。 */
    private static BeautyBooking.Outcome staffOutcome(BeautyBooking.Outcome outcome) {
        return outcome.succeeded() ? outcome : BeautyBooking.Outcome.rejected(STAFF_UNAVAILABLE);
    }

    private static BizException staffUnavailable() {
        return BeautyReasons.conflict(STAFF_UNAVAILABLE);
    }

    private static OffsetDateTime utc(Instant at) {
        return at.atOffset(ZoneOffset.UTC);
    }
}

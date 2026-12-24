package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyServiceAftersale;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.ReceptionIdentity.VerifiedIdentity;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 免费补做的预约（TDD-美业核心流程补齐-第二批 5.29）：哪条售后排了哪笔、哪一项不用付款、能不能重排，只在这里判断。
 *
 * <p>凭据只有一个：售后行上的 {@code redo_appointment_no}，与建预约同一个事务写下。免费的是那笔预约开单时带进来的项目，
 * 到店后加的照旧要付。
 */
public final class RedoAppointments {
    private static final Set<String> GONE = Set.of(BtyAppointment.CANCELLED, BtyAppointment.NO_SHOW);

    private final AppointmentPersistence db;
    private final BeautyMappers.WorkOrderMapper orders;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final BeautyMappers.ServiceAftersaleMapper aftersales;

    public RedoAppointments(AppointmentPersistence db, BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks, BeautyMappers.ServiceAftersaleMapper aftersales) {
        this.db = db;
        this.orders = orders;
        this.tasks = tasks;
        this.aftersales = aftersales;
    }

    /** 可以排的一条补做：原来做的是哪个 SKU、给谁做的。 */
    record Redo(BtyServiceAftersale aftersale, String skuNo, VerifiedIdentity customer) {
        /** 只能是原来那一项，做一次。 */
        void requireOnly(List<String> skuNos, int count) {
            if (count != 1 || !List.of(skuNo).equals(skuNos)) {
                throw BeautyReasons.conflict(BeautyReasons.REDO_ITEMS_FIXED);
            }
        }
    }

    /** 批准了、还没排或上次没做成的；不在本店的当作没有。 */
    Redo schedulable(String entity, String store, String aftersaleNo) {
        return db.read(() -> {
            var row = aftersales.selectOne(Wrappers.<BtyServiceAftersale>lambdaQuery()
                    .eq(BtyServiceAftersale::getTenantNo, BeautyTenant.NO)
                    .eq(BtyServiceAftersale::getEntityNo, entity).eq(BtyServiceAftersale::getStoreNo, store)
                    .eq(BtyServiceAftersale::getAftersaleNo, aftersaleNo));
            if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
            AppointmentPersistence.require(BtyServiceAftersale.REDO_PENDING.equals(row.getStatus()));
            requireFree(row);
            var order = orders.selectScoped(entity, store, row.getWorkOrderNo());
            var task = tasks.selectForWorkOrder(entity, store, row.getWorkOrderNo()).stream()
                    .filter(each -> each.getTaskNo().equals(row.getTaskNo())).findFirst().orElseThrow();
            return new Redo(row, task.getSkuNo(), new VerifiedIdentity(order.getIdentityKind(), order.getIdentityRef()));
        });
    }

    /** 建预约的同一个事务里登记；同时排的只有一个成。 */
    void schedule(Redo redo, BtyAppointment root, String actor) {
        var row = redo.aftersale();
        if (aftersales.scheduleRedo(row.getEntityNo(), row.getAftersaleNo(), row.getVersion(), root.getAppointmentNo(),
                actor, AppointmentPersistence.now()) != 1) {
            throw BeautyReasons.conflict(BeautyReasons.REDO_SCHEDULED);
        }
        db.audit.record(BeautyAudit.Action.AFTERSALE_REDO_SCHEDULE, row.getEntityNo(), row.getStoreNo(),
                row.getWorkOrderNo(), null, BeautyAudit.facts("aftersaleNo", row.getAftersaleNo(),
                        "appointmentNo", root.getAppointmentNo()));
    }

    /** 没有预约占着它。 */
    void requireFree(BtyServiceAftersale row) {
        if (holding(row.getEntityNo(), List.of(row)).containsKey(row.getAftersaleNo())) {
            throw BeautyReasons.conflict(BeautyReasons.REDO_SCHEDULED);
        }
    }

    /**
     * 售后号 → 占着它的预约。预约取消、爽约，或开了单而那一项作废（撤单、一点没做）的不算占着，可以重排。
     * 在排的那一刻看，取消的各处不用管。
     */
    Map<String, String> holding(String entity, Collection<BtyServiceAftersale> rows) {
        var numbers = rows.stream().map(BtyServiceAftersale::getRedoAppointmentNo).filter(Objects::nonNull).toList();
        if (numbers.isEmpty()) return Map.of();
        return db.read(() -> {
            var released = db.roots.selectList(Wrappers.<BtyAppointment>lambdaQuery()
                            .eq(BtyAppointment::getTenantNo, BeautyTenant.NO).eq(BtyAppointment::getEntityNo, entity)
                            .in(BtyAppointment::getAppointmentNo, numbers).in(BtyAppointment::getStatus, GONE)).stream()
                    .map(BtyAppointment::getAppointmentNo).collect(Collectors.toCollection(HashSet::new));
            var opened = orders.selectList(Wrappers.<BtyWorkOrder>lambdaQuery()
                            .eq(BtyWorkOrder::getTenantNo, BeautyTenant.NO).eq(BtyWorkOrder::getEntityNo, entity)
                            .in(BtyWorkOrder::getAppointmentNo, numbers)).stream()
                    .collect(Collectors.toMap(BtyWorkOrder::getWorkOrderNo, BtyWorkOrder::getAppointmentNo));
            if (!opened.isEmpty()) {
                tasks.selectList(Wrappers.<BtyServiceTask>lambdaQuery()
                                .eq(BtyServiceTask::getTenantNo, BeautyTenant.NO).eq(BtyServiceTask::getEntityNo, entity)
                                .in(BtyServiceTask::getWorkOrderNo, opened.keySet())
                                .eq(BtyServiceTask::getScopeRevision, BtyWorkOrder.OPENING_SCOPE)
                                .eq(BtyServiceTask::getStatus, BtyServiceTask.VOIDED))
                        .forEach(task -> released.add(opened.get(task.getWorkOrderNo())));
            }
            return rows.stream().filter(row -> row.getRedoAppointmentNo() != null
                            && !released.contains(row.getRedoAppointmentNo()))
                    .collect(Collectors.toMap(BtyServiceAftersale::getAftersaleNo,
                            BtyServiceAftersale::getRedoAppointmentNo));
        });
    }

    /** 预约号 → 它在给哪条售后补做；普通预约不在里面。 */
    Map<String, String> aftersales(Collection<String> entities, Collection<String> appointmentNos) {
        var numbers = appointmentNos.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (numbers.isEmpty()) return Map.of();
        return db.read(() -> aftersales.selectList(Wrappers.<BtyServiceAftersale>lambdaQuery()
                        .eq(BtyServiceAftersale::getTenantNo, BeautyTenant.NO)
                        .in(BtyServiceAftersale::getEntityNo, entities)
                        .in(BtyServiceAftersale::getRedoAppointmentNo, numbers))).stream()
                .collect(Collectors.toMap(BtyServiceAftersale::getRedoAppointmentNo,
                        BtyServiceAftersale::getAftersaleNo));
    }

    String aftersaleOf(String entity, String appointmentNo) {
        return appointmentNo == null ? null : aftersales(List.of(entity), List.of(appointmentNo)).get(appointmentNo);
    }

    /** 这张服务单在给哪条售后补做；普通的为空。 */
    String aftersaleOf(BtyWorkOrder order) {
        return aftersaleOf(order.getEntityNo(), order.getAppointmentNo());
    }

    /** 补做的服务单里，不收钱的是开单时带进来的那一项。 */
    static boolean free(String aftersaleNo, BtyServiceTask task) {
        return aftersaleNo != null && BtyWorkOrder.OPENING_SCOPE == task.getScopeRevision();
    }

    /** 免费那一项做了（哪怕一部分）：同一事务里把售后记成已补做。 */
    void done(BtyWorkOrder order, BtyServiceTask task, String actor, LocalDateTime now) {
        if (!free(aftersaleOf(order), task)) return;
        var row = aftersales.selectOne(Wrappers.<BtyServiceAftersale>lambdaQuery()
                .eq(BtyServiceAftersale::getTenantNo, BeautyTenant.NO)
                .eq(BtyServiceAftersale::getEntityNo, order.getEntityNo())
                .eq(BtyServiceAftersale::getRedoAppointmentNo, order.getAppointmentNo()));
        row.setStatus(BtyServiceAftersale.REDO_DONE);
        row.setRedoneAt(now);
        row.setRedoneBy(actor);
        AppointmentPersistence.require(aftersales.advance(row, BtyServiceAftersale.REDO_PENDING, actor, now) == 1);
        db.audit.record(BeautyAudit.Action.AFTERSALE_REDO_DONE, row.getEntityNo(), row.getStoreNo(),
                row.getWorkOrderNo(), null, BeautyAudit.facts("aftersaleNo", row.getAftersaleNo(),
                        "appointmentNo", order.getAppointmentNo(), "taskNo", task.getTaskNo()));
    }
}

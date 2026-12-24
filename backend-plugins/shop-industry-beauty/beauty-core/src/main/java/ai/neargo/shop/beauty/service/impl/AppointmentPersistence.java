package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.booking.policy.ResourcePlanContract;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
import ai.neargo.shop.beauty.entity.BtyAppointmentItem;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 预约的本地持久化原语（TDD-美业预约收口行业库 §2.2）：预约单、明细、修订、资源占用与服务执行都在行业库，
 * 一次变更一个 {@code INDUSTRY_TX_MANAGER} 事务。没有跨方命令、回执与在途闸门。
 */
public final class AppointmentPersistence {
    final BeautyMappers.AppointmentMapper roots;
    final BeautyMappers.AppointmentArrangementMapper arrangements;
    final BeautyMappers.AppointmentItemMapper items;
    final BeautyBooking booking;
    final ObjectMapper json;
    /** 店里的关键动作在各自的事务里记到这里。 */
    final BeautyAudit audit;
    private final TransactionTemplate writes;

    public AppointmentPersistence(BeautyMappers.AppointmentMapper roots,
            BeautyMappers.AppointmentArrangementMapper arrangements, BeautyMappers.AppointmentItemMapper items,
            BeautyBooking booking, ObjectMapper json, BeautyAudit audit, PlatformTransactionManager industry) {
        this.roots = roots;
        this.arrangements = arrangements;
        this.items = items;
        this.booking = booking;
        this.json = json;
        this.audit = audit;
        writes = new TransactionTemplate(industry);
        writes.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 行业库写事务：预约与服务执行同一个库。 */
    public <T> T tx(Supplier<T> body) {
        return DataScopeContext.executeWithoutScope(() -> writes.execute(status -> body.get()));
    }

    /** 与 {@link #tx} 相同；保留给服务执行一侧的调用点。 */
    public <T> T industryTx(Supplier<T> body) {
        return tx(body);
    }

    public <T> T read(Supplier<T> body) { return DataScopeContext.executeWithoutScope(body); }

    /** 只保留属于这张工单来源预约的任务：明细不存在、已删除或属于别的预约的任务不暴露。 */
    public List<BtyServiceTask> ownedTasks(String entity, String appointmentNo, List<BtyServiceTask> rows) {
        var itemNos = rows.stream().map(BtyServiceTask::getAppointmentItemNo).filter(Objects::nonNull).distinct()
                .toList();
        if (itemNos.isEmpty()) { return rows; }
        var owned = read(() -> items.selectList(Wrappers.<BtyAppointmentItem>lambdaQuery()
                        .eq(BtyAppointmentItem::getTenantNo, BeautyTenant.NO)
                        .eq(BtyAppointmentItem::getEntityNo, entity)
                        .in(BtyAppointmentItem::getAppointmentItemNo, itemNos)
                        .eq(BtyAppointmentItem::getDeleted, 0)))
                .stream().filter(item -> Objects.equals(item.getAppointmentNo(), appointmentNo))
                .map(BtyAppointmentItem::getAppointmentItemNo).collect(Collectors.toSet());
        return rows.stream().filter(task -> task.getAppointmentItemNo() == null
                || owned.contains(task.getAppointmentItemNo())).toList();
    }

    /** 这些预约里标了顾客指定的项目：预约项目号 → 技师。没指定的不在里面。 */
    Map<String, String> requestedPersonnel(Collection<String> entities, Collection<String> appointmentNos) {
        if (appointmentNos.isEmpty()) { return Map.of(); }
        return read(() -> items.selectList(Wrappers.<BtyAppointmentItem>lambdaQuery()
                        .eq(BtyAppointmentItem::getTenantNo, BeautyTenant.NO)
                        .in(BtyAppointmentItem::getEntityNo, entities)
                        .in(BtyAppointmentItem::getAppointmentNo, appointmentNos)
                        .isNotNull(BtyAppointmentItem::getRequestedPersonnelNo)
                        .eq(BtyAppointmentItem::getDeleted, 0)))
                .stream().collect(Collectors.toMap(BtyAppointmentItem::getAppointmentItemNo,
                        BtyAppointmentItem::getRequestedPersonnelNo));
    }

    public BtyAppointment root(String number) {
        return read(() -> roots.selectOne(Wrappers.<BtyAppointment>lambdaQuery()
                .eq(BtyAppointment::getTenantNo, BeautyTenant.NO).eq(BtyAppointment::getAppointmentNo, number)));
    }

    /**
     * 到店之后安排变了（加项、换技师）：照当前这一版的顾客、规则与开始时间写一版新的，直接生效，预约单指向它。占用已由调用者在
     * 同一事务里改好，占用号不变。请求键没有时传空（防重记在任务上）。
     */
    void advance(BtyAppointment root, BtyAppointmentArrangement current, String action, AppointmentAccess.Actor actor,
            AppointmentMatching.Snapshot snapshot, String plan, LocalDateTime endAt, String keyHash,
            String requestHash) {
        var now = now();
        var row = new BtyAppointmentArrangement();
        row.setEntityNo(root.getEntityNo());
        row.setStoreNo(root.getStoreNo());
        row.setAppointmentNo(root.getAppointmentNo());
        row.setPreviewNo(BizKey.next("BTPR"));
        row.setChangeNo(BizKey.next("BTOP"));
        row.setRequestKeyHash(keyHash);
        row.setRequestHash(requestHash);
        row.setArrangementRevision(arrangements.nextRevision(root.getEntityNo(), root.getStoreNo(),
                root.getAppointmentNo()));
        row.setAction(action);
        row.setStatus(BtyAppointmentArrangement.CONFIRMED);
        row.setHoldNo(root.getHoldNo());
        row.setSnapshot(json.writeValueAsString(snapshot));
        row.setFrozenPlan(plan);
        row.setPlanHash(ResourcePlanContract.hash(plan));
        row.setStartAt(root.getStartAt());
        row.setEndAt(endAt);
        row.setTimezone(root.getTimezone());
        row.setPolicyVersionNo(root.getPolicyVersionNo());
        row.setCustomerRef(root.getCustomerRef());
        row.setGuestRef(root.getGuestRef());
        row.setPartySize(current.getPartySize());
        row.setActorNo(actor.operatorNo());
        row.setActorRealm(actor.realm());
        row.setActorKind(actor.subjectKind());
        row.setBasedOnRevision(root.getVersion());
        row.setExpiresAt(now);
        arrangements.insert(row);
        arrangements.supersedeBefore(root.getEntityNo(), root.getStoreNo(), root.getAppointmentNo(),
                row.getArrangementRevision(), actor.operatorNo(), now);
        root.setCurrentRevision(row.getArrangementRevision());
        root.setEndAt(endAt);
        require(roots.updateById(root) == 1);
    }

    /** 按主体与门店取预约：别的门店的预约与不存在的一样查不到。 */
    public BtyAppointment root(String entity, String store, String number) {
        return read(() -> roots.selectOne(Wrappers.<BtyAppointment>lambdaQuery()
                .eq(BtyAppointment::getTenantNo, BeautyTenant.NO).eq(BtyAppointment::getEntityNo, entity)
                .eq(BtyAppointment::getStoreNo, store).eq(BtyAppointment::getAppointmentNo, number)));
    }

    public BtyAppointment lock(BtyAppointment root) {
        return roots.selectScopedForUpdate(root.getEntityNo(), root.getStoreNo(), root.getAppointmentNo());
    }

    /** 预约单当前生效的修订号；还没有生效版（新约被拒）为空。只读，不加锁。 */
    public Long currentRevision(BtyAppointment root) {
        var fresh = read(() -> roots.selectById(root.getId()));
        require(fresh != null);
        return fresh.getCurrentRevision() == null || fresh.getCurrentRevision() == 0 ? null
                : fresh.getCurrentRevision();
    }

    /** 当前生效的那一版修订；没有为空。 */
    public BtyAppointmentArrangement currentArrangement(BtyAppointment root) {
        Long revision = currentRevision(root);
        return revision == null ? null : arrangement(root, revision);
    }

    /** 预约单的某一版修订；没有这一版为空。 */
    BtyAppointmentArrangement arrangement(BtyAppointment root, long revision) {
        return read(() -> arrangements.selectOne(Wrappers.<BtyAppointmentArrangement>lambdaQuery()
                .eq(BtyAppointmentArrangement::getTenantNo, BeautyTenant.NO)
                .eq(BtyAppointmentArrangement::getEntityNo, root.getEntityNo())
                .eq(BtyAppointmentArrangement::getAppointmentNo, root.getAppointmentNo())
                .eq(BtyAppointmentArrangement::getArrangementRevision, revision)));
    }

    /** 预览即草稿修订；确认后同一行升为生效版，按预览号仍能找到。 */
    public BtyAppointmentArrangement preview(String number) {
        var value = read(() -> arrangements.selectOne(Wrappers.<BtyAppointmentArrangement>lambdaQuery()
                .eq(BtyAppointmentArrangement::getTenantNo, BeautyTenant.NO).eq(BtyAppointmentArrangement::getPreviewNo,
                        number)));
        if (value == null) { throw BizException.of(ErrorCode.NOT_FOUND); }
        return value;
    }

    /** 按变更号取这次变更；不存在 404。 */
    public AppointmentChange operation(String number) {
        var value = changeOrNull(number);
        if (value == null) { throw BizException.of(ErrorCode.NOT_FOUND); }
        return value;
    }

    AppointmentChange changeOrNull(String number) {
        if (number == null) { return null; }
        var revision = read(() -> arrangements.selectOne(Wrappers.<BtyAppointmentArrangement>lambdaQuery()
                .eq(BtyAppointmentArrangement::getTenantNo, BeautyTenant.NO)
                .eq(BtyAppointmentArrangement::getChangeNo, number)));
        return revision == null ? null : AppointmentChange.of(revision);
    }

    /** 按请求键找已受理的变更：摘要不同即冲突（§2.3）。 */
    AppointmentChange accepted(String entity, String store, String action, String keyHash, String requestHash) {
        var revision = read(() -> arrangements.selectOne(Wrappers.<BtyAppointmentArrangement>lambdaQuery()
                .eq(BtyAppointmentArrangement::getTenantNo, BeautyTenant.NO)
                .eq(BtyAppointmentArrangement::getEntityNo, entity)
                .eq(BtyAppointmentArrangement::getStoreNo, store)
                .eq(BtyAppointmentArrangement::getAction, action)
                .eq(BtyAppointmentArrangement::getRequestKeyHash, keyHash)));
        if (revision == null) { return null; }
        require(requestHash.equals(revision.getRequestHash()));
        return AppointmentChange.of(revision);
    }

    static BeautyBooking.Scope scope(BtyAppointment root) {
        return new BeautyBooking.Scope(root.getTenantNo(), root.getEntityNo(), root.getStoreNo());
    }

    static BeautyBooking.Source source(BtyAppointment root) {
        return new BeautyBooking.Source(BeautyBooking.SOURCE_APPOINTMENT, root.getAppointmentNo());
    }

    public static LocalDateTime now() { return LocalDateTime.now(ZoneOffset.UTC).withNano(0); }

    public static void require(boolean condition) {
        if (!condition) { throw BizException.of(ErrorCode.CONFLICT); }
    }
}

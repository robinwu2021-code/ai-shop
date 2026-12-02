package ai.neargo.shop.beauty.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
import ai.neargo.shop.beauty.entity.BtyAppointmentCommand;
import ai.neargo.shop.beauty.entity.BtyAppointmentOperation;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.resource.ResourceBookingPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.function.Supplier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Shared local transaction primitives; business callers keep all remote owner IO outside these boundaries. */
public final class AppointmentPersistence {
    final BeautyMappers.AppointmentMapper roots;
    final BeautyMappers.AppointmentOperationMapper operations;
    final BeautyMappers.AppointmentArrangementMapper arrangements;
    final BeautyMappers.AppointmentCommandMapper commands;
    final BeautyMappers.AppointmentItemMapper items;
    final AppointmentSubmissionReceipts submission;
    final ObjectMapper json;
    private final TransactionTemplate writes;
    /** 行业库（工单、服务任务等服务执行的表）的写事务；行业句柄未绑定时与 {@link #writes} 是同一个库。 */
    private final TransactionTemplate industryWrites;

    public AppointmentPersistence(BeautyMappers.AppointmentMapper roots,
            BeautyMappers.AppointmentOperationMapper operations,
            BeautyMappers.AppointmentArrangementMapper arrangements,
            BeautyMappers.AppointmentCommandMapper commands, BeautyMappers.AppointmentItemMapper items,
            ObjectMapper json, PlatformTransactionManager manager) {
        this(roots, operations, arrangements, commands, items, json, manager, manager);
    }

    /**
     * 预约在交易库、服务执行在行业库：两个事务管理器分开给。{@link #tx} 写预约，{@link #industryTx} 写工单与服务执行。
     */
    public AppointmentPersistence(BeautyMappers.AppointmentMapper roots,
            BeautyMappers.AppointmentOperationMapper operations,
            BeautyMappers.AppointmentArrangementMapper arrangements,
            BeautyMappers.AppointmentCommandMapper commands, BeautyMappers.AppointmentItemMapper items,
            ObjectMapper json, PlatformTransactionManager manager,
            PlatformTransactionManager industryManager) {
        this(roots, operations, arrangements, commands, items, json, manager, industryManager, null);
    }

    public AppointmentPersistence(BeautyMappers.AppointmentMapper roots,
            BeautyMappers.AppointmentOperationMapper operations, BeautyMappers.AppointmentArrangementMapper arrangements,
            BeautyMappers.AppointmentCommandMapper commands, BeautyMappers.AppointmentItemMapper items,
            ObjectMapper json, PlatformTransactionManager manager, PlatformTransactionManager industryManager,
            AppointmentSubmissionReceipts submission) {
        this.submission = submission;
        this.roots = roots;
        this.operations = operations;
        this.arrangements = arrangements;
        this.commands = commands;
        this.items = items;
        this.json = json;
        writes = new TransactionTemplate(manager);
        writes.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        industryWrites = new TransactionTemplate(industryManager);
        industryWrites.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        industryWrites.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }
    public <T> T tx(Supplier<T> body) {
        return DataScopeContext.executeWithoutScope(() -> writes.execute(status -> body.get()));
    }
    public <T> T industryTx(Supplier<T> body) {
        return DataScopeContext.executeWithoutScope(() -> industryWrites.execute(status -> body.get()));
    }
    public <T> T read(Supplier<T> body) { return DataScopeContext.executeWithoutScope(body); }
    /**
     * 只保留属于这张工单来源预约的任务。任务（行业库）与预约明细（交易库）分库后不能在一条 SQL 里联查，
     * 读出来再按预约明细核对：明细不存在、已删除或属于别的预约的任务不暴露。
     */
    public java.util.List<ai.neargo.shop.beauty.entity.BtyServiceTask> ownedTasks(String entity, String appointmentNo,
            java.util.List<ai.neargo.shop.beauty.entity.BtyServiceTask> rows) {
        var itemNos = rows.stream().map(ai.neargo.shop.beauty.entity.BtyServiceTask::getAppointmentItemNo)
                .filter(java.util.Objects::nonNull).distinct().toList();
        if (itemNos.isEmpty()) { return rows; }
        var owned = read(() -> items.selectList(com.baomidou.mybatisplus.core.toolkit.Wrappers
                        .<ai.neargo.shop.beauty.entity.BtyAppointmentItem>lambdaQuery()
                        .eq(ai.neargo.shop.beauty.entity.BtyAppointmentItem::getTenantNo, "MAIN")
                        .eq(ai.neargo.shop.beauty.entity.BtyAppointmentItem::getEntityNo, entity)
                        .in(ai.neargo.shop.beauty.entity.BtyAppointmentItem::getAppointmentItemNo, itemNos)
                        .eq(ai.neargo.shop.beauty.entity.BtyAppointmentItem::getDeleted, 0)))
                .stream().filter(item -> java.util.Objects.equals(item.getAppointmentNo(), appointmentNo))
                .map(ai.neargo.shop.beauty.entity.BtyAppointmentItem::getAppointmentItemNo)
                .collect(java.util.stream.Collectors.toSet());
        return rows.stream().filter(task -> task.getAppointmentItemNo() == null
                || owned.contains(task.getAppointmentItemNo())).toList();
    }
    public BtyAppointment root(String number) {
        return read(() -> roots.selectOne(Wrappers.<BtyAppointment>lambdaQuery()
                .eq(BtyAppointment::getTenantNo, "MAIN").eq(BtyAppointment::getAppointmentNo, number)));
    }
    /** 按主体与门店取预约：别的门店的预约与不存在的一样查不到。 */
    public BtyAppointment root(String entity, String store, String number) {
        return read(() -> roots.selectOne(Wrappers.<BtyAppointment>lambdaQuery()
                .eq(BtyAppointment::getTenantNo, "MAIN").eq(BtyAppointment::getEntityNo, entity)
                .eq(BtyAppointment::getStoreNo, store).eq(BtyAppointment::getAppointmentNo, number)));
    }
    public BtyAppointment lock(BtyAppointment root) {
        return roots.selectScopedForUpdate(root.getEntityNo(), root.getStoreNo(), root.getAppointmentNo());
    }
    /**
     * 在途闸门与当前生效版本（§2.6 第 4–6 项 4-4b-2：取代资源围栏与当前行）。生效版本 = 预约单的 {@code current_revision}；
     * 在途操作 = 在途或待释放那一版修订的变更号（变更号沿用预约操作号），没有为空。
     */
    public record Gate(long arrangementRevision, String operationNo, BtyAppointmentArrangement applying) {
        public long getArrangementRevision() { return arrangementRevision; }
        public String getOperationNo() { return operationNo; }
    }
    /** 只读：不加锁。 */
    public Gate current(BtyAppointment root) {
        return read(() -> gate(roots.selectById(root.getId()), arrangements.selectOne(
                Wrappers.<BtyAppointmentArrangement>lambdaQuery()
                        .eq(BtyAppointmentArrangement::getTenantNo, "MAIN")
                        .eq(BtyAppointmentArrangement::getEntityNo, root.getEntityNo())
                        .eq(BtyAppointmentArrangement::getStoreNo, root.getStoreNo())
                        .in(BtyAppointmentArrangement::getStatus, BtyAppointmentArrangement.APPLYING,
                                BtyAppointmentArrangement.RELEASING)
                        .eq(BtyAppointmentArrangement::getAppointmentNo, root.getAppointmentNo()))));
    }
    /** 在交易事务里：调用者已锁预约单，这里锁在途那一版。 */
    public Gate gateForUpdate(BtyAppointment root) {
        return gate(roots.selectById(root.getId()), arrangements.selectInFlightForUpdate(root.getEntityNo(),
                root.getStoreNo(), root.getAppointmentNo()));
    }
    /** 预约单上没有当前版本（老数据，原来没有当前行）时返回空，调用者照旧按「没有当前行」处理。 */
    private static Gate gate(BtyAppointment fresh, BtyAppointmentArrangement applying) {
        require(fresh != null);
        if (fresh.getCurrentRevision() == null) { return null; }
        return new Gate(fresh.getCurrentRevision(),
                applying == null ? null : applying.getChangeNo(), applying);
    }
    /** 预览即草稿修订（TDD §2.6 第 4–6 项，步 4-3）；确认后同一行升为生效版，按预览号仍能找到。 */
    public BtyAppointmentArrangement preview(String number) {
        var value = read(() -> arrangements.selectOne(Wrappers.<BtyAppointmentArrangement>lambdaQuery()
                .eq(BtyAppointmentArrangement::getTenantNo, "MAIN").eq(BtyAppointmentArrangement::getPreviewNo,
                        number)));
        if (value == null) { throw BizException.of(ErrorCode.NOT_FOUND); }
        return value;
    }
    BtyAppointmentCommand stageCommand(String changeNo, ResourceBookingPort.Accept request) {
        var command = new BtyAppointmentCommand();
        command.setTenantNo(request.scope().tenantNo());
        command.setEntityNo(request.scope().entityNo());
        command.setStoreNo(request.scope().storeNo());
        command.setAppointmentNo(request.sourceNo());
        command.setChangeNo(changeNo);
        command.setRequestKey(request.key());
        command.setAction(request.action());
        command.setSourceRevision(request.sourceRevision());
        command.setAcceptPayload(json.writeValueAsString(request));
        command.setStatus(BtyAppointmentCommand.SENT);
        require(commands.insert(command) == 1);
        return command;
    }
    boolean revisionOperation(String number) {
        return submission != null && number != null && number.startsWith(AppointmentSubmissionReceipts.PREFIX);
    }

    BtyAppointmentArrangement canonicalCreation(BtyAppointment root) {
        if (submission == null) {
            return null;
        }
        return read(() -> arrangements.selectOne(Wrappers.<BtyAppointmentArrangement>lambdaQuery()
                .eq(BtyAppointmentArrangement::getTenantNo, root.getTenantNo())
                .eq(BtyAppointmentArrangement::getEntityNo, root.getEntityNo())
                .eq(BtyAppointmentArrangement::getStoreNo, root.getStoreNo())
                .eq(BtyAppointmentArrangement::getAppointmentNo, root.getAppointmentNo())
                .eq(BtyAppointmentArrangement::getAction, "CREATE")
                .likeRight(BtyAppointmentArrangement::getChangeNo, AppointmentSubmissionReceipts.PREFIX)));
    }

    BtyAppointmentOperation revisionOperationOrNull(String number) {
        return read(() -> {
            var revision = arrangements.selectOne(Wrappers.<BtyAppointmentArrangement>lambdaQuery()
                    .eq(BtyAppointmentArrangement::getTenantNo, "MAIN")
                    .eq(BtyAppointmentArrangement::getChangeNo, number));
            if (revision == null) {
                return null;
            }
            var rows = commands.selectByChange(revision.getEntityNo(), revision.getStoreNo(), number);
            require(!rows.isEmpty());
            var last = rows.getLast();
            require(revision.getAppointmentNo().equals(last.getAppointmentNo()));
            var result = new BtyAppointmentOperation();
            result.setTenantNo(revision.getTenantNo());
            result.setEntityNo(revision.getEntityNo());
            result.setStoreNo(revision.getStoreNo());
            result.setOperationNo(number);
            result.setAppointmentNo(revision.getAppointmentNo());
            result.setPreviewNo(revision.getPreviewNo());
            result.setActorNo(revision.getActorNo());
            result.setActorRealm(revision.getActorRealm());
            result.setActorKind(revision.getActorKind());
            result.setAction(revision.getAction());
            result.setNextRetryAt(revision.getNextRetryAt());
            result.setAcceptPayload(last.getAcceptPayload());
            result.setReceipt(last.getReceipt());
            result.setState(switch (revision.getStatus()) {
                case BtyAppointmentArrangement.CONFIRMED, BtyAppointmentArrangement.SUPERSEDED -> "SUCCEEDED";
                case BtyAppointmentArrangement.APPLYING -> "PENDING";
                case BtyAppointmentArrangement.RELEASING -> "RELEASE_REQUIRED";
                case BtyAppointmentArrangement.REJECTED -> "RELEASE_REQUIRED".equals(revision.getRejectCode())
                        ? "RELEASE_REQUIRED" : "REJECTED";
                default -> throw BizException.of(ErrorCode.CONFLICT);
            });
            return result;
        });
    }

    void saveLegacyOperation(BtyAppointmentOperation operation) {
        if (!revisionOperation(operation.getOperationNo())) {
            require(operations.updateById(operation) == 1);
        }
    }

    void deferRevision(BtyAppointmentOperation operation, LocalDateTime retryAt) {
        arrangements.update(null, Wrappers.<BtyAppointmentArrangement>lambdaUpdate()
                .eq(BtyAppointmentArrangement::getTenantNo, operation.getTenantNo())
                .eq(BtyAppointmentArrangement::getEntityNo, operation.getEntityNo())
                .eq(BtyAppointmentArrangement::getStoreNo, operation.getStoreNo())
                .eq(BtyAppointmentArrangement::getChangeNo, operation.getOperationNo())
                .in(BtyAppointmentArrangement::getStatus, BtyAppointmentArrangement.APPLYING,
                        BtyAppointmentArrangement.RELEASING)
                .set(BtyAppointmentArrangement::getNextRetryAt, retryAt));
    }

    public BtyAppointmentOperation operation(String number) {
        var value = revisionOperation(number) ? revisionOperationOrNull(number)
                : read(() -> operations.selectOne(Wrappers.<BtyAppointmentOperation>lambdaQuery()
                .eq(BtyAppointmentOperation::getTenantNo, "MAIN").eq(BtyAppointmentOperation::getOperationNo, number)));
        if (value == null) { throw BizException.of(ErrorCode.NOT_FOUND); }
        return value;
    }
    public static LocalDateTime now() { return LocalDateTime.now(ZoneOffset.UTC).withNano(0); }
    public static void require(boolean condition) {
        if (!condition) { throw BizException.of(ErrorCode.CONFLICT); }
    }
}

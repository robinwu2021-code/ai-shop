package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.spi.user.StoreOwnershipWritePort;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentReq;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.entity.BtyReceptionOperation;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.ReceptionIdentity.VerifiedIdentity;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.idem.IdempotencyScope;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.OffsetDateTime;
import java.util.List;

/** Durable verified claim intents contain only canonical references, never tickets or contact fingerprints. */
public final class ReceptionPreparation {
    private StoreOwnershipWritePort ownershipWrites;
    // Embedded host capability only. Standalone preserves its own original transaction contract;
    // its relink evidence stays incomplete when this capability is absent.
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setOwnershipWrites(StoreOwnershipWritePort ownershipWrites) { this.ownershipWrites = ownershipWrites; }

    private final AppointmentPersistence db;
    private final BeautyMappers.ReceptionOperationMapper operations;
    private final ReceptionSteps steps;
    public ReceptionPreparation(AppointmentPersistence db, BeautyMappers.ReceptionOperationMapper operations) {
        this.db = db; this.operations = operations; this.steps = new ReceptionSteps(db, operations);
    }
    public BtyReceptionOperation findClaim(String entity, String store, String key, String hash) {
        var user = SecurityUtils.requireUser();
        var prior = db.read(() -> operations.selectOne(Wrappers.<BtyReceptionOperation>lambdaQuery()
                .eq(BtyReceptionOperation::getTenantNo, user.tenantNo()).eq(BtyReceptionOperation::getEntityNo, entity)
                .eq(BtyReceptionOperation::getStoreNo, store).eq(BtyReceptionOperation::getActorNo, user.userNo())
                .eq(BtyReceptionOperation::getActorRealm, user.realm().name())
                .eq(BtyReceptionOperation::getActorKind, user.subjectKind().name())
                .eq(BtyReceptionOperation::getEndpoint, "BAPI-032")
                .eq(BtyReceptionOperation::getKeyHash,
                        IdempotencyScope.requestHash(IdempotencyScope.requireKey(key)))));
        if (prior != null) { AppointmentPersistence.require(hash.equals(prior.getRequestHash())); }
        return prior;
    }
    public BtyReceptionOperation beginClaim(String entity, String store, String guest, String target,
            String key, String hash) {
        var prior = findClaim(entity, store, key, hash);
        if (prior != null) { return prior; }
        var user = SecurityUtils.requireUser();
        var op = new BtyReceptionOperation();
        op.setEntityNo(entity); op.setStoreNo(store); op.setOperationNo(BizKey.next("BTRO"));
        op.setActorNo(user.userNo()); op.setActorRealm(user.realm().name()); op.setActorKind(user.subjectKind().name());
        op.setEndpoint("BAPI-032"); op.setAction("CLAIM_GUEST");
        op.setKeyHash(IdempotencyScope.requestHash(IdempotencyScope.requireKey(key))); op.setRequestHash(hash);
        op.setIdentityKind("USER"); op.setIdentityRef(target); op.setPhase(BtyReceptionOperation.RECEIVED);
        op.setDerivedKeyHash(derived(entity, store, "BAPI-032", key));
        op.setFrozenPayload(db.json.writeValueAsString(new ClaimPayload(1, guest, target)));
        try { steps.insert(op, ownershipGuard(user.tenantNo(), entity, store)); }
        catch (DuplicateKeyException raced) {
            var winner = findClaim(entity, store, key, hash);
            if (winner == null) { throw raced; }
            return winner;
        }
        return op;
    }
    /**
     * 登记散客：接待操作与登记行一起落成。同一个请求已经登记过时返回原来那次（内容不同报冲突），不再执行 {@code work}。
     */
    public BtyReceptionOperation completeRegistration(String entity, String store, String actor, String key,
            String hash, RegistrationResult result, Runnable work) {
        var user = SecurityUtils.requireUser();
        var op = new BtyReceptionOperation();
        op.setEntityNo(entity); op.setStoreNo(store); op.setOperationNo(BizKey.next("BTRO"));
        op.setActorNo(actor); op.setActorRealm(user.realm().name()); op.setActorKind(user.subjectKind().name());
        op.setEndpoint(REGISTER_ENDPOINT); op.setAction(BtyReceptionOperation.REGISTER_GUEST);
        op.setKeyHash(IdempotencyScope.requestHash(IdempotencyScope.requireKey(key))); op.setRequestHash(hash);
        op.setPhase(BtyReceptionOperation.SUCCEEDED);
        op.setFrozenPayload(db.json.writeValueAsString(new RegistrationPayload(1, result.guestNo())));
        op.setResult(db.json.writeValueAsString(result));
        try { steps.insertCompleted(op, ownershipGuard(user.tenantNo(), entity, store), work); }
        catch (DuplicateKeyException raced) {
            var winner = find(entity, store, actor, REGISTER_ENDPOINT, key, hash);
            if (winner == null) { throw raced; }
            return winner;
        }
        return op;
    }
    public BtyReceptionOperation find(String entity, String store, String actor, String endpoint,
            String key, String hash) {
        var user = SecurityUtils.requireUser();
        AppointmentPersistence.require(actor.equals(user.userNo()));
        var op = db.read(() -> operations.selectOne(Wrappers.<BtyReceptionOperation>lambdaQuery()
                .eq(BtyReceptionOperation::getTenantNo, user.tenantNo()).eq(BtyReceptionOperation::getEntityNo, entity)
                .eq(BtyReceptionOperation::getStoreNo, store).eq(BtyReceptionOperation::getActorNo, actor)
                .eq(BtyReceptionOperation::getActorRealm, user.realm().name())
                .eq(BtyReceptionOperation::getActorKind, user.subjectKind().name())
                .eq(BtyReceptionOperation::getEndpoint, endpoint)
                .eq(BtyReceptionOperation::getKeyHash,
                        IdempotencyScope.requestHash(IdempotencyScope.requireKey(key)))));
        if (op != null) { AppointmentPersistence.require(hash.equals(op.getRequestHash())); }
        return op;
    }

    /**
     * Reads both historical appointment OPEN namespaces without discarding original full request
     * assertions.
     */
    public List<BtyReceptionOperation> findOpenAliases(
            String entity, String store, String actor, String key) {
        var user = SecurityUtils.requireUser();
        AppointmentPersistence.require(actor.equals(user.userNo()));
        return db.read(
                () ->
                        operations.selectList(
                                Wrappers.<BtyReceptionOperation>lambdaQuery()
                                        .eq(BtyReceptionOperation::getTenantNo, user.tenantNo())
                                        .eq(BtyReceptionOperation::getEntityNo, entity)
                                        .eq(BtyReceptionOperation::getStoreNo, store)
                                        .eq(BtyReceptionOperation::getActorNo, actor)
                                        .eq(
                                                BtyReceptionOperation::getActorRealm,
                                                user.realm().name())
                                        .eq(
                                                BtyReceptionOperation::getActorKind,
                                                user.subjectKind().name())
                                        .in(
                                                BtyReceptionOperation::getEndpoint,
                                                List.of("BAPI-052", "BAPI-054"))
                                        .eq(BtyReceptionOperation::getAction, "OPEN_WORK_ORDER")
                                        .isNotNull(BtyReceptionOperation::getAppointmentNo)
                                        .eq(
                                                BtyReceptionOperation::getKeyHash,
                                                IdempotencyScope.requestHash(
                                                        IdempotencyScope.requireKey(key)))));
    }

    public BtyReceptionOperation begin(String entity, String store, String actor, String endpoint,
            String key, String hash, VerifiedIdentity identity, ReceptionPayload payload) {
        var existing = find(entity, store, actor, endpoint, key, hash);
        if (existing != null) { return existing; }
        var user = SecurityUtils.requireUser();
        var op = new BtyReceptionOperation(); op.setTenantNo(user.tenantNo());
        op.setEntityNo(entity); op.setStoreNo(store);
        op.setOperationNo(BizKey.next("BTRO"));
        op.setActorNo(actor); op.setActorRealm(user.realm().name());
        op.setActorKind(user.subjectKind().name()); op.setEndpoint(endpoint);
        op.setAction(
                payload instanceof WalkInPayload
                        ? "RECEIVE_WALK_IN"
                        : payload instanceof ArrivalPayload
                                ? "CHECK_IN"
                                : payload instanceof WorkOrderCoordinator.OpenPayload
                                        ? "OPEN_WORK_ORDER"
                                        : BtyReceptionOperation.RECEPTION_EXCEPTION);
        op.setKeyHash(IdempotencyScope.requestHash(IdempotencyScope.requireKey(key))); op.setRequestHash(hash);
        op.setAppointmentNo(payload instanceof WalkInPayload ? null : payload.appointmentNo());
        op.setPhase(
                payload instanceof WorkOrderCoordinator.OpenPayload ? BtyReceptionOperation.OPEN_PENDING : BtyReceptionOperation.RECEIVED);
        if (identity != null) { op.setIdentityKind(identity.kind()); op.setIdentityRef(identity.reference()); }
        op.setDerivedKeyHash(derived(entity, store, endpoint, key));
        op.setFrozenPayload(db.json.writeValueAsString(payload));
        // 受理自己一个事务，先于业务步骤提交；调用方不得在事务里调用（ReceptionSteps）
        AppointmentPersistence.require(!TransactionSynchronizationManager.isActualTransactionActive());
        try { steps.insert(op, ownershipGuard(user.tenantNo(), entity, store)); }
        catch (DuplicateKeyException raced) {
            var winner = find(entity, store, actor, endpoint, key, hash);
            if (winner == null) { throw raced; }
            return winner;
        }
        return op;
    }
    public sealed interface ReceptionPayload permits ArrivalPayload, ExceptionPayload,
            WorkOrderCoordinator.OpenPayload, WalkInPayload {
        String appointmentNo();
    }
    /** Freeze once outside the root lock chain; a concurrent winner always keeps its original complete plan. */
    public BtyReceptionOperation freezeWalkIn(BtyReceptionOperation observed, AppointmentMatching.Matched match) {
        return steps.update(observed,
                row -> {
                    AppointmentPersistence.require(
                            row != null
                                    && row.getRequestHash().equals(observed.getRequestHash())
                                    && row.getDerivedKeyHash()
                                            .equals(observed.getDerivedKeyHash()));
                    var payload = db.json.readValue(row.getFrozenPayload(), WalkInPayload.class);
                    if (!BtyReceptionOperation.RECEIVED.equals(row.getPhase()) || payload.matched() != null) {
                        return row;
                    }
                    AppointmentPersistence.require(
                            match.scope().entityNo().equals(row.getEntityNo())
                                    && match.scope().storeNo().equals(row.getStoreNo()));
                    row.setFrozenPayload(
                            db.json.writeValueAsString(
                                    payload.withMatch(
                                            match,
                                            IdempotencyScope.requestHash(
                                                    "BEAUTY_WALK_IN_CREATE_V1",
                                                    row.getOperationNo(),
                                                    row.getRequestHash(),
                                                    payload.previewNo(),
                                                    match.plan()))));
                    steps.save(row);
                    return row;
                });
    }
    /** 门店归属锁（宿主能力，主库）：受理前单开一个事务核对，没有这项能力时为 null。 */
    private Runnable ownershipGuard(String tenant, String entity, String store) {
        return ownershipWrites == null ? null : () -> ownershipWrites.lockAndCheck(tenant, entity, store);
    }
    public record WalkInPayload(int schemaVersion, String appointmentNo, String previewNo,
            String appointmentOperationNo, List<AppointmentItemReq> items,
            List<AppointmentAssignmentReq> assignments, OffsetDateTime requestedStartAt,
            OffsetDateTime selectedStartAt, AppointmentMatching.Matched matched,
            String appointmentKey, String appointmentRequestHash, Long arrivalRevision, Long openingRevision,
            java.time.LocalDateTime arriveAt, String requestedPersonnelNo)
            implements ReceptionPayload {
        public WalkInPayload { items = List.copyOf(items); assignments = List.copyOf(assignments); }
        WalkInPayload withMatch(AppointmentMatching.Matched value, String hash) {
            return new WalkInPayload(schemaVersion, appointmentNo, previewNo, appointmentOperationNo, items,
                    assignments, requestedStartAt, value.startAt(), value, appointmentKey, hash, null, null, null,
                    requestedPersonnelNo);
        }
        WalkInPayload withRevisions(Long arrival, Long opening) {
            return new WalkInPayload(schemaVersion, appointmentNo, previewNo, appointmentOperationNo, items,
                    assignments, requestedStartAt, selectedStartAt, matched, appointmentKey,
                    appointmentRequestHash, arrival, opening, arriveAt, requestedPersonnelNo);
        }
        /**
         * 进入「待标到店」：记下标到店前的预约版本，同时定好到店时刻（UTC 毫秒）—— 重做时按它认出是不是这次标的到店
         * （TDD §2.6 第 12 项）。进入这一阶段的各处（接待协调、后台恢复）都只经这里。
         */
        WalkInPayload arrivalPending(long rootVersion, java.time.LocalDateTime at) {
            return new WalkInPayload(schemaVersion, appointmentNo, previewNo, appointmentOperationNo, items,
                    assignments, requestedStartAt, selectedStartAt, matched, appointmentKey,
                    appointmentRequestHash, rootVersion, null, at, requestedPersonnelNo);
        }
    }
    /** 到店受理：{@code arriveAt} 受理时定好（UTC 毫秒），标到店时用它，重做时按它认出是不是这次标的。 */
    public record ArrivalPayload(int schemaVersion, String appointmentNo, long expectedRevision,
            java.time.LocalDateTime arriveAt) implements ReceptionPayload { }
    /** 接待异常申请：整笔记在接待操作行上（申请号就是接待操作号，原因在这里，申请内容随结果落库）。 */
    public record ExceptionPayload(int schemaVersion, String appointmentNo, String kind, String proposal,
            long expectedRevision, String reason) implements ReceptionPayload { }
    public static String derived(String entity, String store, String endpoint, String key) {
        var user = SecurityUtils.requireUser();
        return IdempotencyScope.requestHash("BEAUTY_RECEPTION_V1", user.tenantNo(), entity, store,
                user.realm().name(), user.subjectKind().name(), user.userNo(), endpoint,
                IdempotencyScope.requestHash(IdempotencyScope.requireKey(key)));
    }
    static final String REGISTER_ENDPOINT = "BAPI-031";
    /** 不放联系方式和称呼。 */
    record RegistrationPayload(int schemaVersion, String guestNo) { }
    /** 令牌只存密文，供同一请求重发时返回原令牌。 */
    public record RegistrationResult(String guestNo, String tokenCipher) { }
    public record ClaimPayload(int schemaVersion, String guestNo, String targetUserNo) { }
}

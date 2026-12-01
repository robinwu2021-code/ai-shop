package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.spi.user.StoreOwnershipWritePort;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.dto.AppointmentPreviewVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
import ai.neargo.shop.beauty.entity.BtyAppointmentOperation;
import ai.neargo.shop.beauty.entity.BtyReceptionOperation;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.policy.ReceptionIdentity;
import ai.neargo.shop.beauty.service.impl.ReceptionPreparation.WalkInPayload;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.spi.member.CustomerIdentityPort;
import ai.neargo.shop.spi.product.ServiceCatalogFactsPort;
import ai.neargo.shop.spi.resource.ResourceBookingPort;
import ai.neargo.shop.spi.resource.ResourcePlanContract;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;

/** Commits stable requests before acceptance so unknown network responses can never generate replacement commands. */
public final class AppointmentPreparation {
    private StoreOwnershipWritePort ownershipWrites;
    // Embedded host capability only. Standalone preserves its own original transaction contract;
    // its relink evidence stays incomplete when this capability is absent.
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setOwnershipWrites(StoreOwnershipWritePort ownershipWrites) { this.ownershipWrites = ownershipWrites; }

    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final ObjectProvider<CustomerIdentityPort> customers;
    private final ObjectProvider<ServiceCatalogFactsPort> products;
    private final ReceptionIdentity identities;
    private final BeautyMappers.ReceptionOperationMapper receptions;
    /** 接待操作的唯一写入口（TDD §2.2.1）。 */
    private final ReceptionSteps steps;
    private final WorkOrderPreparation workOrders;
    private final Clock clock;
    public AppointmentPreparation(AppointmentPersistence db, AppointmentAccess access,
            ObjectProvider<CustomerIdentityPort> customers, ObjectProvider<ServiceCatalogFactsPort> products,
            ReceptionIdentity identities, BeautyMappers.ReceptionOperationMapper receptions,
            WorkOrderPreparation workOrders, Clock clock) {
        this.db = db;
        this.access = access;
        this.customers = customers;
        this.products = products;
        this.identities = identities; this.receptions = receptions; this.workOrders = workOrders; this.clock = clock;
        this.steps = new ReceptionSteps(db, receptions);
    }
    public AppointmentPreviewVO save(AppointmentMatching.Matched match, String customerRef, BtyAppointment target,
            long expected) {
        return save(match, customerRef, null, target, expected);
    }
    public AppointmentPreviewVO save(AppointmentMatching.Matched match, String customerRef, String guestNo,
            BtyAppointment target, long expected) {
        var user = SecurityUtils.requireUser();
        String customer;
        String verifiedGuest = null;
        if (customerRef != null && guestNo != null) { throw BizException.of(ErrorCode.BAD_REQUEST); }
        ReceptionIdentity.VerifiedIdentity guest = guestNo == null ? null
                : identities.guest(match.scope().entityNo(), match.scope().storeNo(), guestNo);
        if (user.isConsumer()) {
            access.consumer(user.userNo()); customer = target == null ? user.userNo() : target.getCustomerRef();
        }
        else if (target != null) { customer = target.getCustomerRef(); }
        else if (guest != null) {
            customer = "USER".equals(guest.kind()) ? guest.reference() : null;
            verifiedGuest = "GUEST".equals(guest.kind()) ? guest.reference() : null;
        }
        else if (customerRef == null) { customer = null; }
        else {
            customer = customers.getObject().resolveReference(new EntitlementContext("MAIN", user.userNo(),
                    BizKey.next("BTCR"), IdempotencyScope.requestHash(customerRef)),
                    new CustomerIdentityPort.ReferenceQuery(match.scope().entityNo(), match.scope().storeNo(),
                            customerRef)).userNo();
            if (customer == null || customer.isBlank()) { throw BizException.of(ErrorCode.NOT_FOUND); }
        }
        var p = new BtyAppointmentArrangement();
        p.setEntityNo(match.scope().entityNo()); p.setStoreNo(match.scope().storeNo());
        p.setPreviewNo(BizKey.next("BTPR")); p.setActorNo(user.userNo());
        p.setActorRealm(user.realm().name()); p.setActorKind(user.subjectKind().name());
        p.setCustomerRef(customer);
        p.setGuestRef(customer == null ? verifiedGuest != null ? verifiedGuest
                : target == null ? BizKey.next("BTG") : target.getGuestRef() : null);
        p.setAppointmentNo(target == null ? null : target.getAppointmentNo()); p.setBasedOnRevision(expected);
        p.setPolicyVersionNo(match.policyVersionNo()); p.setStartAt(match.startAt().toLocalDateTime());
        p.setEndAt(match.endAt().toLocalDateTime()); p.setTimezone("UTC");
        p.setFrozenPlan(match.plan()); p.setPlanHash(ResourcePlanContract.hash(match.plan()));
        p.setSnapshot(db.json.writeValueAsString(match.snapshot()));
        p.setExpiresAt(AppointmentPersistence.now().plusMinutes(5));
        db.tx(() -> { if (ownershipWrites != null) ownershipWrites.lockAndCheck("MAIN", p.getEntityNo(), p.getStoreNo()); p.setStatus(BtyAppointmentArrangement.DRAFT); db.arrangements.insert(p); return null; });
        return view(p);
    }
    public void customer(BtyAppointmentArrangement preview, String reference, String guestNo) {
        if (guestNo != null) {
            if (reference != null) { throw BizException.of(ErrorCode.BAD_REQUEST); }
            var identity = identities.guest(preview.getEntityNo(), preview.getStoreNo(), guestNo);
            AppointmentPersistence.require("USER".equals(identity.kind())
                    ? identity.reference().equals(preview.getCustomerRef()) && preview.getGuestRef() == null
                    : preview.getCustomerRef() == null && identity.reference().equals(preview.getGuestRef()));
            return;
        }
        if (preview.getGuestRef() != null && !preview.getGuestRef().startsWith("BTG")) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (reference == null) { AppointmentPersistence.require(preview.getCustomerRef() == null); return; }
        var resolved = customers.getObject().resolveReference(new EntitlementContext("MAIN",
                access.actor().operatorNo(),
                BizKey.next("BTCR"), IdempotencyScope.requestHash(reference)),
                new CustomerIdentityPort.ReferenceQuery(preview.getEntityNo(), preview.getStoreNo(), reference));
        AppointmentPersistence.require(resolved.userNo().equals(preview.getCustomerRef()));
    }
    public AppointmentPreviewVO view(BtyAppointmentArrangement p) {
        var snapshot = db.json.readValue(p.getSnapshot(), AppointmentMatching.Snapshot.class);
        return new AppointmentPreviewVO(p.getPreviewNo(), p.getExpiresAt().atOffset(ZoneOffset.UTC),
                p.getPolicyVersionNo(), p.getStartAt().atOffset(ZoneOffset.UTC), p.getEndAt().atOffset(ZoneOffset.UTC),
                snapshot.items(), snapshot.assignments(), snapshot.priceMinor());
    }
    public void own(BtyAppointmentArrangement p) {
        var actor = access.actor();
        if (!actor.operatorNo().equals(p.getActorNo()) || !actor.realm().equals(p.getActorRealm())
                || !actor.subjectKind().equals(p.getActorKind())) { throw BizException.of(ErrorCode.FORBIDDEN); }
        if ("CONSUMER".equals(actor.realm())) { access.consumer(actor.operatorNo()); }
        else { access.merchant(p.getEntityNo(), p.getStoreNo(), actor.operatorNo(), true); }
    }
    BtyAppointmentOperation findCreate(String entity, String store, String key, String hash) {
        if (db.submission == null) {
            return find(entity, store, key, hash);
        }
        return findRevision(entity, store, "CREATE", key, hash);
    }

    BtyAppointmentOperation findRevision(String entity, String store, String action, String key, String hash) {
        return db.submission.find(entity, store, action, access.actor(), key, hash)
                .map(db::revisionOperationOrNull).orElse(null);
    }

    public BtyAppointmentOperation find(String entity, String store, String key, String hash) {
        var actor = access.actor();
        String digest = IdempotencyScope.requestHash(IdempotencyScope.requireKey(key));
        var op = db.read(() -> db.operations.selectOne(Wrappers.<BtyAppointmentOperation>lambdaQuery()
                .eq(BtyAppointmentOperation::getTenantNo, "MAIN").eq(BtyAppointmentOperation::getEntityNo, entity)
                .eq(BtyAppointmentOperation::getStoreNo, store).eq(BtyAppointmentOperation::getActorNo,
                        actor.operatorNo())
                .eq(BtyAppointmentOperation::getActorRealm, actor.realm())
                .eq(BtyAppointmentOperation::getActorKind, actor.subjectKind())
                .eq(BtyAppointmentOperation::getKeyHash, digest)));
        if (op != null) { AppointmentPersistence.require(hash.equals(op.getRequestHash())); }
        return op;
    }
    public BtyAppointmentOperation prepare(BtyAppointmentArrangement preview, BtyAppointment target,
            long expected, String action, String key, String hash, ResourceBookingPort.Hold hold,
            String requestEvidence) {
        return prepare(preview, target, expected, action, key, hash, hold, requestEvidence, () -> { }, null);
    }
    public BtyAppointmentOperation prepareReception(BtyAppointmentArrangement preview, BtyAppointment target,
            long expected, String key, String hash, PreparedWorkOrderScope scope, WorkOrderPreparation frozen,
            String requestEvidence) {
        return prepareReception(preview, target, expected, key, hash, scope, frozen, requestEvidence, null);
    }
    /** Link before accepting the resource command, within the existing root transaction. */
    public BtyAppointmentOperation prepareReception(BtyAppointmentArrangement preview, BtyAppointment target,
            long expected, String key, String hash, PreparedWorkOrderScope scope, WorkOrderPreparation frozen,
            String requestEvidence, String receptionOperationNo) {
        return prepare(preview, target, expected, "RECEPTION_CHANGE", key, hash, scope.frozen().holdEvidence().hold(),
                requestEvidence, () -> frozen.verifyLocked(scope), receptionOperationNo);
    }
    private BtyAppointmentOperation prepare(BtyAppointmentArrangement preview, BtyAppointment target,
            long expected, String action, String key, String hash, ResourceBookingPort.Hold hold,
            String requestEvidence, Runnable lockedCheck, String receptionOperationNo) {
        // 预约侧（交易事务）建预约操作；再把它的号挂到开单的接待操作上（行业库，ReceptionSteps）。
        // 重放、竞争的赢家也都走一遍挂接，上一次预约侧提交后断了也能补上
        var op = prepareAppointment(preview, target, expected, action, key, hash, hold, requestEvidence, lockedCheck,
                receptionOperationNo);
        return receptionOperationNo == null ? op : linkOuter(receptionOperationNo, op);
    }
    private BtyAppointmentOperation linkOuter(String receptionOperationNo, BtyAppointmentOperation op) {
        var observed = db.read(() -> receptions.selectScoped(op.getEntityNo(), op.getStoreNo(), receptionOperationNo));
        AppointmentPersistence.require(observed != null);
        return steps.update(observed, outer -> {
            AppointmentPersistence.require(op.getAppointmentNo().equals(outer.getAppointmentNo()));
            if (outer.getAppointmentOperationNo() != null) {
                AppointmentPersistence.require(op.getOperationNo().equals(outer.getAppointmentOperationNo()));
                return op;
            }
            AppointmentPersistence.require(BtyReceptionOperation.OPEN_PENDING.equals(outer.getPhase()));
            outer.setAppointmentOperationNo(op.getOperationNo());
            outer.setPhase(BtyReceptionOperation.RESOURCE_PENDING);
            steps.save(outer);
            return op;
        });
    }
    private BtyAppointmentOperation prepareAppointment(BtyAppointmentArrangement preview, BtyAppointment target,
            long expected, String action, String key, String hash, ResourceBookingPort.Hold hold,
            String requestEvidence, Runnable lockedCheck, String receptionOperationNo) {
        if ("CANCEL".equals(action) || "NO_SHOW".equals(action)) { access.root(target, true); }
        else { own(preview); }
        boolean revisionCreate = db.submission != null && target == null && "CREATE".equals(action);
        boolean revisionChange = target != null && List.of("CANCEL", "CHANGE").contains(action)
                && db.canonicalCreation(target) != null;
        boolean revisionBacked = revisionCreate || revisionChange;
        var existing = revisionBacked ? findRevision(preview.getEntityNo(), preview.getStoreNo(), action, key, hash)
                : find(preview.getEntityNo(), preview.getStoreNo(), key, hash);
        if (existing != null) { return existing; }
        if ("CREATE".equals(action) || "CHANGE".equals(action)) {
            var frozen = db.json.readValue(preview.getSnapshot(), AppointmentMatching.Snapshot.class);
            for (var item : frozen.items()) {
                var observed = products.getObject().service(preview.getStoreNo(), item.skuNo());
                AppointmentPersistence.require(observed.goodsRevision() != null && observed.skuRevision() != null
                        && observed.goodsRevision().equals(item.goodsRevision())
                        && observed.skuRevision().equals(item.skuRevision())
                        && observed.priceMinor() == item.priceMinor() && observed.durationMin() == item.durationMin()
                        && preview.getEntityNo().equals(observed.store().entityNo())
                        && preview.getStoreNo().equals(observed.store().storeNo())
                        && item.skuNo().equals(observed.skuNo()) && item.goodsNo().equals(observed.goodsNo()));
            }
        }
        AppointmentPersistence.require(preview.getExpiresAt().isAfter(AppointmentPersistence.now())
                || "CANCEL".equals(action) || "NO_SHOW".equals(action));
        String changeNo = revisionBacked
                ? db.submission.claim(preview.getEntityNo(), preview.getStoreNo(), action, access.actor(), key, hash)
                : BizKey.next("BTOP");
        try {
            return db.tx(() -> {
                if (ownershipWrites != null) ownershipWrites.lockAndCheck("MAIN", preview.getEntityNo(), preview.getStoreNo());
                if (target == null) {
                    var locked = db.arrangements.selectByPreviewForUpdate(preview.getEntityNo(), preview.getStoreNo(),
                            preview.getPreviewNo());
                    if (revisionCreate) {
                        var replay = db.revisionOperationOrNull(changeNo);
                        if (replay != null) {
                            AppointmentPersistence.require(preview.getPreviewNo().equals(replay.getPreviewNo()));
                            return replay;
                        }
                        AppointmentPersistence.require(locked != null
                                && BtyAppointmentArrangement.DRAFT.equals(locked.getStatus())
                                && locked.getAppointmentNo() == null && locked.getChangeNo() == null);
                    } else {
                        var replay = find(preview.getEntityNo(), preview.getStoreNo(), key, hash);
                        if (replay != null) { return replay; }
                        AppointmentPersistence.require(db.operations.selectCount(
                                Wrappers.<BtyAppointmentOperation>lambdaQuery()
                                        .eq(BtyAppointmentOperation::getTenantNo, "MAIN")
                                        .eq(BtyAppointmentOperation::getEntityNo, preview.getEntityNo())
                                        .eq(BtyAppointmentOperation::getPreviewNo, preview.getPreviewNo())
                                        .eq(BtyAppointmentOperation::getAction, "CREATE")) == 0);
                    }
                }
                var root = target == null ? createRoot(preview) : db.lock(target);
                if (revisionChange) {
                    var replay = db.revisionOperationOrNull(changeNo);
                    if (replay != null) {
                        AppointmentPersistence.require(root.getAppointmentNo().equals(replay.getAppointmentNo())
                                && action.equals(replay.getAction())
                                && preview.getPreviewNo().equals(replay.getPreviewNo()));
                        return replay;
                    }
                }
                AppointmentPersistence.require(root.getVersion() == expected || target == null && expected == 0);
                boolean reception = "RECEPTION_CHANGE".equals(action);
                AppointmentPersistence.require(reception ? "ARRIVED".equals(root.getStatus())
                        && db.roots.countWorkOrders(root.getEntityNo(), root.getStoreNo(), root.getAppointmentNo()) == 0
                        : "HELD".equals(root.getStatus()) || "CONFIRMED".equals(root.getStatus()));
                if (target != null) {
                    AppointmentPersistence.require(Objects.equals(root.getHoldNo(), target.getHoldNo()));
                }
                // 在途闸门在修订上（§2.6 第 4–6 项 4-4b-2，取代资源围栏与当前行）
                var current = db.gateForUpdate(root);
                if (receptionOperationNo != null) {
                    // 接待操作在行业库：这里只读核对，挂接在提交后由 linkOuter 在行业事务里做
                    var outer = db.read(() -> receptions.selectScoped(root.getEntityNo(), root.getStoreNo(),
                            receptionOperationNo));
                    AppointmentPersistence.require(outer != null && root.getAppointmentNo().equals(outer
                            .getAppointmentNo())
                            && "OPEN_WORK_ORDER".equals(outer.getAction())
                            && List.of("BAPI-052", "BAPI-054").contains(outer.getEndpoint())
                            && IdempotencyScope.requestHash("BEAUTY_OPEN_REPLACE_V1", outer.getDerivedKeyHash())
                                    .equals(key));
                    if (outer.getAppointmentOperationNo() != null) {
                        return db.operation(outer.getAppointmentOperationNo());
                    }
                    AppointmentPersistence.require(BtyReceptionOperation.OPEN_PENDING.equals(outer.getPhase()));
                }
                lockedCheck.run();
                AppointmentPersistence.require(current.getOperationNo() == null);
                var op = prepareLocked(preview, root, action, key, hash, hold, requestEvidence, changeNo);
                return op;
            });
        } catch (DuplicateKeyException race) {
            var winner = revisionBacked ? db.revisionOperationOrNull(changeNo)
                    : find(preview.getEntityNo(), preview.getStoreNo(), key, hash);
            if (winner == null) { throw race; }
            return winner;
        }
    }
    /**
     * 取消、爽约的原因与凭证记在预约上（与受理同一个锁住预约的交易事务；只改这两列、不动版本）。
     * 请求原文是 {@code CancelAppointmentReq} 或 {@code RecordNoShowReq} 的 JSON（TDD §2.6 第 12 项）。
     */
    private void recordCancelReason(BtyAppointment root, String request) {
        var fields = db.json.readTree(request);
        String reason = fields.path("reason").isTextual() ? fields.path("reason").asText() : null;
        String evidence = fields.path("evidenceRef").isTextual() ? fields.path("evidenceRef").asText() : null;
        AppointmentPersistence.require(db.roots.update(null, Wrappers.<BtyAppointment>lambdaUpdate()
                .set(BtyAppointment::getCancelReason, reason).set(BtyAppointment::getCancelEvidenceRef, evidence)
                .eq(BtyAppointment::getTenantNo, root.getTenantNo()).eq(BtyAppointment::getEntityNo, root.getEntityNo())
                .eq(BtyAppointment::getAppointmentNo, root.getAppointmentNo())) == 1);
        root.setCancelReason(reason);
        root.setCancelEvidenceRef(evidence);
    }
    private BtyAppointmentOperation prepareLocked(BtyAppointmentArrangement preview, BtyAppointment root,
            String action, String key, String hash, ResourceBookingPort.Hold hold, String requestEvidence,
            String operationNo) {
        var actor = access.actor();
        var op = new BtyAppointmentOperation();
        op.setEntityNo(root.getEntityNo()); op.setStoreNo(root.getStoreNo()); op.setOperationNo(operationNo);
        op.setActorNo(actor.operatorNo()); op.setActorRealm(actor.realm());
                op.setActorKind(actor.subjectKind());
        op.setKeyHash(IdempotencyScope.requestHash(IdempotencyScope.requireKey(key))); op.setRequestHash(hash);
        op.setAppointmentNo(root.getAppointmentNo()); op.setPreviewNo(preview.getPreviewNo());
        op.setAction(action); op.setState("PENDING"); op.setNextRetryAt(AppointmentPersistence.now());
        String commandAction = switch (action) { case "CREATE" -> "RESERVE"; case "CHANGE",
                "RECEPTION_CHANGE" -> "REPLACE";
            default -> "RELEASE"; };
        var request = new ResourceBookingPort.Accept(new ResourceBookingPort.Scope("MAIN", root.getEntityNo(),
                root.getStoreNo()), commandAction, operationNo + ":" + commandAction, "BEAUTY_APPOINTMENT",
                root.getAppointmentNo(), hold == null ? 0 : hold.ownerVersion(), root.getVersion(),
                hold == null ? null : new ResourceBookingPort.Target(hold.holdNo(), hold.version(),
                        hold.leaseRevision()), preview.getFrozenPlan());
        op.setAcceptPayload(db.json.writeValueAsString(request));
        if (!db.revisionOperation(operationNo)) {
            db.operations.insert(op);
        }
        if ("CANCEL".equals(action) || "NO_SHOW".equals(action)) { recordCancelReason(root, requestEvidence); }
        // 这次变更的修订转在途：变更号 = 预约操作号；同一预约已有在途变更时唯一键拒绝（抛重复键，调用者按键找赢家）
        var revision = changeRevision(preview, root, action);
        var now = AppointmentPersistence.now();
        AppointmentPersistence.require(db.arrangements.toApplying(root.getEntityNo(), root.getStoreNo(),
                revision.getPreviewNo(), revision.getVersion(), root.getAppointmentNo(),
                db.arrangements.nextRevision(root.getEntityNo(), root.getStoreNo(), root.getAppointmentNo()), action,
                operationNo, now, root.getVersion(), actor.operatorNo(), now) == 1);
        db.stageCommand(operationNo, request);
        return op;
    }
    /**
     * 这次变更的那一行修订：新约、改约、到店后改就是预览的草稿；同一预览上次被资源方拒绝后重试，照被拒那一版另起一行草稿
     * （每次变更一行，被拒的那次留作历史）；取消、爽约照当前生效版（快照、计划、占用不变）另起一行草稿。
     */
    private BtyAppointmentArrangement changeRevision(BtyAppointmentArrangement preview, BtyAppointment root,
            String action) {
        String number = preview.getPreviewNo();
        boolean release = "CANCEL".equals(action) || "NO_SHOW".equals(action);
        if (release) {
            var actor = access.actor();
            number = draftFrom(preview, root, actor.operatorNo(), actor.realm(), actor.subjectKind(), root.getVersion(),
                    AppointmentPersistence.now(), root.getHoldNo(), true);
        } else {
            var row = db.arrangements.selectByPreviewForUpdate(root.getEntityNo(), root.getStoreNo(), number);
            if (row != null && BtyAppointmentArrangement.REJECTED.equals(row.getStatus())) {
                number = draftFrom(row, root, row.getActorNo(), row.getActorRealm(), row.getActorKind(),
                        row.getBasedOnRevision(), row.getExpiresAt(), null, false);
            }
        }
        var row = db.arrangements.selectByPreviewForUpdate(root.getEntityNo(), root.getStoreNo(), number);
        AppointmentPersistence.require(row != null && BtyAppointmentArrangement.DRAFT.equals(row.getStatus()));
        return row;
    }
    /** 照一版修订另起一行草稿，返回新预览号。取消、爽约的时间与适用规则取预约单当前的，改约重试照原预览。 */
    private String draftFrom(BtyAppointmentArrangement source, BtyAppointment root, String actorNo, String realm,
            String kind, Long basedOn, java.time.LocalDateTime expires, String hold, boolean fromRoot) {
        var copy = new BtyAppointmentArrangement();
        copy.setEntityNo(root.getEntityNo()); copy.setStoreNo(root.getStoreNo());
        String number = BizKey.next("BTPR"); copy.setPreviewNo(number);
        copy.setSnapshot(source.getSnapshot()); copy.setFrozenPlan(source.getFrozenPlan());
        copy.setPlanHash(source.getPlanHash()); copy.setHoldNo(hold);
        copy.setStartAt(fromRoot ? root.getStartAt() : source.getStartAt());
        copy.setEndAt(fromRoot ? root.getEndAt() : source.getEndAt());
        copy.setTimezone(fromRoot ? root.getTimezone() : source.getTimezone());
        copy.setPolicyVersionNo(fromRoot ? root.getPolicyVersionNo() : source.getPolicyVersionNo());
        copy.setCustomerRef(fromRoot ? root.getCustomerRef() : source.getCustomerRef());
        copy.setGuestRef(fromRoot ? root.getGuestRef() : source.getGuestRef());
        copy.setActorNo(actorNo); copy.setActorRealm(realm); copy.setActorKind(kind);
        copy.setBasedOnRevision(basedOn); copy.setExpiresAt(expires);
        copy.setStatus(BtyAppointmentArrangement.DRAFT);
        db.arrangements.insert(copy);
        return number;
    }
    /** Commits a new reception root and its only resource command in the same transaction as the outer link. */
    public BtyAppointmentOperation prepareReception(String entity, String store, String actor, String number) {
        access.merchant(entity, store, actor, true);
        identities.authorize(entity, store, actor);
        var observed = db.read(() -> receptions.selectScoped(entity, store, number));
        AppointmentPersistence.require(observed != null && "RECEIVE_WALK_IN".equals(observed.getAction())
                && "BAPI-048".equals(observed.getEndpoint()));
        if (observed.getAppointmentOperationNo() != null) { return linkedReception(observed); }
        var payload = db.json.readValue(observed.getFrozenPayload(), WalkInPayload.class);
        var match = payload.matched();
        AppointmentPersistence.require(match != null && "MAIN".equals(match.scope().tenantNo())
                && entity.equals(match.scope().entityNo()) && store.equals(match.scope().storeNo()));
        var preview = new BtyAppointmentArrangement();
        preview.setEntityNo(entity); preview.setStoreNo(store); preview.setPreviewNo(payload.previewNo());
        var currentActor = access.actor();
        preview.setActorNo(actor); preview.setActorRealm(currentActor.realm());
        preview.setActorKind(currentActor.subjectKind());
        preview.setCustomerRef("USER".equals(observed.getIdentityKind()) ? observed.getIdentityRef() : null);
        preview.setGuestRef("GUEST".equals(observed.getIdentityKind()) ? observed.getIdentityRef() : null);
        preview.setBasedOnRevision(0L); preview.setPolicyVersionNo(match.policyVersionNo());
        preview.setStartAt(match.startAt().toLocalDateTime()); preview.setEndAt(match.endAt().toLocalDateTime());
        preview.setTimezone("UTC"); preview.setFrozenPlan(match.plan());
        preview.setPlanHash(ResourcePlanContract.hash(match.plan()));
        preview.setSnapshot(db.json.writeValueAsString(match.snapshot()));
        preview.setExpiresAt(AppointmentPersistence.now().plusMinutes(5));
        for (var item : match.snapshot().items()) {
            var product = products.getObject().service(store, item.skuNo());
            AppointmentPersistence.require(entity.equals(product.store().entityNo())
                    && store.equals(product.store().storeNo()) && item.skuNo().equals(product.skuNo())
                    && item.goodsNo().equals(product.goodsNo())
                    && Objects.equals(item.goodsRevision(), product.goodsRevision())
                    && Objects.equals(item.skuRevision(), product.skuRevision())
                    && item.priceMinor() == product.priceMinor() && item.durationMin() == product.durationMin());
        }
        try {
            return createReception(entity, store, number, observed, payload, match, preview);
        } catch (DuplicateKeyException raced) {
            // 同一次接待并发：赢家已建好预约（建预约的唯一键挡住了这边）；再走一遍，预约侧认出已建、只补挂接
            return createReception(entity, store, number, observed, payload, match, preview);
        }
    }
    private BtyAppointmentOperation createReception(String entity, String store, String number,
            BtyReceptionOperation observed, WalkInPayload payload, AppointmentMatching.Matched match,
            BtyAppointmentArrangement preview) {
        {
            return steps.advance(observed, java.util.Set.of("RECEIVED"), () -> {
                // 上次已建好预约与预约操作、提交后断了：按冻结的号认出来，只补接待操作
                var built = db.root(payload.appointmentNo());
                if (built != null) {
                    var op = db.operation(payload.appointmentOperationNo());
                    AppointmentPersistence.require(op != null && built.getAppointmentNo().equals(op.getAppointmentNo())
                            && entity.equals(built.getEntityNo()) && store.equals(built.getStoreNo()));
                    return op;
                }
                var root = createRoot(preview, payload.appointmentNo());
                AppointmentPersistence.require(db.gateForUpdate(root).getOperationNo() == null);
                workOrders.verifyCreateLocked(match);
                if (ownershipWrites != null) ownershipWrites.lockAndCheck("MAIN", preview.getEntityNo(), preview.getStoreNo());
                preview.setStatus(BtyAppointmentArrangement.DRAFT); db.arrangements.insert(preview);
                var op = prepareLocked(preview, root, "CREATE", payload.appointmentKey(),
                        payload.appointmentRequestHash(), null, "{\"receptionOperationNo\":\"" + number + "\"}",
                        payload.appointmentOperationNo());
                // Head acquisition or earlier writes may wait; expiry must roll the entire preparation back.
                var at = clock.instant();
                if (ResourcePlanContract.decode(match.plan()).demands().stream()
                        .flatMap(d -> d.intervals().stream()).anyMatch(i -> !i.startAt().isAfter(at))) {
                    throw new ReceptionPlanExpired();
                }
                return op;
            }, (outer, op) -> {
                AppointmentPersistence.require(observed.getRequestHash().equals(outer.getRequestHash())
                        && observed.getFrozenPayload().equals(outer.getFrozenPayload())
                        && outer.getAppointmentNo() == null && outer.getAppointmentOperationNo() == null);
                outer.setAppointmentNo(op.getAppointmentNo()); outer.setAppointmentOperationNo(op.getOperationNo());
                outer.setPhase(BtyReceptionOperation.RESOURCE_PENDING); outer.setNextRetryAt(AppointmentPersistence.now());
                steps.save(outer);
                return op;
            }, outer -> {
                AppointmentPersistence.require(outer.getAppointmentOperationNo() != null);
                return linkedReception(outer);
            });
        }
    }
    /** Separates a rolled-back CREATE from ordinary conflicts so only expiry becomes reschedule-PENDING. */
    static final class ReceptionPlanExpired extends RuntimeException { }
    /** Internal binding is checked against durable source facts, never against the recovering employee's name. */
    public BtyAppointmentOperation linkedReception(BtyReceptionOperation outer) {
        var p = db.json.readValue(outer.getFrozenPayload(), WalkInPayload.class);
        var op = db.operation(outer.getAppointmentOperationNo());
        var request = db.json.readValue(op.getAcceptPayload(), ResourceBookingPort.Accept.class);
        var preview = db.preview(p.previewNo());
        var root = db.root(p.appointmentNo());
        AppointmentPersistence.require(root != null && p.matched() != null
                && outer.getTenantNo().equals(root.getTenantNo()) && outer.getEntityNo().equals(root.getEntityNo())
                && outer.getStoreNo().equals(root.getStoreNo())
                && outer.getTenantNo().equals(preview.getTenantNo())
                && outer.getEntityNo().equals(preview.getEntityNo()) && outer.getStoreNo().equals(preview.getStoreNo())
                && op.getActorNo().equals(preview.getActorNo()) && op.getActorRealm().equals(preview.getActorRealm())
                && op.getActorKind().equals(preview.getActorKind()) && preview.getBasedOnRevision() == 0
                && preview.getFrozenPlan().equals(p.matched().plan())
                && preview.getPlanHash().equals(ResourcePlanContract.hash(p.matched().plan()))
                && Objects.equals(root.getCustomerRef(), preview.getCustomerRef())
                && Objects.equals(root.getGuestRef(), preview.getGuestRef())
                && ("USER".equals(outer.getIdentityKind())
                    ? outer.getIdentityRef().equals(preview.getCustomerRef()) && preview.getGuestRef() == null
                    : "GUEST".equals(outer.getIdentityKind()) && preview.getCustomerRef() == null
                        && outer.getIdentityRef().equals(preview.getGuestRef()))
                && outer.getTenantNo().equals(request.scope().tenantNo())
                && outer.getEntityNo().equals(request.scope().entityNo())
                && outer.getStoreNo().equals(request.scope().storeNo())
                && "BEAUTY_APPOINTMENT".equals(request.sourceType())
                && List.of("RESERVE", "CONFIRM").contains(request.action())
                && (op.getOperationNo() + ":" + request.action()).equals(request.key())
                && ("RESERVE".equals(request.action()) ? request.sourceRevision() == 1 : request.sourceRevision() > 1)
                && ("RESERVE".equals(request.action()) ? request.target() == null
                    : request.target() != null && Objects.equals(root.getHoldNo(), request.target().holdNo())));
        AppointmentPersistence.require("CREATE".equals(op.getAction())
                && outer.getTenantNo().equals(op.getTenantNo()) && outer.getEntityNo().equals(op.getEntityNo())
                && outer.getStoreNo().equals(op.getStoreNo()) && p.appointmentNo().equals(op.getAppointmentNo())
                && p.appointmentNo().equals(outer.getAppointmentNo()) && p.previewNo().equals(op.getPreviewNo())
                && p.appointmentOperationNo().equals(op.getOperationNo())
                && verifiesWalkInRequest(outer, p, op)
                && request.frozenPayload().equals(p.matched().plan())
                && request.sourceNo().equals(p.appointmentNo()));
        return op;
    }
    private boolean verifiesWalkInRequest(BtyReceptionOperation outer, WalkInPayload payload,
            BtyAppointmentOperation op) {
        if (!db.revisionOperation(op.getOperationNo())) {
            return IdempotencyScope.requestHash(payload.appointmentKey()).equals(op.getKeyHash())
                    && payload.appointmentRequestHash().equals(op.getRequestHash());
        }
        String key = IdempotencyScope.requestHash("BEAUTY_WALK_IN_CREATE_V1", outer.getDerivedKeyHash());
        String hash = IdempotencyScope.requestHash("BEAUTY_WALK_IN_CREATE_V1", outer.getOperationNo(),
                outer.getRequestHash(), payload.previewNo(), payload.matched().plan());
        return key.equals(payload.appointmentKey()) && hash.equals(payload.appointmentRequestHash());
    }

    private BtyAppointment createRoot(BtyAppointmentArrangement p) {
        return createRoot(p, BizKey.next("BTA"));
    }
    private BtyAppointment createRoot(BtyAppointmentArrangement p, String number) {
        if (ownershipWrites != null) ownershipWrites.lockAndCheck("MAIN", p.getEntityNo(), p.getStoreNo());
        var root = new BtyAppointment();
        root.setEntityNo(p.getEntityNo()); root.setStoreNo(p.getStoreNo());
        root.setAppointmentNo(number); root.setCustomerRef(p.getCustomerRef());
                root.setGuestRef(p.getGuestRef());
        root.setSource("CONSUMER".equals(p.getActorRealm()) ? "ONLINE" : "STAFF"); root.setStatus("HELD");
        root.setStartAt(p.getStartAt()); root.setEndAt(p.getEndAt()); root.setTimezone(p.getTimezone());
        root.setPolicyVersionNo(p.getPolicyVersionNo()); root.setVersion(1L); root.setCurrentRevision(0L);
        db.roots.insert(root);
        return root;
    }
}

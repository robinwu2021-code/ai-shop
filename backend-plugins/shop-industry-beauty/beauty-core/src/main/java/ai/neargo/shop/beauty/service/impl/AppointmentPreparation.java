package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.RegisterAppointmentCustomerReq;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.dto.AppointmentPreviewVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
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
import ai.neargo.shop.beauty.booking.policy.ResourcePlanContract;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.Set;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;

/**
 * 预览、受理预约变更（TDD-美业预约收口行业库 §2.2、§2.3）：一个行业事务里锁预约单、认领草稿（请求键唯一键防重）、
 * 交给 {@link AppointmentCoordinator#apply} 占资源并落定。重放按请求键读原结果，同键不同请求体冲突。
 */
public final class AppointmentPreparation {
    private static final String MERCHANT = "MERCHANT";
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
    private final AppointmentCoordinator coordinator;
    private final StorePrices market;
    private final Clock clock;
    public AppointmentPreparation(AppointmentPersistence db, AppointmentAccess access,
            ObjectProvider<CustomerIdentityPort> customers, ObjectProvider<ServiceCatalogFactsPort> products,
            ReceptionIdentity identities, BeautyMappers.ReceptionOperationMapper receptions,
            WorkOrderPreparation workOrders, AppointmentCoordinator coordinator, StorePrices market, Clock clock) {
        this.db = db;
        this.coordinator = coordinator;
        this.market = market;
        this.access = access;
        this.customers = customers;
        this.products = products;
        this.identities = identities; this.receptions = receptions; this.workOrders = workOrders; this.clock = clock;
        this.steps = new ReceptionSteps(db, receptions);
    }
    public AppointmentPreviewVO save(AppointmentMatching.Matched match, String customerRef, BtyAppointment target,
            long expected) {
        return save(match, customerRef, null, null, target, expected);
    }
    /** 顾客已经由服务端认定的新约。 */
    AppointmentPreviewVO save(AppointmentMatching.Matched match, ReceptionIdentity.VerifiedIdentity customer) {
        return save(match, null, null, null, customer, null, 0);
    }
    public AppointmentPreviewVO save(AppointmentMatching.Matched match, String customerRef, String guestNo, String memberNo,
            BtyAppointment target, long expected) {
        return save(match, customerRef, guestNo, memberNo, null, target, expected);
    }
    private AppointmentPreviewVO save(AppointmentMatching.Matched match, String customerRef, String guestNo,
            String memberNo, ReceptionIdentity.VerifiedIdentity known, BtyAppointment target, long expected) {
        var user = SecurityUtils.requireUser();
        String customer;
        String verifiedGuest = null;
        if (customerRef != null && guestNo != null) { throw BizException.of(ErrorCode.BAD_REQUEST); }
        ReceptionIdentity.VerifiedIdentity guest = known != null ? ("GUEST".equals(known.kind())
                ? identities.guest(match.scope().entityNo(), match.scope().storeNo(), known.reference()) : known) : guestNo == null ? null
                : identities.guest(match.scope().entityNo(), match.scope().storeNo(), guestNo);
        if (user.isConsumer()) {
            access.consumer(user.userNo()); customer = target == null ? user.userNo() : target.getCustomerRef();
        }
        else if (target != null) { customer = target.getCustomerRef(); }
        else if (guest != null) {
            customer = "USER".equals(guest.kind()) ? guest.reference() : null;
            verifiedGuest = "GUEST".equals(guest.kind()) ? guest.reference() : null;
        }
        else if (memberNo != null) {
            customer = identities.customerMember(match.scope().entityNo(), match.scope().storeNo(), memberNo);
        }
        else if (customerRef == null) { customer = null; }
        else {
            customer = customers.getObject().resolveReference(new EntitlementContext(BeautyTenant.NO, user.userNo(),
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
        p.setEndAt(match.endAt().toLocalDateTime()); p.setTimezone(market.timeZone(p.getEntityNo()));
        p.setFrozenPlan(match.plan()); p.setPlanHash(ResourcePlanContract.hash(match.plan()));
        p.setSnapshot(db.json.writeValueAsString(match.snapshot()));
        p.setExpiresAt(AppointmentPersistence.now().plusMinutes(5));
        db.tx(() -> { if (ownershipWrites != null) ownershipWrites.lockAndCheck(BeautyTenant.NO, p.getEntityNo(), p.getStoreNo()); p.setStatus(BtyAppointmentArrangement.DRAFT); db.arrangements.insert(p); return null; });
        return view(p);
    }
    public void customer(BtyAppointmentArrangement preview, String reference, String guestNo, String memberNo) {
        if (memberNo != null) {
            AppointmentPersistence.require(identities.customerMember(preview.getEntityNo(), preview.getStoreNo(),
                    memberNo).equals(preview.getCustomerRef()));
            return;
        }
        if (guestNo != null) {
            if (reference != null) { throw BizException.of(ErrorCode.BAD_REQUEST); }
            requireSame(preview, identities.guest(preview.getEntityNo(), preview.getStoreNo(), guestNo));
            return;
        }
        if (preview.getGuestRef() != null && !preview.getGuestRef().startsWith("BTG")) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (reference == null) { AppointmentPersistence.require(preview.getCustomerRef() == null); return; }
        var resolved = customers.getObject().resolveReference(new EntitlementContext(BeautyTenant.NO,
                access.actor().operatorNo(),
                BizKey.next("BTCR"), IdempotencyScope.requestHash(reference)),
                new CustomerIdentityPort.ReferenceQuery(preview.getEntityNo(), preview.getStoreNo(), reference));
        AppointmentPersistence.require(resolved.userNo().equals(preview.getCustomerRef()));
    }
    /** 预览时的顾客就是服务端认定的这一位。 */
    void customer(BtyAppointmentArrangement preview, ReceptionIdentity.VerifiedIdentity known) {
        requireSame(preview, "GUEST".equals(known.kind())
                ? identities.guest(preview.getEntityNo(), preview.getStoreNo(), known.reference()) : known);
    }
    private static void requireSame(BtyAppointmentArrangement preview, ReceptionIdentity.VerifiedIdentity identity) {
        AppointmentPersistence.require("USER".equals(identity.kind())
                ? identity.reference().equals(preview.getCustomerRef()) && preview.getGuestRef() == null
                : preview.getCustomerRef() == null && identity.reference().equals(preview.getGuestRef()));
    }
    /**
     * 给没登记顾客的预约补登记。已经是这个人就什么都不改（重复提交无害）；开了单的服务单上已经记着顾客，不能只改预约。
     * 只改预约单，过去的修订照旧留着当时的样子。
     */
    void registerCustomer(BtyAppointment observed, RegisterAppointmentCustomerReq req) {
        String entity = observed.getEntityNo(), store = observed.getStoreNo();
        var who = req.guestNo() != null ? identities.guest(entity, store, req.guestNo())
                : new ReceptionIdentity.VerifiedIdentity("USER", identities.customerMember(entity, store, req.memberNo()));
        String user = "USER".equals(who.kind()) ? who.reference() : null;
        String guest = user == null ? who.reference() : null;
        db.tx(() -> {
            var root = db.lock(observed);
            if (Objects.equals(root.getCustomerRef(), user) && Objects.equals(root.getGuestRef(), guest)) return null;
            if (root.getCustomerRef() != null || !ReceptionIdentity.anonymous(root.getGuestRef())) {
                throw BeautyReasons.conflict(BeautyReasons.APPOINTMENT_CUSTOMER_SET);
            }
            if (db.roots.countWorkOrders(entity, store, root.getAppointmentNo()) != 0) {
                throw BeautyReasons.conflict(BeautyReasons.WORK_ORDER_OPENED);
            }
            if (!root.getVersion().equals(req.expectedRevision())) {
                throw BeautyReasons.conflict(BeautyReasons.APPOINTMENT_CHANGED);
            }
            AppointmentPersistence.require(BtyAppointment.CONFIRMED.equals(root.getStatus())
                    || BtyAppointment.ARRIVED.equals(root.getStatus()));
            AppointmentPersistence.require(db.roots.update(null, Wrappers.<BtyAppointment>lambdaUpdate()
                    .set(BtyAppointment::getCustomerRef, user).set(BtyAppointment::getGuestRef, guest)
                    .set(BtyAppointment::getVersion, root.getVersion() + 1)
                    .set(BtyAppointment::getUpdatedBy, access.actor().operatorNo())
                    .set(BtyAppointment::getUpdatedAt, AppointmentPersistence.now())
                    .eq(BtyAppointment::getTenantNo, root.getTenantNo()).eq(BtyAppointment::getEntityNo, entity)
                    .eq(BtyAppointment::getAppointmentNo, root.getAppointmentNo())
                    .eq(BtyAppointment::getVersion, root.getVersion())) == 1);
            db.audit.record(BeautyAudit.Action.APPOINTMENT_CUSTOMER, entity, store, root.getAppointmentNo(), null,
                    BeautyAudit.facts("appointmentNo", root.getAppointmentNo(), "customerRef", user, "guestRef", guest));
            return null;
        });
    }
    public AppointmentPreviewVO view(BtyAppointmentArrangement p) {
        var snapshot = db.json.readValue(p.getSnapshot(), AppointmentMatching.Snapshot.class);
        return new AppointmentPreviewVO(p.getPreviewNo(), p.getExpiresAt().atOffset(ZoneOffset.UTC),
                p.getPolicyVersionNo(), p.getStartAt().atOffset(ZoneOffset.UTC), p.getEndAt().atOffset(ZoneOffset.UTC),
                snapshot.items(), snapshot.assignments(), snapshot.priceMinor());
    }
    /** 预览只能由做它的人用；顾客用了别人的，说成不存在。 */
    public void own(BtyAppointmentArrangement p) {
        var actor = access.actor();
        if (!actor.operatorNo().equals(p.getActorNo()) || !actor.realm().equals(p.getActorRealm())
                || !actor.subjectKind().equals(p.getActorKind())) {
            throw BizException.of("CONSUMER".equals(actor.realm()) ? ErrorCode.NOT_FOUND : ErrorCode.FORBIDDEN);
        }
        if ("CONSUMER".equals(actor.realm())) { access.consumer(actor.operatorNo()); }
        else { access.merchant(p.getEntityNo(), p.getStoreNo(), actor.operatorNo(), true); }
    }
    /** 请求键摘要：同一门店同一动作下，按发起人与键区分（§2.3）。 */
    static String keyHash(String realm, String kind, String actorNo, String key) {
        return IdempotencyScope.requestHash(realm, kind, actorNo, IdempotencyScope.requireKey(key));
    }

    private String keyHash(String key) {
        var actor = access.actor();
        return keyHash(actor.realm(), actor.subjectKind(), actor.operatorNo(), key);
    }

    /** 已受理过的同键变更；同键不同请求体冲突。没有为空。 */
    public AppointmentChange find(String entity, String store, String action, String key, String hash) {
        return db.accepted(entity, store, action, keyHash(key), hash);
    }

    public AppointmentChange prepare(BtyAppointmentArrangement preview, BtyAppointment target,
            long expected, String action, String key, String hash, String requestEvidence) {
        return prepare(preview, target, expected, action, key, hash, requestEvidence, root -> { });
    }
    /** {@code done}：变更做成后在同一个事务里再做的；被资源拒绝的不做。 */
    AppointmentChange prepare(BtyAppointmentArrangement preview, BtyAppointment target, long expected, String action,
            String key, String hash, String requestEvidence, Consumer<BtyAppointment> done) {
        return prepare(preview, target, expected, action, key, hash, requestEvidence, () -> { }, null, done);
    }
    public AppointmentChange prepareReception(BtyAppointmentArrangement preview, BtyAppointment target,
            long expected, String key, String hash, PreparedWorkOrderScope scope, WorkOrderPreparation frozen,
            String requestEvidence) {
        return prepareReception(preview, target, expected, key, hash, scope, frozen, requestEvidence, null);
    }
    /** 到店后改：同一事务里核对开单所依据的事实未变，再改约。 */
    public AppointmentChange prepareReception(BtyAppointmentArrangement preview, BtyAppointment target,
            long expected, String key, String hash, PreparedWorkOrderScope scope, WorkOrderPreparation frozen,
            String requestEvidence, String receptionOperationNo) {
        return prepare(preview, target, expected, "RECEPTION_CHANGE", key, hash, requestEvidence,
                () -> frozen.verifyLocked(scope), receptionOperationNo, root -> { });
    }
    private AppointmentChange prepare(BtyAppointmentArrangement preview, BtyAppointment target,
            long expected, String action, String key, String hash, String requestEvidence, Runnable lockedCheck,
            String receptionOperationNo, Consumer<BtyAppointment> done) {
        // 预约变更（行业事务）做完，再把变更号挂到开单的接待操作上（ReceptionSteps）。
        // 重放、竞争的赢家也都走一遍挂接，上一次预约侧提交后断了也能补上
        var op = prepareAppointment(preview, target, expected, action, key, hash, requestEvidence, lockedCheck,
                receptionOperationNo, done);
        return receptionOperationNo == null ? op : linkOuter(receptionOperationNo, op);
    }
    private AppointmentChange linkOuter(String receptionOperationNo, AppointmentChange op) {
        var observed = db.read(() -> receptions.selectScoped(op.entityNo(), op.storeNo(), receptionOperationNo));
        AppointmentPersistence.require(observed != null);
        return steps.update(observed, outer -> {
            AppointmentPersistence.require(op.appointmentNo().equals(outer.getAppointmentNo()));
            if (outer.getAppointmentOperationNo() != null) {
                AppointmentPersistence.require(op.operationNo().equals(outer.getAppointmentOperationNo()));
                return op;
            }
            AppointmentPersistence.require(BtyReceptionOperation.OPEN_PENDING.equals(outer.getPhase()));
            outer.setAppointmentOperationNo(op.operationNo());
            outer.setPhase(BtyReceptionOperation.RESOURCE_PENDING);
            steps.save(outer);
            return op;
        });
    }
    private AppointmentChange prepareAppointment(BtyAppointmentArrangement preview, BtyAppointment target,
            long expected, String action, String key, String hash, String requestEvidence, Runnable lockedCheck,
            String receptionOperationNo, Consumer<BtyAppointment> done) {
        boolean release = "CANCEL".equals(action) || "NO_SHOW".equals(action);
        if (release) { access.root(target, true); }
        else { own(preview); }
        String keyHash = keyHash(key);
        var existing = db.accepted(preview.getEntityNo(), preview.getStoreNo(), action, keyHash, hash);
        if (existing != null) { return existing; }
        if ("CREATE".equals(action) || "CHANGE".equals(action)) {
            var frozen = db.json.readValue(preview.getSnapshot(), AppointmentMatching.Snapshot.class);
            for (var item : frozen.items()) {
                var observed = products.getObject().service(preview.getStoreNo(), item.skuNo());
                boolean same = observed.goodsRevision() != null && observed.skuRevision() != null
                        && observed.goodsRevision().equals(item.goodsRevision())
                        && observed.skuRevision().equals(item.skuRevision())
                        && observed.priceMinor() == item.priceMinor() && observed.durationMin() == item.durationMin()
                        && preview.getEntityNo().equals(observed.store().entityNo())
                        && preview.getStoreNo().equals(observed.store().storeNo())
                        && item.skuNo().equals(observed.skuNo()) && item.goodsNo().equals(observed.goodsNo());
                if (!same) { throw BeautyReasons.conflict(BeautyReasons.SERVICE_CHANGED); }
            }
        }
        if (!release && !preview.getExpiresAt().isAfter(AppointmentPersistence.now())) {
            throw BeautyReasons.conflict(BeautyReasons.HOLD_NOT_LIVE);
        }
        try {
            return db.tx(() -> {
                if (ownershipWrites != null) ownershipWrites.lockAndCheck(BeautyTenant.NO, preview.getEntityNo(), preview.getStoreNo());
                if (target == null) {
                    var locked = db.arrangements.selectByPreviewForUpdate(preview.getEntityNo(), preview.getStoreNo(),
                            preview.getPreviewNo());
                    AppointmentPersistence.require(locked != null
                            && BtyAppointmentArrangement.DRAFT.equals(locked.getStatus())
                            && locked.getAppointmentNo() == null && locked.getChangeNo() == null);
                }
                var root = target == null ? createRoot(preview) : db.lock(target);
                AppointmentPersistence.require(root != null
                        && (root.getVersion() == expected || target == null && expected == 0));
                requireChangeable(root, action);
                if (target != null) {
                    AppointmentPersistence.require(Objects.equals(root.getHoldNo(), target.getHoldNo()));
                }
                if (receptionOperationNo != null) {
                    var outer = receptions.selectScoped(root.getEntityNo(), root.getStoreNo(), receptionOperationNo);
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
                var change = prepareLocked(preview, root, action, keyHash, hash, requestEvidence, BizKey.next("BTOP"));
                if (change.succeeded()) { done.accept(root); }
                return change;
            });
        } catch (DuplicateKeyException race) {
            var winner = db.accepted(preview.getEntityNo(), preview.getStoreNo(), action, keyHash, hash);
            if (winner == null) { throw race; }
            return winner;
        }
    }
    /**
     * 这张预约现在的状态能不能做这种变更。已到店的只有两种：开单时换安排，商家取消；都要还没开服务单。开单与变更都锁着
     * 预约改，所以锁内看到没有服务单号，就是还没开。
     */
    void requireChangeable(BtyAppointment root, String action) {
        if (!BtyAppointment.ARRIVED.equals(root.getStatus())) {
            if ("RECEPTION_CHANGE".equals(action) || !BtyAppointment.HELD.equals(root.getStatus())
                    && !BtyAppointment.CONFIRMED.equals(root.getStatus())) {
                throw BeautyReasons.conflict(BeautyReasons.APPOINTMENT_CHANGED);
            }
            return;
        }
        boolean storeCancels = "CANCEL".equals(action) && MERCHANT.equals(access.actor().realm());
        if (!storeCancels && !"RECEPTION_CHANGE".equals(action)) {
            throw BeautyReasons.conflict(BeautyReasons.APPOINTMENT_CHANGED);
        }
        if (root.getWorkOrderNo() == null) return;
        throw storeCancels ? BeautyReasons.conflict(BeautyReasons.WORK_ORDER_OPENED)
                : BizException.of(ErrorCode.CONFLICT);
    }
    /**
     * 取消、爽约的原因与凭证记在预约上（与受理同一个锁住预约的事务、释放成功之后；只改这两列）。
     * 请求原文是 {@code CancelAppointmentReq} 或 {@code RecordNoShowReq} 的 JSON。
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
    /** 店员替顾客做的才记审计；顾客自己做的，修订行上已经是他本人。 */
    private static BeautyAudit.Action audited(String action) {
        return switch (action) {
            case "CREATE" -> BeautyAudit.Action.APPOINTMENT_CREATE;
            case "CANCEL" -> BeautyAudit.Action.APPOINTMENT_CANCEL;
            case "NO_SHOW" -> BeautyAudit.Action.APPOINTMENT_NO_SHOW;
            default -> BeautyAudit.Action.APPOINTMENT_CHANGE;
        };
    }
    /** 预约单已锁：认领这次变更的那一版草稿，交给协调器占资源、落定。 */
    private AppointmentChange prepareLocked(BtyAppointmentArrangement preview, BtyAppointment root,
            String action, String keyHash, String hash, String requestEvidence, String changeNo) {
        var actor = access.actor();
        var revision = changeRevision(preview, root, action);
        var now = AppointmentPersistence.now();
        AppointmentPersistence.require(db.arrangements.claim(root.getEntityNo(), root.getStoreNo(),
                revision.getPreviewNo(), revision.getVersion(), root.getAppointmentNo(),
                db.arrangements.nextRevision(root.getEntityNo(), root.getStoreNo(), root.getAppointmentNo()), action,
                changeNo, keyHash, hash, root.getVersion(), actor.operatorNo(), now) == 1);
        var claimed = db.arrangements.selectByChangeForUpdate(root.getEntityNo(), root.getStoreNo(), changeNo);
        var result = coordinator.apply(root, claimed, actor.operatorNo());
        if (result.succeeded() && ("CANCEL".equals(action) || "NO_SHOW".equals(action))) {
            recordCancelReason(root, requestEvidence);
        }
        if (result.succeeded() && MERCHANT.equals(actor.realm())) {
            db.audit.record(audited(action), root.getEntityNo(), root.getStoreNo(), root.getAppointmentNo(),
                    root.getCancelReason(), BeautyAudit.facts("appointmentNo", root.getAppointmentNo(),
                            "customerRef", root.getCustomerRef(), "guestRef", root.getGuestRef(),
                            "startAt", claimed.getStartAt().toString()));
        }
        return result;
    }
    /**
     * 这次变更的那一行修订：新约、改约、到店后改就是预览的草稿；同一预览上次被资源拒绝后重试，照被拒那一版另起一行草稿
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
    /** 散客接待建预约：预约单、草稿与这次新约在同一个行业事务里，接待操作随后挂接。 */
    public AppointmentChange prepareReception(String entity, String store, String actor, String number) {
        access.merchant(entity, store, actor, true);
        identities.authorize(entity, store, actor);
        var observed = db.read(() -> receptions.selectScoped(entity, store, number));
        AppointmentPersistence.require(observed != null && "RECEIVE_WALK_IN".equals(observed.getAction())
                && "BAPI-048".equals(observed.getEndpoint()));
        if (observed.getAppointmentOperationNo() != null) { return linkedReception(observed); }
        var payload = db.json.readValue(observed.getFrozenPayload(), WalkInPayload.class);
        var match = payload.matched();
        AppointmentPersistence.require(match != null && BeautyTenant.NO.equals(match.scope().tenantNo())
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
        preview.setTimezone(market.timeZone(entity)); preview.setFrozenPlan(match.plan());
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
    private AppointmentChange createReception(String entity, String store, String number,
            BtyReceptionOperation observed, WalkInPayload payload, AppointmentMatching.Matched match,
            BtyAppointmentArrangement preview) {
        return steps.advance(observed, Set.of(BtyReceptionOperation.RECEIVED), () -> {
            // 上次已建好预约与这次新约、提交后断了：按冻结的号认出来，只补接待操作
            var built = db.root(payload.appointmentNo());
            if (built != null) {
                var op = db.operation(payload.appointmentOperationNo());
                AppointmentPersistence.require(built.getAppointmentNo().equals(op.appointmentNo())
                        && entity.equals(built.getEntityNo()) && store.equals(built.getStoreNo()));
                return op;
            }
            var root = createRoot(preview, payload.appointmentNo(), BtyAppointment.WALK_IN);
            workOrders.verifyCreateLocked(match);
            if (ownershipWrites != null) ownershipWrites.lockAndCheck(BeautyTenant.NO, preview.getEntityNo(), preview.getStoreNo());
            // 锁等待之后才看时间：计划已开始就整体回滚，交给重新排期（不把「已过开始时间」记成资源拒绝）
            var at = clock.instant();
            if (ai.neargo.shop.beauty.booking.policy.ResourcePlanCodec.decode(match.plan()).demands().stream()
                    .flatMap(d -> d.intervals().stream()).anyMatch(i -> !i.startAt().isAfter(at))) {
                throw new ReceptionPlanExpired();
            }
            preview.setStatus(BtyAppointmentArrangement.DRAFT); db.arrangements.insert(preview);
            return prepareLocked(preview, root, "CREATE", walkInKeyHash(preview, payload.appointmentKey()),
                    payload.appointmentRequestHash(), "{\"receptionOperationNo\":\"" + number + "\"}",
                    payload.appointmentOperationNo());
        }, (outer, op) -> {
            AppointmentPersistence.require(observed.getRequestHash().equals(outer.getRequestHash())
                    && observed.getFrozenPayload().equals(outer.getFrozenPayload())
                    && outer.getAppointmentNo() == null && outer.getAppointmentOperationNo() == null);
            outer.setAppointmentNo(op.appointmentNo()); outer.setAppointmentOperationNo(op.operationNo());
            outer.setPhase(BtyReceptionOperation.RESOURCE_PENDING); outer.setNextRetryAt(AppointmentPersistence.now());
            steps.save(outer);
            return op;
        }, outer -> {
            AppointmentPersistence.require(outer.getAppointmentOperationNo() != null);
            return linkedReception(outer);
        });
    }
    private static String walkInKeyHash(BtyAppointmentArrangement preview, String key) {
        return keyHash(preview.getActorRealm(), preview.getActorKind(), preview.getActorNo(), key);
    }
    /** Separates a rolled-back CREATE from ordinary conflicts so only expiry becomes reschedule-PENDING. */
    static final class ReceptionPlanExpired extends RuntimeException { }
    /** 接待挂接的新约按落库的事实核对（预览即这一版修订），不看恢复它的员工是谁。 */
    public AppointmentChange linkedReception(BtyReceptionOperation outer) {
        var p = db.json.readValue(outer.getFrozenPayload(), WalkInPayload.class);
        var op = db.operation(outer.getAppointmentOperationNo());
        var preview = db.preview(p.previewNo());
        var root = db.root(p.appointmentNo());
        AppointmentPersistence.require(root != null && p.matched() != null
                && outer.getTenantNo().equals(root.getTenantNo()) && outer.getEntityNo().equals(root.getEntityNo())
                && outer.getStoreNo().equals(root.getStoreNo())
                && outer.getTenantNo().equals(preview.getTenantNo())
                && outer.getEntityNo().equals(preview.getEntityNo()) && outer.getStoreNo().equals(preview.getStoreNo())
                && op.actorNo().equals(preview.getActorNo()) && op.actorRealm().equals(preview.getActorRealm())
                && op.actorKind().equals(preview.getActorKind()) && preview.getBasedOnRevision() == 0
                && preview.getFrozenPlan().equals(p.matched().plan())
                && Objects.equals(root.getCustomerRef(), preview.getCustomerRef())
                && Objects.equals(root.getGuestRef(), preview.getGuestRef())
                && ("USER".equals(outer.getIdentityKind())
                    ? outer.getIdentityRef().equals(preview.getCustomerRef()) && preview.getGuestRef() == null
                    : "GUEST".equals(outer.getIdentityKind()) && preview.getCustomerRef() == null
                        && outer.getIdentityRef().equals(preview.getGuestRef())));
        AppointmentPersistence.require("CREATE".equals(op.action())
                && outer.getTenantNo().equals(op.tenantNo()) && outer.getEntityNo().equals(op.entityNo())
                && outer.getStoreNo().equals(op.storeNo()) && p.appointmentNo().equals(op.appointmentNo())
                && p.appointmentNo().equals(outer.getAppointmentNo()) && p.previewNo().equals(op.previewNo())
                && p.appointmentOperationNo().equals(op.operationNo())
                && walkInKeyHash(preview, p.appointmentKey()).equals(preview.getRequestKeyHash())
                && p.appointmentRequestHash().equals(preview.getRequestHash()));
        return op;
    }

    private BtyAppointment createRoot(BtyAppointmentArrangement p) {
        return createRoot(p, BizKey.next("BTA"),
                "CONSUMER".equals(p.getActorRealm()) ? BtyAppointment.ONLINE : BtyAppointment.STAFF);
    }
    private BtyAppointment createRoot(BtyAppointmentArrangement p, String number, String source) {
        if (ownershipWrites != null) ownershipWrites.lockAndCheck(BeautyTenant.NO, p.getEntityNo(), p.getStoreNo());
        var root = new BtyAppointment();
        root.setEntityNo(p.getEntityNo()); root.setStoreNo(p.getStoreNo());
        root.setAppointmentNo(number); root.setCustomerRef(p.getCustomerRef());
                root.setGuestRef(p.getGuestRef());
        root.setSource(source); root.setStatus(BtyAppointment.HELD);
        root.setStartAt(p.getStartAt()); root.setEndAt(p.getEndAt()); root.setTimezone(p.getTimezone());
        root.setPolicyVersionNo(p.getPolicyVersionNo()); root.setVersion(1L); root.setCurrentRevision(0L);
        db.roots.insert(root);
        return root;
    }
}

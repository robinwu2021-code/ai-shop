package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.ClaimGuestReq;
import ai.neargo.shop.beauty.dto.GuestClaimVO;
import ai.neargo.shop.beauty.dto.GuestRegistrationVO;
import ai.neargo.shop.beauty.dto.RegisterGuestReq;
import ai.neargo.shop.beauty.entity.BtyGuestClaimReceipt;
import ai.neargo.shop.beauty.entity.BtyReceptionOperation;
import ai.neargo.shop.beauty.entity.IndGuestRegistration;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.CustomerAllergyStore;
import ai.neargo.shop.beauty.policy.GuestFact;
import ai.neargo.shop.beauty.policy.GuestRegistrationStore;
import ai.neargo.shop.beauty.policy.ReceptionAccess;
import ai.neargo.shop.beauty.policy.ReceptionIdentity;
import ai.neargo.shop.beauty.service.GuestRegistrationService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.function.Supplier;

/** 散客登记与认领（TDD-散客登记迁行业库 §2.5）：登记、认领回执、接待操作同在行业库，各在一个事务里落成。 */
public final class GuestRegistrationServiceImpl implements GuestRegistrationService {
    private final AppointmentPersistence db;
    private final ReceptionAccess access;
    private final ReceptionIdentity identities;
    private final ReceptionPreparation preparations;
    private final GuestRegistrationStore guests;
    private final BeautyMappers.ReceptionOperationMapper operations;
    /** 接待操作的唯一写入口（TDD §2.2.1）。 */
    private final ReceptionSteps steps;
    private final BeautyMappers.GuestClaimReceiptMapper receipts;
    private final CustomerAllergyStore allergies;
    public GuestRegistrationServiceImpl(AppointmentPersistence db, ReceptionAccess access, ReceptionIdentity identities,
            ReceptionPreparation preparations, GuestRegistrationStore guests,
            BeautyMappers.ReceptionOperationMapper operations, BeautyMappers.GuestClaimReceiptMapper receipts,
            CustomerAllergyStore allergies) {
        this.db = db; this.access = access; this.identities = identities; this.preparations = preparations;
        this.guests = guests; this.operations = operations; this.receipts = receipts;
        this.allergies = allergies;
        this.steps = new ReceptionSteps(db, operations);
    }
    @Override
    public GuestRegistrationVO registerGuest(String entity, String store, String actor, RegisterGuestReq req,
            String key) {
        var scope = access.customer(entity, store, actor);
        if (req == null) { throw BizException.of(ErrorCode.BAD_REQUEST); }
        String hash = guests.fingerprint(scope, req.contact(), req.displayName());
        var op = preparations.find(entity, store, actor, ReceptionPreparation.REGISTER_ENDPOINT, key, hash);
        if (op == null) {
            var draft = guests.draft(scope, req.contact(), req.displayName());
            op = preparations.completeRegistration(entity, store, actor, key, hash,
                    new ReceptionPreparation.RegistrationResult(draft.row().getGuestNo(), draft.tokenCipher()),
                    () -> guests.insert(draft));
        }
        var result = db.json.readValue(op.getResult(), ReceptionPreparation.RegistrationResult.class);
        // 重发时返回登记当时的结果，之后有没有认领都一样
        return new GuestRegistrationVO(null, result.guestNo(),
                guests.token(scope, result.guestNo(), result.tokenCipher()), IndGuestRegistration.REGISTERED, 1L,
                BtyReceptionOperation.SUCCEEDED, null);
    }
    @Override
    public GuestClaimVO claimGuest(String entity, String store, String actor, String guest, ClaimGuestReq req,
            String key) {
        var scope = access.customer(entity, store, actor);
        if (guest == null || guest.isBlank() || guest.length() > 32 || req == null) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        String hash = IdempotencyScope.requestHash("CLAIM_V1", guest, req.verifiedIdentity(), req.claimToken());
        var prior = preparations.findClaim(entity, store, key, hash);
        if (prior != null) {
            if (BtyReceptionOperation.SUCCEEDED.equals(prior.getPhase())) { return result(prior); }
            // 登记已认领而接待操作还没落结果：迁到行业库之前两边不在一个事务里留下的，直接补结果
            if (guests.get(scope, guest).claimed()) { return finish(prior, () -> guests.locked(scope, guest)); }
        }
        String user = identities.customer(entity, store, req.verifiedIdentity());
        var verified = guests.verify(scope, guest, req.claimToken());
        AppointmentPersistence.require(!verified.claimed() || user.equals(verified.userNo()));
        var op = preparations.beginClaim(entity, store, guest, user, key, hash);
        AppointmentPersistence.require(user.equals(op.getIdentityRef()));
        return finish(op, () -> guests.claim(scope, guest, req.claimToken(), user));
    }
    /** Internal recovery consumes an original verified intent under the current authorized employee's identity. */
    public GuestClaimVO recoverClaim(String entity, String store, String actor, String operationNo) {
        var scope = access.customer(entity, store, actor);
        var op = db.read(() -> operations.selectOne(Wrappers.<BtyReceptionOperation>lambdaQuery()
                .eq(BtyReceptionOperation::getTenantNo, BeautyTenant.NO).eq(BtyReceptionOperation::getEntityNo, entity)
                .eq(BtyReceptionOperation::getStoreNo, store).eq(BtyReceptionOperation::getOperationNo, operationNo)
                .eq(BtyReceptionOperation::getEndpoint, "BAPI-032")));
        if (op == null) { throw BizException.of(ErrorCode.NOT_FOUND); }
        if (BtyReceptionOperation.SUCCEEDED.equals(op.getPhase())) { return result(op); }
        String guest = payload(op).guestNo();
        return guests.get(scope, guest).claimed() ? finish(op, () -> guests.locked(scope, guest))
                : pending(op, "REQUIRES_FRESH_IDENTITY_PROOF");
    }
    /** 一个行业事务：锁接待操作 → 认领（{@code claim} 锁登记行）→ 写回执 → 过敏提醒归到账号 → 落结果。登记行锁着，同一散客不会并发写回执。 */
    private GuestClaimVO finish(BtyReceptionOperation observed, Supplier<GuestFact> claim) {
        return steps.update(observed, op -> {
            AppointmentPersistence.require(op.getRequestHash().equals(observed.getRequestHash()));
            if (BtyReceptionOperation.SUCCEEDED.equals(op.getPhase())) { return result(op); }
            var fact = claim.get();
            AppointmentPersistence.require(fact.claimed() && fact.revision() == GuestFact.CLAIMED_REVISION
                    && payload(op).targetUserNo().equals(fact.userNo()) && op.getIdentityRef().equals(fact.userNo()));
            String hash = IdempotencyScope.requestHash("GUEST_CLAIM_RECEIPT_V1", op.getTenantNo(), op.getEntityNo(),
                    op.getStoreNo(), fact.guestNo(), "CLAIMED", fact.userNo(), Long.toString(fact.revision()));
            var receipt = receipts.selectOne(Wrappers.<BtyGuestClaimReceipt>lambdaQuery()
                    .eq(BtyGuestClaimReceipt::getTenantNo, op.getTenantNo())
                    .eq(BtyGuestClaimReceipt::getEntityNo, op.getEntityNo())
                    .eq(BtyGuestClaimReceipt::getStoreNo, op.getStoreNo())
                    .eq(BtyGuestClaimReceipt::getGuestNo, fact.guestNo()));
            if (receipt == null) {
                receipt = new BtyGuestClaimReceipt(); receipt.setEntityNo(op.getEntityNo());
                receipt.setStoreNo(op.getStoreNo()); receipt.setGuestNo(fact.guestNo());
                receipt.setUserNo(fact.userNo()); receipt.setClaimRevision(fact.revision());
                receipt.setOwnerReceiptHash(hash); receipt.setRecordedAt(AppointmentPersistence.now());
                receipts.insert(receipt);
            } else {
                AppointmentPersistence.require(fact.userNo().equals(receipt.getUserNo())
                        && fact.revision() == receipt.getClaimRevision() && hash.equals(receipt.getOwnerReceiptHash()));
            }
            allergies.claimed(op.getEntityNo(), fact.guestNo(), fact.userNo());
            var result = new GuestClaimVO(op.getOperationNo(), fact.guestNo(), fact.userNo(), fact.revision(),
                    BtyReceptionOperation.SUCCEEDED, null);
            op.setPhase(BtyReceptionOperation.SUCCEEDED); op.setResult(db.json.writeValueAsString(result));
            steps.save(op);
            db.audit.record(BeautyAudit.Action.GUEST_CLAIM, op.getEntityNo(), op.getStoreNo(), fact.guestNo(), null,
                    BeautyAudit.facts("guestNo", fact.guestNo(), "userNo", fact.userNo()));
            return result;
        });
    }
    private ReceptionPreparation.ClaimPayload payload(BtyReceptionOperation op) {
        return db.json.readValue(op.getFrozenPayload(), ReceptionPreparation.ClaimPayload.class);
    }
    private GuestClaimVO result(BtyReceptionOperation op) {
        return db.json.readValue(op.getResult(), GuestClaimVO.class);
    }
    private GuestClaimVO pending(BtyReceptionOperation op, String action) {
        return new GuestClaimVO(op.getOperationNo(), payload(op).guestNo(), op.getIdentityRef(), null,
                "PENDING", action);
    }
}

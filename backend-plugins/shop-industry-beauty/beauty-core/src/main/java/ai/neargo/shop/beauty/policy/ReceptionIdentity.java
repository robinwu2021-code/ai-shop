package ai.neargo.shop.beauty.policy;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.spi.member.CustomerIdentityPort;

import org.springframework.beans.factory.ObjectProvider;

/** Only real owner facts can turn explicit guest numbers or short references into canonical scoped identities. */
public final class ReceptionIdentity {
    private final ReceptionAccess access;
    private final GuestRegistrationStore guests;
    private final ObjectProvider<CustomerIdentityPort> customers;
    public ReceptionIdentity(ReceptionAccess access, GuestRegistrationStore guests,
            ObjectProvider<CustomerIdentityPort> customers) {
        this.access = access; this.guests = guests; this.customers = customers;
    }
    /** Keeps internal continuation on the current real employee's customer permission. */
    public void authorize(String entity, String store, String actor) { access.customer(entity, store, actor); }
    public VerifiedIdentity guest(String entity, String store, String guestNo) {
        return identity(guestFact(entity, store, guestNo));
    }

    /** 本店散客的当前登记。 */
    public GuestFact guestFact(String entity, String store, String guestNo) {
        return guests.get(access.customer(entity, store, SecurityUtils.requireUser().userNo()), guestNo);
    }

    public String customer(String entity, String store, String reference) {
        var user = SecurityUtils.requireUser();
        access.customer(entity, store, user.userNo());
        var result = customers.getObject().resolveClaimReference(new EntitlementContext(user.tenantNo(), user.userNo(),
                BizKey.next("BTCR"), IdempotencyScope.requestHash(reference)),
                new CustomerIdentityPort.ReferenceQuery(entity, store, reference));
        if (result == null || result.userNo() == null || result.userNo().isBlank()) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return result.userNo();
    }

    /**
     * A scoped member selector identifies a current user without minting consumer purchase
     * evidence.
     */
    public String customerMember(String entity, String store, String memberNo) {
        var user = SecurityUtils.requireUser();
        var original = access.customer(entity, store, user.userNo());
        var result =
                customers
                        .getObject()
                        .resolveCounterReference(
                                new EntitlementContext(
                                        user.tenantNo(),
                                        user.userNo(),
                                        BizKey.next("BTMR"),
                                        IdempotencyScope.requestHash(entity, store, memberNo)),
                                new CustomerIdentityPort.CounterReferenceQuery(
                                        entity, store, memberNo));
        // The current actor and permission may have changed while the identity owner was reading.
        var current = access.customer(entity, store, user.userNo());
        if (!original.equals(current)) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        if (result == null
                || result.userNo() == null
                || result.userNo().isBlank()
                || result.userNo().length() > 64
                || !result.userNo().equals(result.userNo().strip())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return result.userNo();
    }

    /** 凭散客手里的令牌认身份；只有散客号证明不了是本人。 */
    public VerifiedIdentity verifyGuest(String entity, String store, String guestNo, String token) {
        return identity(guests.verify(access.customer(entity, store, SecurityUtils.requireUser().userNo()), guestNo,
                token));
    }
    /** Real consumer proof is checked by its owner under the current consumer namespace. */
    public String consumer(String memberCode) {
        var user = SecurityUtils.requireUser();
        var result = customers.getObject().verifyConsumerProof(new EntitlementContext(user.tenantNo(), user.userNo(),
                BizKey.next("BTMC"), IdempotencyScope.requestHash(memberCode)), memberCode);
        if (result == null || !user.userNo().equals(result.userNo())) { throw BizException.of(ErrorCode.FORBIDDEN); }
        return result.userNo();
    }
    /** 单据上已经记着的散客现在是谁：被认领了就是那个账号。只换身份，不给资料，看单据的权限由调用方核对。 */
    public VerifiedIdentity recorded(String entity, String store, String guestNo) {
        return guests.claimedBy(entity, store, guestNo).map(user -> new VerifiedIdentity("USER", user))
                .orElseGet(() -> new VerifiedIdentity("GUEST", guestNo));
    }

    /** 没有登记顾客的预约：散客号只是占位，登记库里没有这个人。 */
    public static boolean anonymous(String guestNo) { return guestNo == null || guestNo.startsWith("BTG"); }

    private static VerifiedIdentity identity(GuestFact fact) {
        return fact.claimed() ? new VerifiedIdentity("USER", fact.userNo())
                : new VerifiedIdentity("GUEST", fact.guestNo());
    }
    public record VerifiedIdentity(String kind, String reference) { }
}

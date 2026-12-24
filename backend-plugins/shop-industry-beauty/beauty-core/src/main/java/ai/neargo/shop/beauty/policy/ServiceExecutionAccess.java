package ai.neargo.shop.beauty.policy;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort.Observation;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort.OperatorPersonnelFact;
import ai.neargo.shop.spi.security.DelegatedIdentity;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import org.springframework.beans.factory.ObjectProvider;
import java.time.Clock;
import java.util.Objects;

/** SELF resolves the current Task62 account/person link, independently of financial ORDER_VIEW authority. */
public final class ServiceExecutionAccess {
    private final ObjectProvider<PersonnelOperatorFactsPort> personnel;
    private final Clock clock;

    public ServiceExecutionAccess(ObjectProvider<PersonnelOperatorFactsPort> personnel, Clock clock) {
        this.personnel = Objects.requireNonNull(personnel);
        this.clock = Objects.requireNonNull(clock);
    }

    /** Scope is validated by the actual membership/person owner, never a client staff-number claim. */
    public Current requireSelf(String entityNo, String storeNo) {
        var identity = DelegatedIdentityContext.current();
        if (!BeautyTenant.NO.equals(identity.tenantNo()) || !"MERCHANT".equals(identity.realm())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        var owner = personnel.getIfAvailable();
        if (owner == null) throw BeautyReasons.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
        var query = new MerchantOperatorAccessPort.Query(BeautyTenant.NO, entityNo, storeNo,
                identity.actorNo(), identity.realm(), identity.subjectKind(), "biz:service:task:self");
        var observed = observe(owner, new PersonnelOperatorFactsPort.Query(query));
        String refusal = switch (observed.state()) {
            case LINKED -> effective(observed.personnel()) ? null : BeautyReasons.ASSIGNMENT_NOT_EFFECTIVE;
            case UNLINKED -> BeautyReasons.ACCOUNT_NOT_LINKED;
            case NOT_IN_STORE -> BeautyReasons.NOT_IN_STORE;
            case SUSPENDED -> BeautyReasons.STORE_PAUSED;
            case NOT_EFFECTIVE -> BeautyReasons.ASSIGNMENT_NOT_EFFECTIVE;
        };
        if (refusal != null) throw BeautyReasons.of(ErrorCode.FORBIDDEN, refusal);
        return new Current(identity, observed.personnel(), namespace(identity, entityNo, storeNo));
    }

    /** 人员归属方拒绝就是没有「做自己的服务任务」权限，补上原因；其余错误原样抛出。 */
    private static Observation observe(PersonnelOperatorFactsPort owner, PersonnelOperatorFactsPort.Query query) {
        try {
            return owner.current(query);
        } catch (BizException failure) {
            if (failure.errorCode() != ErrorCode.FORBIDDEN) throw failure;
            throw BeautyReasons.of(ErrorCode.FORBIDDEN, BeautyReasons.NO_PERMISSION);
        }
    }

    private boolean effective(OperatorPersonnelFact personnel) {
        var now = clock.instant();
        return !now.isBefore(personnel.validFrom())
                && (personnel.validTo() == null || now.isBefore(personnel.validTo()));
    }

    /** 请求键按操作人与门店分开：别人拿到同一个键也重放不了。 */
    public static String namespace(DelegatedIdentity identity, String entityNo, String storeNo) {
        return IdempotencyScope.requestHash("BEAUTY_EXECUTION_ACTOR_V1", identity.tenantNo(), entityNo, storeNo,
                identity.realm(), identity.subjectKind(), identity.actorNo());
    }

    /** Slow IO cannot turn a prior observed link into permission for the final local mutation. */
    public Current requireSame(String entityNo, String storeNo, Current expected) {
        var current = requireSelf(entityNo, storeNo);
        if (!current.equals(expected)) throw BizException.of(ErrorCode.FORBIDDEN);
        return current;
    }

    public record Current(DelegatedIdentity identity, OperatorPersonnelFact personnel, String namespaceHash) {}
}

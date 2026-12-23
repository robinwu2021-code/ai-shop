package ai.neargo.shop.beauty.policy;

import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.CounterCustomerRef;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;


import org.springframework.beans.factory.ObjectProvider;


/** 送审、账单、追踪的授权：商家与门店范围、顾客数据权限与订单权限都按当前登录人现查。 */
public final class ServiceSubmissionAccess {
    private final AppointmentAccess appointments;
    private final ReceptionIdentity identities;
    private final ObjectProvider<MerchantOperatorAccessPort> operators;

    public ServiceSubmissionAccess(
            AppointmentAccess appointments,
            ReceptionIdentity identities,
            ObjectProvider<MerchantOperatorAccessPort> operators) {
        this.appointments = appointments;
        this.identities = identities;
        this.operators = operators;
    }

    /** Authorization happens outside all local transactions and is repeated on every replay. */
    public LoginUser authorize(
            String entity, String store, String actor, boolean write, boolean prepare) {
        appointments.merchant(entity, store, actor, write);
        identities.authorize(entity, store, actor);
        var user = appointments.current(actor);
        requireGrant(user, entity, store, BizPerms.ORDER_VIEW);
        if (prepare) {
            requireGrant(user, entity, store, BizPerms.CHECKOUT_PREPARE);
        }
        return user;
    }

    /** 改价要零售的「收銀時改成交價」；没有时与零售柜台回同一个错误码。必须在事务外调用。 */
    public void requireReprice(String entity, String store, String actor) {
        if (!appointments.can(entity, store, actor, BizPerms.ORDER_REPRICE))
            throw BizException.of(ErrorCode.BIZ_ROLE_FORBIDDEN);
    }

    /** 柜台顾客换成订单买家：会员换成 userNo，临客凭登记凭证核实（已认领的也换成 userNo）。必须在事务外调用。 */
    public ReceptionIdentity.VerifiedIdentity customer(String entity, String store, CounterCustomerRef customer) {
        return CounterCustomerRef.USER.equals(customer.kind())
                ? new ReceptionIdentity.VerifiedIdentity(CounterCustomerRef.USER,
                        identities.customerMember(entity, store, customer.memberNo()))
                : identities.verifyGuest(entity, store, customer.guestNo(), customer.claimToken());
    }

    /** 服务单上的顾客：会员原样，散客被认领了就换成账号，没认领的没有账号。必须在事务外调用。 */
    public ReceptionIdentity.VerifiedIdentity customer(BtyWorkOrder order) {
        return CounterCustomerRef.USER.equals(order.getIdentityKind())
                ? new ReceptionIdentity.VerifiedIdentity(order.getIdentityKind(), order.getIdentityRef())
                : identities.recorded(order.getEntityNo(), order.getStoreNo(), order.getIdentityRef());
    }

    private void requireGrant(LoginUser user, String entity, String store, String permission) {
        var owner = operators.getIfAvailable();
        if (owner == null
                || !owner.allowed(
                        new MerchantOperatorAccessPort.Query(
                                BeautyTenant.NO,
                                entity,
                                store,
                                user.userNo(),
                                user.realm().name(),
                                user.subjectKind().name(),
                                permission))) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
    }
}

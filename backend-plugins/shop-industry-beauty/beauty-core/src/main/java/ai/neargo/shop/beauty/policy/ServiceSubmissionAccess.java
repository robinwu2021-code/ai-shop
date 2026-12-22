package ai.neargo.shop.beauty.policy;

import ai.neargo.shop.beauty.BeautyTenant;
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

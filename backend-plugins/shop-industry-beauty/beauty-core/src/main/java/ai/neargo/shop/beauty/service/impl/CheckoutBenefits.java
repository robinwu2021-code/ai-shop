package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.PublishStorePolicyVersionReq.Policy;
import ai.neargo.shop.beauty.dto.SubmitServicesReq.SourceSelection;
import ai.neargo.shop.beauty.entity.BtyStorePolicy;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.ServiceSubmissionAccess;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

/** 结账能不能用活动、券和改价（TDD-美业优惠券与改价 §2.5、§2.6）：先看门店开关，改价再看权限。算多少归零售。 */
public final class CheckoutBenefits {
    private final AppointmentPersistence db;
    private final BeautyMappers.StorePolicyMapper policies;
    private final ServiceSubmissionAccess access;

    public CheckoutBenefits(AppointmentPersistence db, BeautyMappers.StorePolicyMapper policies,
            ServiceSubmissionAccess access) {
        this.db = db;
        this.policies = policies;
        this.access = access;
    }

    /** 门店没有政策、或没开这个能力，都是没启用。 */
    boolean enabled(String entity, String store) {
        var head = db.read(() -> policies.selectOne(BtyStorePolicy.beautyQuery()
                .eq(BtyStorePolicy::getTenantNo, BeautyTenant.NO).eq(BtyStorePolicy::getEntityNo, entity)
                .eq(BtyStorePolicy::getStoreNo, store).eq(BtyStorePolicy::getStatus, BtyStorePolicy.ACTIVE)));
        return head != null && head.capabilitySet(db.json).contains(Policy.CHECKOUT_BENEFIT);
    }

    /** 这次选了活动、券或改价就要过这一关；什么都没选的不问。必须在事务外调用。 */
    void require(String entity, String store, String actor, SourceSelection source) {
        if (!source.discounted()) return;
        if (!enabled(entity, store)) throw BizException.of(ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION);
        if (source.manual() != null) access.requireReprice(entity, store, actor);
    }
}

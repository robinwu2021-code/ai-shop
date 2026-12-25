package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.policy.GuestRegistrationStore;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import java.util.Objects;

/** 哪位顾客能看这张服务单：本人、认领了它的散客、扫过它的码的账号。都不是与不存在一样，回 10404。 */
public final class WorkOrderVisitors {
    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final BeautyMappers.WorkOrderMapper orders;
    private final GuestRegistrationStore guests;
    private final WorkOrderPasses passes;

    public WorkOrderVisitors(AppointmentPersistence db, AppointmentAccess access, BeautyMappers.WorkOrderMapper orders,
            GuestRegistrationStore guests, WorkOrderPasses passes) {
        this.db = db;
        this.access = access;
        this.orders = orders;
        this.guests = guests;
        this.passes = passes;
    }

    /** 必须在事务外调用。 */
    BtyWorkOrder require(String user, String number) {
        access.consumer(user);
        var owned = db.read(() -> orders.selectOwned(user, number));
        if (owned != null) return owned;
        var admitted = passes.admitted(user, number);
        return admitted != null ? admitted : claimed(user, number);
    }

    /** 认领凭证在事务外查，查完重读一次，防止中途换了人。 */
    private BtyWorkOrder claimed(String user, String number) {
        var candidate = found(db.read(() -> orders.selectClaimedCandidate(user, number)));
        String entity = candidate.getEntityNo(), store = candidate.getStoreNo();
        var context = found(db.read(() -> orders.selectContext(entity, store, number)));
        if (!"GUEST".equals(context.getIdentityKind())
                || !guests.claimedBy(user, entity, store, context.getIdentityRef())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        var reread = found(db.read(() -> orders.selectClaimed(entity, store, context.getIdentityRef(), number)));
        var latest = found(db.read(() -> orders.selectContext(entity, store, number)));
        if (!Objects.equals(candidate.getVersion(), reread.getVersion())
                || !Objects.equals(context.getVersion(), latest.getVersion())
                || !context.getIdentityKind().equals(latest.getIdentityKind())
                || !context.getIdentityRef().equals(latest.getIdentityRef())
                || !candidate.getCustomerRef().equals(reread.getCustomerRef())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return reread;
    }

    private static <T> T found(T row) {
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return row;
    }
}

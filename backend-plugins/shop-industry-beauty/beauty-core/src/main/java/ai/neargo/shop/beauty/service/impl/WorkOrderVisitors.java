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

    /** {@code consents}：能不能替这张单拿主意（同意加项）。帮别人付的人只能看和付。 */
    record Visit(BtyWorkOrder order, boolean consents) { }

    /** 必须在事务外调用。 */
    BtyWorkOrder require(String user, String number) {
        return visit(user, number).order();
    }

    /** 只能看和付的，与看不到一样。必须在事务外调用。 */
    BtyWorkOrder requireConsent(String user, String number) {
        var visit = visit(user, number);
        return found(visit.consents() ? visit.order() : null);
    }

    /** 必须在事务外调用。 */
    Visit visit(String user, String number) {
        access.consumer(user);
        var owned = db.read(() -> orders.selectOwned(user, number));
        if (owned != null) return new Visit(owned, true);
        var admitted = passes.admitted(user, number);
        return admitted != null ? new Visit(admitted, speaksFor(user, admitted))
                : new Visit(claimed(user, number), true);
    }

    /** 扫码进来的：没认领的散客单，扫码的就当作顾客；会员的、别人认领了的，只是帮忙付。 */
    private boolean speaksFor(String user, BtyWorkOrder order) {
        String entity = order.getEntityNo(), store = order.getStoreNo();
        var context = db.read(() -> orders.selectContext(entity, store, order.getWorkOrderNo()));
        return context != null && "GUEST".equals(context.getIdentityKind())
                && guests.claimedBy(entity, store, context.getIdentityRef()).map(user::equals).orElse(true);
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

package ai.neargo.shop.beauty.policy;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Checks real current actor namespaces and live store grants; a stored actor name is never an authority. */
public final class AppointmentAccess {
    private final ObjectProvider<MerchantOperatorAccessPort> access;
    private final CustomerOwnership ownership;
    public AppointmentAccess(ObjectProvider<MerchantOperatorAccessPort> access, CustomerOwnership ownership) {
        this.access = access; this.ownership = ownership;
    }
    /** 「我的预约」等按顾客归属筛选时用。 */
    public CustomerOwnership ownership() { return ownership; }
    public LoginUser current(String actor) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("appointment actor checks require no caller transaction");
        }
        var user = SecurityUtils.requireUser();
        if (!BeautyTenant.NO.equals(user.tenantNo()) || !user.userNo().equals(actor)) { denied(); }
        return user;
    }
    public void consumer(String userNo) {
        var user = current(userNo);
        if (!"CONSUMER".equals(user.realm().name()) || !"USR".equals(user.subjectKind().name())) { denied(); }
    }
    public void merchant(String entity, String store, String actor, boolean write) {
        var user = current(actor);
        if (!"MERCHANT".equals(user.realm().name())
                || !("MCH".equals(user.subjectKind().name()) || "USR".equals(user.subjectKind().name()))) { denied(); }
        if (!allowed(user, entity, store, BizPerms.BOOKING_MANAGE)
                && (write || !allowed(user, entity, store, BizPerms.BOOKING_VIEW))) { denied(); }
    }
    /** 能不能管本店的预约（{@link BizPerms#BOOKING_MANAGE}）；要按结果选另一条权限时用，只核权限的用 {@link #merchant}。 */
    public boolean canManage(String entity, String store, String actor) {
        return allowed(current(actor), entity, store, BizPerms.BOOKING_MANAGE);
    }
    /** 有没有本店的某条权限；只核、不拒绝。 */
    public boolean can(String entity, String store, String actor, String permission) {
        return allowed(current(actor), entity, store, permission);
    }

    /** 能不能看本店订单与金额（{@link BizPerms#ORDER_VIEW}）；看不了的只是不给金额。 */
    public boolean canViewOrders(String entity, String store, String actor) {
        return allowed(current(actor), entity, store, BizPerms.ORDER_VIEW);
    }
    /** 顾客用别人的单号与不存在的一样，不让人试出单号存不存在。 */
    public void root(BtyAppointment root, boolean write) {
        if (root == null) { throw BizException.of(ErrorCode.NOT_FOUND); }
        var user = SecurityUtils.requireUser();
        if ("CONSUMER".equals(user.realm().name())) {
            consumer(user.userNo());
            if (!ownership.owns(root, user.userNo())) { throw BizException.of(ErrorCode.NOT_FOUND); }
        } else {
            merchant(root.getEntityNo(), root.getStoreNo(), user.userNo(), write);
        }
    }
    /** 当前操作人（写进修订行与引擎占用的 actor 字段）。 */
    public record Actor(String operatorNo, String realm, String subjectKind) {
    }
    public Actor actor() {
        var user = SecurityUtils.requireUser();
        return new Actor(user.userNo(), user.realm().name(), user.subjectKind().name());
    }
    private boolean allowed(LoginUser user, String entity, String store, String permission) {
        return access.getObject().allowed(new MerchantOperatorAccessPort.Query(user.tenantNo(), entity, store,
                user.userNo(), user.realm().name(), user.subjectKind().name(), permission));
    }
    private void denied() { throw BizException.of(ErrorCode.FORBIDDEN); }
}

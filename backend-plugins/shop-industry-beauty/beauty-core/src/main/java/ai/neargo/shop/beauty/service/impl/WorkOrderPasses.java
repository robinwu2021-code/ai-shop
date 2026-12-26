package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.PublishStorePolicyVersionReq.Policy;
import ai.neargo.shop.beauty.dto.RedeemedWorkOrderVO;
import ai.neargo.shop.beauty.dto.WorkOrderPassVO;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.entity.BtyWorkOrderPass;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.policy.GuestCredentialCrypto;
import ai.neargo.shop.beauty.service.WorkOrderPassService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.UtcTime;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/** 服务单码的唯一读写处；库里只有摘要。 */
public final class WorkOrderPasses implements WorkOrderPassService {
    /** 出码后多久没扫就作废。 */
    private static final Duration SCAN_WITHIN = Duration.ofMinutes(5);
    /** 扫码后最多能看多久。 */
    private static final Duration ACCESS = Duration.ofHours(24);

    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final BeautyMappers.WorkOrderMapper orders;
    private final BeautyMappers.WorkOrderPassMapper passes;
    private final StoreCapabilities capabilities;
    private final DisplayNames names;
    private final StorePrices market;
    private final Clock clock;

    public WorkOrderPasses(AppointmentPersistence db, AppointmentAccess access, BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.WorkOrderPassMapper passes, StoreCapabilities capabilities, DisplayNames names,
            StorePrices market, Clock clock) {
        this.db = db;
        this.access = access;
        this.orders = orders;
        this.passes = passes;
        this.capabilities = capabilities;
        this.names = names;
        this.market = market;
        this.clock = clock;
    }

    @Override
    public WorkOrderPassVO issue(String entity, String store, String actor, String workOrder) {
        access.merchant(entity, store, actor, true);
        // 自己付、确认加项都要扫码进来，开了一个就能出
        if (!capabilities.enabled(entity, store, Policy.CUSTOMER_PAY)
                && !capabilities.enabled(entity, store, Policy.ITEM_CONFIRM)) {
            throw BeautyReasons.conflict(BeautyReasons.CUSTOMER_PAY_OFF);
        }
        String code = GuestCredentialCrypto.token();
        return db.industryTx(() -> {
            // 锁住服务单：两个人同时出码，也只留最后一张
            var order = found(orders.selectScopedForUpdate(entity, store, workOrder));
            if (!order.billable()) throw BizException.of(ErrorCode.CONFLICT);
            var now = UtcTime.nowTruncatedToMillis(clock);
            passes.update(null, live(order, now).isNull(BtyWorkOrderPass::getRedeemedBy));
            var pass = new BtyWorkOrderPass();
            pass.setTenantNo(BeautyTenant.NO);
            pass.setEntityNo(entity);
            pass.setStoreNo(store);
            pass.setPassNo(BizKey.next("BTWP"));
            pass.setWorkOrderNo(workOrder);
            pass.setCodeHash(GuestCredentialCrypto.hash(code));
            pass.setIssuedBy(actor);
            pass.setIssuedAt(now);
            pass.setExpiresAt(now.plus(SCAN_WITHIN));
            passes.insert(pass);
            record(BeautyAudit.Action.WORK_ORDER_PASS_ISSUE, order);
            return new WorkOrderPassVO(workOrder, code, pass.getExpiresAt().atOffset(ZoneOffset.UTC));
        });
    }

    @Override
    public void revoke(String entity, String store, String actor, String workOrder) {
        access.merchant(entity, store, actor, true);
        db.industryTx(() -> {
            var order = found(orders.selectScopedForUpdate(entity, store, workOrder));
            if (passes.update(null, live(order, UtcTime.nowTruncatedToMillis(clock))) > 0) {
                record(BeautyAudit.Action.WORK_ORDER_PASS_REVOKE, order);
            }
            return null;
        });
    }

    @Override
    public RedeemedWorkOrderVO redeem(String user, String code) {
        access.consumer(user);
        // 事务里只兑换；门店资料要问平台，提交后再查，查不到不影响已经兑换的
        record Admission(BtyWorkOrder order, LocalDateTime until) { }
        var admission = db.industryTx(() -> {
            var pass = found(passes.lock(GuestCredentialCrypto.hash(code)));
            var now = UtcTime.nowTruncatedToMillis(clock);
            if (pass.getRedeemedBy() == null && pass.getExpiresAt().isAfter(now)) {
                pass.setRedeemedBy(user);
                pass.setRedeemedAt(now);
                pass.setAccessUntil(now.plus(ACCESS));
                if (order(pass, user, now) != null) passes.updateById(pass);
            }
            return new Admission(found(order(pass, user, now)), pass.getAccessUntil());
        });
        var order = admission.order();
        return new RedeemedWorkOrderVO(order.getWorkOrderNo(), admission.until().atOffset(ZoneOffset.UTC),
                names.storeName(order.getStoreNo()),
                DisplayNames.quietly("门店时区", null, () -> market.timeZone(order.getEntityNo())));
    }

    /** 这个账号扫过码、现在还能看的那张服务单；不能看为空。 */
    BtyWorkOrder admitted(String user, String workOrder) {
        var now = UtcTime.nowTruncatedToMillis(clock);
        return db.read(() -> passes.selectList(Wrappers.<BtyWorkOrderPass>lambdaQuery()
                        .eq(BtyWorkOrderPass::getTenantNo, BeautyTenant.NO)
                        .eq(BtyWorkOrderPass::getWorkOrderNo, workOrder)
                        .eq(BtyWorkOrderPass::getRedeemedBy, user)
                        .orderByDesc(BtyWorkOrderPass::getId)).stream()
                .map(pass -> order(pass, user, now)).filter(order -> order != null).findFirst().orElse(null));
    }

    /** 码还在这个账号手上有效、服务单还没关：回那张服务单，否则为空。 */
    private BtyWorkOrder order(BtyWorkOrderPass pass, String user, LocalDateTime now) {
        if (pass.getRevokedAt() != null || !user.equals(pass.getRedeemedBy())
                || !pass.getAccessUntil().isAfter(now)) {
            return null;
        }
        var order = orders.selectScoped(pass.getEntityNo(), pass.getStoreNo(), pass.getWorkOrderNo());
        return order != null && order.billable() ? order : null;
    }

    /** 收回这张服务单还没收回的码。 */
    private static LambdaUpdateWrapper<BtyWorkOrderPass> live(BtyWorkOrder order, LocalDateTime now) {
        return Wrappers.<BtyWorkOrderPass>lambdaUpdate().set(BtyWorkOrderPass::getRevokedAt, now)
                .eq(BtyWorkOrderPass::getTenantNo, BeautyTenant.NO)
                .eq(BtyWorkOrderPass::getEntityNo, order.getEntityNo())
                .eq(BtyWorkOrderPass::getStoreNo, order.getStoreNo())
                .eq(BtyWorkOrderPass::getWorkOrderNo, order.getWorkOrderNo())
                .isNull(BtyWorkOrderPass::getRevokedAt);
    }

    private void record(BeautyAudit.Action action, BtyWorkOrder order) {
        db.audit.record(action, order.getEntityNo(), order.getStoreNo(), order.getWorkOrderNo(), null,
                BeautyAudit.facts("workOrderNo", order.getWorkOrderNo(), "appointmentNo", order.getAppointmentNo()));
    }

    private static <T> T found(T row) {
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return row;
    }
}

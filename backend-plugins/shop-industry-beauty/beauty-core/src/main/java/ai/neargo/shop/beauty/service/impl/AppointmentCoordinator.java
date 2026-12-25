package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.beauty.dto.AppointmentPlanItemVO;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
import ai.neargo.shop.beauty.entity.BtyAppointmentItem;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.policy.ReceptionAccess;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.AfterCommit;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.observability.MdcTasks;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * 预约变更落地（TDD-美业预约收口行业库 §2.2）：在调用者已开的行业事务里、预约单已锁、修订已认领之后，
 * 直接调本地资源预约引擎，再按结果落定修订与预约单。没有跨方命令、回执与恢复补做。
 */
public final class AppointmentCoordinator {
    private static final Logger LOG = LoggerFactory.getLogger(AppointmentCoordinator.class);
    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final ReceptionAccess receptionAccess;
    private final BeautyNotices notices;

    public AppointmentCoordinator(AppointmentPersistence db, AppointmentAccess access,
            ReceptionAccess receptionAccess, BeautyNotices notices) {
        this.db = db;
        this.access = access;
        this.receptionAccess = receptionAccess;
        this.notices = notices;
    }

    /** 读一次变更的结果（重放、恢复入口）：核对调用者对这张预约的权限。变更已在受理时落定，这里不再推进。 */
    public AppointmentChange advance(String operationNo) {
        var op = db.operation(operationNo);
        var root = db.root(op.appointmentNo());
        access.root(root, true);
        if ("RECEPTION_CHANGE".equals(op.action())) {
            receptionAccess.customer(root.getEntityNo(), root.getStoreNo(), access.actor().operatorNo());
        }
        return op;
    }

    /**
     * 在调用者的行业事务里落地一次变更：{@code root} 已锁，{@code revision} 是已认领、仍为草稿的那一版。
     * 资源被拒时修订落定为资源拒绝、引擎一行未写，事务照常提交（拒绝本身就是结果）。
     */
    AppointmentChange apply(BtyAppointment root, BtyAppointmentArrangement revision, String actorNo) {
        var scope = AppointmentPersistence.scope(root);
        var source = AppointmentPersistence.source(root);
        String action = revision.getAction();
        String plan = revision.getFrozenPlan();
        BeautyBooking.Outcome outcome = switch (action) {
            case "CREATE" -> create(scope, source, plan);
            case "CHANGE", "RECEPTION_CHANGE" -> db.booking.replace(scope, source, currentTarget(root),
                    BizKey.next("BTH"), plan);
            case "CANCEL", "NO_SHOW" -> db.booking.release(scope, source, currentTarget(root), action);
            default -> throw BizException.of(ErrorCode.CONFLICT);
        };
        var now = AppointmentPersistence.now();
        if (!outcome.succeeded()) {
            AppointmentPersistence.require(db.arrangements.settle(root.getEntityNo(), root.getStoreNo(),
                    revision.getChangeNo(), BtyAppointmentArrangement.REJECTED, outcome.rejection(), null, actorNo,
                    now) == 1);
            if ("CREATE".equals(action)) {
                root.setStatus(BtyAppointment.CANCELLED);
                AppointmentPersistence.require(db.roots.updateById(root) == 1);
            }
        } else {
            Long replacedRevision = root.getCurrentRevision();
            boolean release = "CANCEL".equals(action) || "NO_SHOW".equals(action);
            String holdNo = release ? root.getHoldNo() : outcome.hold().holdNo();
            AppointmentPersistence.require(db.arrangements.settle(root.getEntityNo(), root.getStoreNo(),
                    revision.getChangeNo(), BtyAppointmentArrangement.CONFIRMED, null, holdNo, actorNo, now) == 1);
            db.arrangements.supersedeBefore(root.getEntityNo(), root.getStoreNo(), root.getAppointmentNo(),
                    revision.getArrangementRevision(), actorNo, now);
            root.setCurrentRevision(revision.getArrangementRevision());
            var replaced = release ? List.<BtyAppointmentItem>of() : confirmedItems(root);
            db.items.cancelConfirmed(root.getEntityNo(), root.getAppointmentNo());
            if (release) {
                root.setStatus("NO_SHOW".equals(action) ? BtyAppointment.NO_SHOW : BtyAppointment.CANCELLED);
            } else {
                root.setStatus("RECEPTION_CHANGE".equals(action) ? BtyAppointment.ARRIVED : BtyAppointment.CONFIRMED);
                root.setHoldNo(holdNo);
                arrange(root, revision, replaced);
            }
            AppointmentPersistence.require(db.roots.updateById(root) == 1);
            notices.appointmentChanged(root, revision, replacedRevision);
        }
        var result = AppointmentChange.of(db.arrangements.selectByChangeForUpdate(root.getEntityNo(),
                root.getStoreNo(), revision.getChangeNo()));
        String requestId = MDC.get(MdcTasks.REQUEST_ID);
        String appointmentState = root.getStatus();
        AfterCommit.run("beauty.appointment.operation_committed", () -> LOG.info(
                "beauty.appointment.operation_committed requestId={} operationNo={} appointmentNo={}"
                        + " operationState={} appointmentState={} rejectCode={}",
                requestId, result.operationNo(), result.appointmentNo(), result.state(), appointmentState,
                result.rejectCode()));
        return result;
    }

    /** 新约：预留后立即确认；确认被拒（同一事务里只会因时间越过开始）就放掉刚写的预留，整体按拒绝落定。 */
    private BeautyBooking.Outcome create(BeautyBooking.Scope scope, BeautyBooking.Source source, String plan) {
        var reserved = db.booking.reserve(scope, source, BizKey.next("BTH"), plan);
        if (!reserved.succeeded()) { return reserved; }
        var target = new BeautyBooking.Target(reserved.hold().holdNo(), reserved.hold().version());
        var confirmed = db.booking.confirm(scope, source, target, plan);
        if (!confirmed.succeeded()) {
            var released = db.booking.release(scope, source, target, "CONFIRM_REJECTED");
            AppointmentPersistence.require(released.succeeded());
        }
        return confirmed;
    }

    private BeautyBooking.Target currentTarget(BtyAppointment root) {
        var hold = hold(root);
        return new BeautyBooking.Target(hold.holdNo(), hold.version());
    }

    /** 这一版生效：明细按这一版的快照重写，预约单的时间、时区与适用规则跟着这一版。{@code replaced} 是被它取代的明细。 */
    private void arrange(BtyAppointment root, BtyAppointmentArrangement revision, List<BtyAppointmentItem> replaced) {
        var snapshot = db.json.readValue(revision.getSnapshot(), AppointmentMatching.Snapshot.class);
        // 新约、顾客自己改，按这一次说的算；店里改约只是安排，这一项没说、也没说全按这次的，就沿用顾客原来的指定
        boolean asSaid = "CREATE".equals(revision.getAction())
                || Realm.CONSUMER.name().equals(revision.getActorRealm())
                || Boolean.TRUE.equals(snapshot.designationStated());
        var earlier = new ArrayList<>(replaced);
        int index = 0;
        for (var item : snapshot.items()) {
            String otherwise = asSaid ? snapshot.requestedPersonnelNo() : takeRequested(earlier, item.skuNo());
            insertItem(root, item, index++, item.requestedPersonnelNo() == null ? otherwise
                    : item.requestedPersonnelNo());
        }
        // 人员安排就在这一版的快照里（snapshot.assignments），不另存安排行
        root.setStartAt(revision.getStartAt());
        root.setEndAt(revision.getEndAt());
        root.setTimezone(revision.getTimezone());
        root.setPolicyVersionNo(revision.getPolicyVersionNo());
    }

    private List<BtyAppointmentItem> confirmedItems(BtyAppointment root) {
        return db.items.selectList(Wrappers.<BtyAppointmentItem>lambdaQuery()
                .eq(BtyAppointmentItem::getTenantNo, root.getTenantNo())
                .eq(BtyAppointmentItem::getEntityNo, root.getEntityNo())
                .eq(BtyAppointmentItem::getAppointmentNo, root.getAppointmentNo())
                .eq(BtyAppointmentItem::getStatus, BtyAppointmentItem.CONFIRMED)
                .orderByAsc(BtyAppointmentItem::getSequenceNo));
    }

    /** 取走旧明细里第一个同项目的，回它的顾客指定；同一项目约了几份时按先后一一对应，新添的项目没有指定。 */
    private static String takeRequested(List<BtyAppointmentItem> earlier, String skuNo) {
        for (var each = earlier.iterator(); each.hasNext();) {
            var item = each.next();
            if (skuNo.equals(item.getSkuNo())) {
                each.remove();
                return item.getRequestedPersonnelNo();
            }
        }
        return null;
    }

    /** 预约的一项；{@code sequence} 是服务先后，{@code requestedPersonnelNo} 是顾客指定的技师，没指定为空。 */
    void insertItem(BtyAppointment root, AppointmentPlanItemVO item, int sequence, String requestedPersonnelNo) {
        var row = new BtyAppointmentItem();
        row.setEntityNo(root.getEntityNo());
        row.setAppointmentNo(root.getAppointmentNo());
        row.setAppointmentItemNo(item.appointmentItemNo());
        row.setSkuNo(item.skuNo());
        row.setDefinitionVersionNo(item.definitionVersionNo());
        row.setQty(BigDecimal.valueOf(item.qty()));
        row.setUom("COUNT");
        row.setSequenceNo(sequence);
        row.setRequestedPersonnelNo(requestedPersonnelNo);
        row.setExecutionSnapshot(db.json.writeValueAsString(item));
        db.items.insert(row);
    }

    /** 预约单当前的资源占用；预约单没有占用号或占用不存在时冲突。 */
    public BeautyBooking.Hold hold(BtyAppointment root) {
        AppointmentPersistence.require(root.getHoldNo() != null);
        return db.booking.hold(AppointmentPersistence.scope(root), root.getHoldNo())
                .orElseThrow(() -> BizException.of(ErrorCode.CONFLICT));
    }

    /** 改约试算时记回的那条已确认占用：只有已确认的预约可以改约。 */
    public BeautyBooking.Target replacement(BtyAppointment root) {
        access.root(root, true);
        AppointmentPersistence.require(BtyAppointment.CONFIRMED.equals(root.getStatus()));
        return currentHold(root).target();
    }

    /** 到店后改：已到店、还没开单。 */
    public BeautyBooking.Target replacementForReception(BtyAppointment root) {
        access.root(root, true);
        AppointmentPersistence.require(BtyAppointment.ARRIVED.equals(root.getStatus())
                && db.read(() -> db.roots.countWorkOrders(root.getEntityNo(), root.getStoreNo(),
                        root.getAppointmentNo())) == 0);
        return currentHold(root).target();
    }

    /** 当前生效那一版与它的占用：占用号必须与预约单、那一版一致，且仍是当前占用。 */
    public CurrentHold currentHold(BtyAppointment root) {
        access.root(root, true);
        var current = db.currentArrangement(root);
        AppointmentPersistence.require(current != null && root.getHoldNo() != null
                && root.getHoldNo().equals(current.getHoldNo()));
        var hold = hold(root);
        AppointmentPersistence.require(hold.current()
                && BeautyBooking.SOURCE_APPOINTMENT.equals(hold.sourceType())
                && root.getAppointmentNo().equals(hold.sourceNo()));
        return new CurrentHold(AppointmentPersistence.scope(root), hold, current.getArrangementRevision(),
                IdempotencyScope.requestHash(current.getPreviewNo(), current.getHoldNo(), current.getSnapshot()));
    }
}

package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.ServiceHistoryVO;
import ai.neargo.shop.beauty.entity.BtyServiceParticipation;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.Action;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.policy.ReceptionIdentity;
import ai.neargo.shop.beauty.service.ServiceHistoryService;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.spi.security.DelegatedIdentity;
import ai.neargo.shop.spi.member.GuestRegistrationPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import org.springframework.beans.factory.ObjectProvider;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

public final class ServiceHistoryServiceImpl implements ServiceHistoryService {
    private static final String USER = "USER";
    private static final String GUEST = "GUEST";
    /** 这些送审没有成单，不算付款。 */
    private static final List<String> VOID_TRADES = List.of(TradeState.REJECTED, TradeState.CANCELLED);

    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final ReceptionIdentity identities;
    private final ObjectProvider<GuestRegistrationPort> guests;
    private final BeautyMappers.WorkOrderMapper orders;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final BeautyMappers.ServiceParticipationMapper participations;
    private final BeautyMappers.ServiceSubmissionMapper submissions;
    private final StoreSaleCheckout checkout;

    public ServiceHistoryServiceImpl(AppointmentPersistence db, AppointmentAccess access,
            ReceptionIdentity identities, ObjectProvider<GuestRegistrationPort> guests,
            BeautyMappers.WorkOrderMapper orders, BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceParticipationMapper participations,
            BeautyMappers.ServiceSubmissionMapper submissions, StoreSaleCheckout checkout) {
        this.db = db;
        this.access = access;
        this.identities = identities;
        this.guests = guests;
        this.orders = orders;
        this.tasks = tasks;
        this.participations = participations;
        this.submissions = submissions;
        this.checkout = checkout;
    }

    @Override
    public PageData<ServiceHistoryVO> ofMember(String entity, String store, String actor, String memberNo, int page,
            int size) {
        String user = identities.customerMember(entity, store, memberNo);
        boolean money = access.canViewOrders(entity, store, actor);
        // 代客预约登记的是访客，结账时才选会员：按送审时冻结的会员号认回来
        var query = visible().eq(BtyWorkOrder::getEntityNo, entity).eq(BtyWorkOrder::getStoreNo, store)
                .and(any -> any
                        .nested(own -> own.eq(BtyWorkOrder::getIdentityKind, USER)
                                .eq(BtyWorkOrder::getIdentityRef, user))
                        .or().nested(claimed -> claimed.eq(BtyWorkOrder::getIdentityKind, GUEST)
                                .apply("identity_ref IN (SELECT r.guest_no FROM bty_guest_claim_receipt r"
                                        + " WHERE r.tenant_no={0} AND r.entity_no={1} AND r.store_no={2}"
                                        + " AND r.user_no={3} AND r.deleted=0)", BeautyTenant.NO, entity, store, user))
                        .or().apply("work_order_no IN (SELECT s.work_order_no FROM bty_service_submission s"
                                + " WHERE s.tenant_no={0} AND s.entity_no={1} AND s.store_no={2} AND s.action={3}"
                                + " AND s.store_order_no IS NOT NULL AND s.trade_state NOT IN ({4},{5})"
                                + " AND JSON_UNQUOTE(JSON_EXTRACT(s.frozen_command,'$.memberNo'))={6}"
                                + " AND s.deleted=0)", BeautyTenant.NO, entity, store, Action.STORE_SALE,
                                TradeState.REJECTED, TradeState.CANCELLED, memberNo));
        return page(query, page, size, money, true);
    }

    @Override
    public PageData<ServiceHistoryVO> mine(String user, int page, int size) {
        access.consumer(user);
        var current = SecurityUtils.requireUser();
        var claims = guests.getObject().currentClaims(new GuestRegistrationPort.ConsumerScope(current.tenantNo(),
                new DelegatedIdentity(current.tenantNo(), current.realm().name(), current.subjectKind().name(), user)));
        var query = visible().and(any -> {
            any.nested(own -> own.eq(BtyWorkOrder::getIdentityKind, USER).eq(BtyWorkOrder::getIdentityRef, user));
            claims.forEach(claim -> any.or().nested(guest -> guest.eq(BtyWorkOrder::getIdentityKind, GUEST)
                    .eq(BtyWorkOrder::getEntityNo, claim.entityNo()).eq(BtyWorkOrder::getStoreNo, claim.storeNo())
                    .eq(BtyWorkOrder::getIdentityRef, claim.guestNo())));
        });
        return page(query, page, size, true, false);
    }

    private static LambdaQueryWrapper<BtyWorkOrder> visible() {
        return Wrappers.<BtyWorkOrder>lambdaQuery().eq(BtyWorkOrder::getTenantNo, BeautyTenant.NO)
                .ne(BtyWorkOrder::getStatus, BtyWorkOrder.VOIDED)
                .orderByDesc(BtyWorkOrder::getCreatedAt, BtyWorkOrder::getId);
    }

    private PageData<ServiceHistoryVO> page(LambdaQueryWrapper<BtyWorkOrder> query, int page, int size, boolean money,
            boolean staff) {
        var found = db.read(() -> orders.selectPage(new Page<>(page, size), query));
        var rows = found.getRecords();
        if (rows.isEmpty()) return new PageData<>(List.of(), found.getTotal(), found.getCurrent(), found.getSize());
        var items = tasksOf(rows);
        var personnel = staff ? personnelOf(items) : Map.<String, List<String>>of();
        var byOrder = items.stream().collect(Collectors.groupingBy(BtyServiceTask::getWorkOrderNo));
        var trades = money ? tradesOf(rows) : List.<BtyServiceSubmission>of();
        var retail = checkout.retailOrders(trades);
        return new PageData<>(rows.stream().map(row -> new ServiceHistoryVO(row.getWorkOrderNo(),
                row.getAppointmentNo(), row.getStoreNo(), row.getStatus(), instant(row.getCreatedAt()),
                instant(row.getStartedAt()), instant(row.getFinishedAt()),
                byOrder.getOrDefault(row.getWorkOrderNo(), List.of()).stream().map(task -> item(task, staff
                        ? personnel.getOrDefault(task.getTaskNo(), List.of()) : null)).toList(),
                money ? trades.stream().filter(trade -> belongs(trade, row))
                        .map(trade -> order(trade, retail.get(trade.getStoreOrderNo()))).toList() : null)).toList(),
                found.getTotal(), found.getCurrent(), found.getSize());
    }

    private List<BtyServiceTask> tasksOf(List<BtyWorkOrder> rows) {
        return db.read(() -> tasks.selectList(Wrappers.<BtyServiceTask>lambdaQuery()
                .eq(BtyServiceTask::getTenantNo, BeautyTenant.NO)
                .in(BtyServiceTask::getEntityNo, entities(rows))
                .in(BtyServiceTask::getWorkOrderNo, rows.stream().map(BtyWorkOrder::getWorkOrderNo).toList())
                .ne(BtyServiceTask::getStatus, BtyServiceTask.VOIDED).orderByAsc(BtyServiceTask::getId)));
    }

    /** 任务号 → 实际做过的技师，按上手先后，不重复。 */
    private Map<String, List<String>> personnelOf(List<BtyServiceTask> items) {
        if (items.isEmpty()) return Map.of();
        return db.read(() -> participations.selectList(Wrappers.<BtyServiceParticipation>lambdaQuery()
                        .select(BtyServiceParticipation::getTaskNo, BtyServiceParticipation::getPersonnelNo)
                        .eq(BtyServiceParticipation::getTenantNo, BeautyTenant.NO)
                        .eq(BtyServiceParticipation::getEntityNo, items.getFirst().getEntityNo())
                        .eq(BtyServiceParticipation::getTargetType, BtyServiceParticipation.TARGET_TYPE)
                        .eq(BtyServiceParticipation::getAssignmentKind, BtyServiceParticipation.KIND)
                        .in(BtyServiceParticipation::getTaskNo, items.stream().map(BtyServiceTask::getTaskNo).toList())
                        .orderByAsc(BtyServiceParticipation::getId))).stream()
                .collect(Collectors.groupingBy(BtyServiceParticipation::getTaskNo, Collectors.mapping(
                        BtyServiceParticipation::getPersonnelNo, Collectors.collectingAndThen(Collectors.toList(),
                                list -> list.stream().distinct().toList()))));
    }

    /** 这一页服务单的付款：柜台送审挂在服务单上；预约时线上付的，开单后才挂上，没挂上的按预约号认。 */
    private List<BtyServiceSubmission> tradesOf(List<BtyWorkOrder> rows) {
        var appointments = rows.stream().map(BtyWorkOrder::getAppointmentNo).filter(Objects::nonNull).toList();
        return db.read(() -> submissions.selectList(Wrappers.<BtyServiceSubmission>lambdaQuery()
                .eq(BtyServiceSubmission::getTenantNo, BeautyTenant.NO)
                .in(BtyServiceSubmission::getEntityNo, entities(rows))
                .in(BtyServiceSubmission::getAction, Action.TRADE)
                .isNotNull(BtyServiceSubmission::getStoreOrderNo)
                .notIn(BtyServiceSubmission::getTradeState, VOID_TRADES)
                .and(any -> any.in(BtyServiceSubmission::getWorkOrderNo,
                                rows.stream().map(BtyWorkOrder::getWorkOrderNo).toList())
                        .or(!appointments.isEmpty(), prepaid -> prepaid
                                .in(BtyServiceSubmission::getAppointmentNo, appointments)))
                .orderByAsc(BtyServiceSubmission::getId)));
    }

    private static boolean belongs(BtyServiceSubmission trade, BtyWorkOrder row) {
        return trade.getWorkOrderNo() != null ? trade.getWorkOrderNo().equals(row.getWorkOrderNo())
                : trade.getAppointmentNo().equals(row.getAppointmentNo());
    }

    private static List<String> entities(List<BtyWorkOrder> rows) {
        return rows.stream().map(BtyWorkOrder::getEntityNo).distinct().toList();
    }

    private static ServiceHistoryVO.Item item(BtyServiceTask task, List<String> personnelNos) {
        return new ServiceHistoryVO.Item(task.getSkuNo(), task.getStatus(), task.getQty(), task.getDoneQty(),
                instant(task.getStartedAt()), instant(task.getFinishedAt()), personnelNos);
    }

    private static ServiceHistoryVO.Order order(BtyServiceSubmission trade, IndustryStoreOrderPort.View order) {
        return order == null
                ? new ServiceHistoryVO.Order(trade.getStoreOrderNo(), null, null, null, trade.getTradePaidAmount(), null)
                : new ServiceHistoryVO.Order(order.storeOrderNo(), order.status(), order.currency(),
                        order.totalMinor(), order.paidMinor(), order.refundedMinor());
    }

    private static Instant instant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }
}

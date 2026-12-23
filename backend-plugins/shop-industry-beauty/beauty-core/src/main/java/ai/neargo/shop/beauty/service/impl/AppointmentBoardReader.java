package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentVO;
import ai.neargo.shop.beauty.dto.AppointmentPlanItemVO;
import ai.neargo.shop.beauty.dto.AppointmentSummaryVO;
import ai.neargo.shop.beauty.dto.CustomerBriefVO;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.Action;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyTradeBinding;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.ReceptionIdentity.VerifiedIdentity;
import ai.neargo.shop.beauty.policy.ReceptionIdentity;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 商家预约清单一页的投影，详情的摘要也用它：安排、服务单、任务、绑定、送审各查一次，不随行数增加。付没付看美业记的交易进度，不逐单问零售，
 * 也不含金额。必须在事务外调用。
 */
public final class AppointmentBoardReader {
    /** 还等着服务或正在服务的；其余状态说付没付没有意义，或看服务单。 */
    private static final Set<String> EXPECTED = Set.of(BtyAppointment.CONFIRMED, BtyAppointment.ARRIVED);

    private final AppointmentPersistence db;
    private final BeautyMappers.WorkOrderMapper orders;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final BeautyMappers.TradeBindingMapper bindings;
    private final BeautyMappers.ServiceSubmissionMapper submissions;
    private final DisplayNames names;
    private final RedoAppointments redos;

    public AppointmentBoardReader(AppointmentPersistence db, BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks, BeautyMappers.TradeBindingMapper bindings,
            BeautyMappers.ServiceSubmissionMapper submissions, DisplayNames names,
            RedoAppointments redos) {
        this.db = db;
        this.orders = orders;
        this.tasks = tasks;
        this.bindings = bindings;
        this.submissions = submissions;
        this.names = names;
        this.redos = redos;
    }

    /** 从库里读出的一页，还没拼名字。 */
    private record Rows(Map<String, AppointmentMatching.Snapshot> arrangements, Map<String, BtyWorkOrder> orders,
            Map<String, List<BtyServiceTask>> tasks, Map<String, BtyTradeBinding> bindings,
            List<BtyServiceSubmission> trades, Map<String, String> redos, Map<String, String> requested) { }

    /** @param customers 看不看得了顾客资料 */
    List<AppointmentSummaryVO> summaries(String entity, String store, List<BtyAppointment> roots, boolean customers) {
        if (roots.isEmpty()) return List.of();
        var rows = db.read(() -> rows(entity, roots));
        var planned = rows.arrangements.values().stream().flatMap(plan -> plan.items().stream()).toList();
        var services = names.services(entity, store, planned.stream().map(AppointmentPlanItemVO::goodsNo).toList());
        var people = names.people(entity, store, Stream.concat(rows.arrangements.values().stream()
                .flatMap(plan -> plan.assignments().stream()).map(AppointmentAssignmentVO::personnelNo),
                rows.requested.values().stream()).toList());
        var who = customers ? names.customers(entity, store, roots.stream()
                .map(AppointmentBoardReader::identity).toList()) : Map.<VerifiedIdentity, CustomerBriefVO>of();
        return roots.stream().map(root -> {
            var order = rows.orders.get(root.getAppointmentNo());
            var work = order == null ? List.<BtyServiceTask>of()
                    : rows.tasks.getOrDefault(order.getWorkOrderNo(), List.of());
            return new AppointmentSummaryVO(root.getAppointmentNo(), root.getStoreNo(), root.getVersion(),
                    root.getStatus(), root.getStartAt().atOffset(ZoneOffset.UTC),
                    root.getEndAt().atOffset(ZoneOffset.UTC), revision(root), who.get(identity(root)),
                    items(rows.arrangements.get(root.getAppointmentNo()), work, services, people,
                            rows.requested),
                    order == null ? null : order.getWorkOrderNo(), order == null ? null : order.getStatus(),
                    order == null ? prepaid(root, rows) : settled(order, work, rows),
                    customerState(root, customers), online(root, rows.trades),
                    rows.redos.get(root.getAppointmentNo()));
        }).toList();
    }

    private Rows rows(String entity, List<BtyAppointment> roots) {
        var numbers = roots.stream().map(BtyAppointment::getAppointmentNo).toList();
        var current = roots.stream().filter(root -> revision(root) != null)
                .collect(Collectors.toMap(BtyAppointment::getAppointmentNo, BtyAppointment::getCurrentRevision));
        var arrangements = current.isEmpty() ? Map.<String, AppointmentMatching.Snapshot>of()
                : db.arrangements.selectList(Wrappers.<BtyAppointmentArrangement>lambdaQuery()
                        .select(BtyAppointmentArrangement::getAppointmentNo,
                                BtyAppointmentArrangement::getArrangementRevision,
                                BtyAppointmentArrangement::getSnapshot)
                        .eq(BtyAppointmentArrangement::getTenantNo, BeautyTenant.NO)
                        .eq(BtyAppointmentArrangement::getEntityNo, entity)
                        .in(BtyAppointmentArrangement::getAppointmentNo, current.keySet())
                        .in(BtyAppointmentArrangement::getArrangementRevision, Set.copyOf(current.values()))).stream()
                .filter(row -> row.getArrangementRevision().equals(current.get(row.getAppointmentNo())))
                .collect(Collectors.toMap(BtyAppointmentArrangement::getAppointmentNo,
                        row -> db.json.readValue(row.getSnapshot(), AppointmentMatching.Snapshot.class)));
        var found = orders.selectList(Wrappers.<BtyWorkOrder>lambdaQuery()
                        .eq(BtyWorkOrder::getTenantNo, BeautyTenant.NO).eq(BtyWorkOrder::getEntityNo, entity)
                        .in(BtyWorkOrder::getAppointmentNo, numbers)
                        .ne(BtyWorkOrder::getStatus, BtyWorkOrder.VOIDED)).stream()
                .collect(Collectors.toMap(BtyWorkOrder::getAppointmentNo, Function.identity(), (one, other) -> other));
        var orderNos = found.values().stream().map(BtyWorkOrder::getWorkOrderNo).toList();
        var work = orderNos.isEmpty() ? List.<BtyServiceTask>of()
                : tasks.selectList(Wrappers.<BtyServiceTask>lambdaQuery()
                        .eq(BtyServiceTask::getTenantNo, BeautyTenant.NO).eq(BtyServiceTask::getEntityNo, entity)
                        .in(BtyServiceTask::getWorkOrderNo, orderNos));
        var revisions = work.stream().collect(Collectors.toMap(BtyServiceTask::getTaskNo,
                BtyServiceTask::getBindingRevision));
        var bound = work.isEmpty() ? List.<BtyTradeBinding>of()
                : bindings.selectList(Wrappers.<BtyTradeBinding>lambdaQuery()
                        .eq(BtyTradeBinding::getTenantNo, BeautyTenant.NO).eq(BtyTradeBinding::getEntityNo, entity)
                        .in(BtyTradeBinding::getTaskNo, revisions.keySet()));
        var trades = submissions.selectList(Wrappers.<BtyServiceSubmission>lambdaQuery()
                .eq(BtyServiceSubmission::getTenantNo, BeautyTenant.NO).eq(BtyServiceSubmission::getEntityNo, entity)
                .in(BtyServiceSubmission::getAction, Action.TRADE)
                .and(any -> any.in(BtyServiceSubmission::getAppointmentNo, numbers)
                        .or(!orderNos.isEmpty(), sold -> sold.in(BtyServiceSubmission::getWorkOrderNo, orderNos)))
                .orderByAsc(BtyServiceSubmission::getId));
        return new Rows(arrangements, found,
                work.stream().collect(Collectors.groupingBy(BtyServiceTask::getWorkOrderNo)),
                bound.stream().filter(row -> row.getBindingRevision().equals(revisions.get(row.getTaskNo())))
                        .collect(Collectors.toMap(BtyTradeBinding::getTaskNo, Function.identity(),
                                (one, other) -> other)), trades, redos.aftersales(entity, numbers),
                db.requestedPersonnel(entity, numbers));
    }

    /** 没排定过的预约修订号是 0，对外给空。 */
    private static Long revision(BtyAppointment root) {
        return root.getCurrentRevision() == null || root.getCurrentRevision() == 0 ? null : root.getCurrentRevision();
    }

    private static VerifiedIdentity identity(BtyAppointment root) {
        return root.getCustomerRef() != null ? new VerifiedIdentity("USER", root.getCustomerRef())
                : new VerifiedIdentity("GUEST", root.getGuestRef());
    }

    private static List<AppointmentSummaryVO.Item> items(AppointmentMatching.Snapshot plan, List<BtyServiceTask> work,
            Map<String, String> services, Map<String, String> people, Map<String, String> requested) {
        if (plan == null) return List.of();
        var voided = work.stream().filter(task -> BtyServiceTask.VOIDED.equals(task.getStatus()))
                .map(BtyServiceTask::getAppointmentItemNo).collect(Collectors.toSet());
        return plan.items().stream().filter(item -> !voided.contains(item.appointmentItemNo()))
                .map(item -> new AppointmentSummaryVO.Item(item.appointmentItemNo(), item.skuNo(), item.goodsNo(),
                        services.get(item.goodsNo()), plan.assignments().stream()
                                .filter(each -> item.appointmentItemNo().equals(each.appointmentItemNo()))
                                .map(AppointmentAssignmentVO::personnelNo).filter(Objects::nonNull).distinct()
                                .map(no -> staff(no, people)).toList(),
                        item.serviceStartAt(), item.serviceEndAt(),
                        staff(requested.get(item.appointmentItemNo()), people))).toList();
    }

    private static AppointmentSummaryVO.Staff staff(String personnelNo, Map<String, String> people) {
        return personnelNo == null ? null : new AppointmentSummaryVO.Staff(personnelNo, people.get(personnelNo));
    }

    private static String customerState(BtyAppointment root, boolean customers) {
        if (root.getCustomerRef() == null && ReceptionIdentity.anonymous(root.getGuestRef())) {
            return AppointmentSummaryVO.UNREGISTERED;
        }
        return customers ? AppointmentSummaryVO.REGISTERED : AppointmentSummaryVO.NO_PERMISSION;
    }

    /** 顾客线上付的最近一张。 */
    private static String online(BtyAppointment root, List<BtyServiceSubmission> trades) {
        return trades.stream().filter(row -> Action.APPOINTMENT_PREPAY.equals(row.getAction())
                        && root.getAppointmentNo().equals(row.getAppointmentNo()))
                .reduce((earlier, later) -> later).map(BtyServiceSubmission::getTradeState).orElse(null);
    }

    /** 还没开单：看顾客线上付的那一张，没有就是没付；免费补做的没有要收的，算付清。 */
    private static String prepaid(BtyAppointment root, Rows rows) {
        if (!EXPECTED.contains(root.getStatus())) return null;
        return rows.redos.containsKey(root.getAppointmentNo())
                || rows.trades.stream().anyMatch(row -> root.getAppointmentNo().equals(row.getAppointmentNo())
                && TradeState.PAID.equals(row.getTradeState())) ? AppointmentSummaryVO.PAID
                : AppointmentSummaryVO.UNPAID;
    }

    /** 开了单：每项服务看它绑着的那张，加上随单买的商品。没有要收的、或绑在旧准入上认不出的为空。 */
    private String settled(BtyWorkOrder order, List<BtyServiceTask> work, Rows rows) {
        var paid = new ArrayList<Boolean>();
        for (var task : work) {
            if (BtyServiceTask.VOIDED.equals(task.getStatus())) continue;
            if (RedoAppointments.free(rows.redos.get(order.getAppointmentNo()), task)) {
                paid.add(true);
                continue;
            }
            var binding = rows.bindings.get(task.getTaskNo());
            if (binding == null) {
                paid.add(false);
                continue;
            }
            var trade = rows.trades.stream().filter(row -> row.getSubmissionNo().equals(binding.getSubmissionNo()))
                    .findFirst().orElse(null);
            if (trade == null) return null;
            paid.add(TradeState.PAID.equals(trade.getTradeState()) || TradeState.REFUNDED.equals(trade.getTradeState()));
        }
        Collection<BtyServiceSubmission> own = rows.trades.stream()
                .filter(row -> order.getWorkOrderNo().equals(row.getWorkOrderNo())).toList();
        WorkOrderGoods.stated(db, order, own).forEach(goods -> paid.add(!goods.view().owed()));
        if (paid.isEmpty()) return null;
        return !paid.contains(false) ? AppointmentSummaryVO.PAID
                : paid.contains(true) ? AppointmentSummaryVO.PARTLY_PAID : AppointmentSummaryVO.UNPAID;
    }
}

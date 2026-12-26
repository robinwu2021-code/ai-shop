package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentVO;
import ai.neargo.shop.beauty.dto.AppointmentPlanItemVO;
import ai.neargo.shop.beauty.dto.AppointmentSummaryVO;
import ai.neargo.shop.beauty.dto.CustomerBriefVO;
import ai.neargo.shop.beauty.dto.MyBookingVO;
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
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 预约清单一页的投影，商家的与顾客自己的，详情也用它：安排、服务单、任务、绑定、送审各查一次，不随行数增加。付没付看美业记的交易进度，不逐单问零售，
 * 也不含金额。必须在事务外调用。
 */
public final class AppointmentBoardReader {
    /** 还等着服务或正在服务的；其余状态说付没付没有意义，或看服务单。 */
    private static final Set<String> EXPECTED = Set.of(BtyAppointment.CONFIRMED, BtyAppointment.ARRIVED);

    /** 有一张线上单、还能去付的。 */
    private static final Set<String> PAYABLE = Set.of(TradeState.PLACING, TradeState.UNKNOWN,
            TradeState.AWAITING_PAYMENT);

    private final AppointmentPersistence db;
    private final BeautyMappers.WorkOrderMapper orders;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final BeautyMappers.TradeBindingMapper bindings;
    private final BeautyMappers.ServiceSubmissionMapper submissions;
    private final DisplayNames names;
    private final RedoAppointments redos;
    private final ObjectProvider<StorePrices> prices;

    public AppointmentBoardReader(AppointmentPersistence db, BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks, BeautyMappers.TradeBindingMapper bindings,
            BeautyMappers.ServiceSubmissionMapper submissions, DisplayNames names,
            RedoAppointments redos, ObjectProvider<StorePrices> prices) {
        this.db = db;
        this.orders = orders;
        this.tasks = tasks;
        this.bindings = bindings;
        this.submissions = submissions;
        this.names = names;
        this.redos = redos;
        this.prices = prices;
    }

    /** 从库里读出的一页，还没拼名字。 */
    private record Rows(Map<String, AppointmentMatching.Snapshot> arrangements, Map<String, BtyWorkOrder> orders,
            Map<String, List<BtyServiceTask>> tasks, Map<String, BtyTradeBinding> bindings,
            List<BtyServiceSubmission> trades, Map<String, String> redos, Map<String, String> requested) {
        private List<BtyServiceTask> work(BtyWorkOrder order) {
            return order == null ? List.of() : tasks.getOrDefault(order.getWorkOrderNo(), List.of());
        }
    }

    /** @param customers 看不看得了顾客资料 */
    List<AppointmentSummaryVO> summaries(String entity, String store, List<BtyAppointment> roots, boolean customers) {
        if (roots.isEmpty()) return List.of();
        var rows = db.read(() -> rows(roots));
        var plans = rows.arrangements.values();
        var services = services(entity, store, plans);
        var people = people(entity, store, plans, rows.requested);
        var who = customers ? names.customers(entity, store, roots.stream()
                .map(AppointmentBoardReader::identity).toList()) : Map.<VerifiedIdentity, CustomerBriefVO>of();
        return roots.stream().map(root -> {
            var order = rows.orders.get(root.getAppointmentNo());
            var work = rows.work(order);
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

    /**
     * 顾客自己的一页，可以跨主体、跨门店：行业库整页一次查；项目名与技师称呼按店问，每多一家店多问一次。
     *
     * @param payable 顾客能自己线上付的门店：（主体，门店）
     * @return 预约号 → 这笔预约
     */
    Map<String, MyBookingVO> mine(List<BtyAppointment> roots, Set<List<String>> payable) {
        if (roots.isEmpty()) return Map.of();
        var rows = db.read(() -> rows(roots));
        var stores = names.stores(roots.stream().map(BtyAppointment::getStoreNo).toList());
        var currencies = roots.stream().map(BtyAppointment::getEntityNo).distinct().collect(HashMap<String, String>::new,
                (found, entity) -> found.put(entity, DisplayNames.quietly("币种", null,
                        () -> prices.getObject().currency(entity))), Map::putAll);
        var result = new HashMap<String, MyBookingVO>();
        roots.stream().collect(Collectors.groupingBy(root -> List.of(root.getEntityNo(), root.getStoreNo())))
                .forEach((scope, own) -> {
                    var plans = own.stream().map(root -> rows.arrangements.get(root.getAppointmentNo()))
                            .filter(Objects::nonNull).toList();
                    var services = services(scope.getFirst(), scope.getLast(), plans);
                    var people = people(scope.getFirst(), scope.getLast(), plans, requested(plans, rows.requested));
                    for (var root : own) {
                        result.put(root.getAppointmentNo(), mine(root, rows, stores.get(root.getStoreNo()),
                                currencies.get(root.getEntityNo()), services, people, payable.contains(scope)));
                    }
                });
        return result;
    }

    private MyBookingVO mine(BtyAppointment root, Rows rows, StoreDirectoryPort.StoreCard store, String currency,
            Map<String, String> services, Map<String, String> people, boolean online) {
        var plan = rows.arrangements.get(root.getAppointmentNo());
        var order = rows.orders.get(root.getAppointmentNo());
        var work = rows.work(order);
        boolean confirmed = BtyAppointment.CONFIRMED.equals(root.getStatus()) && plan != null;
        String blocked = confirmed ? cancelBlocked(root, plan, rows) : null;
        return new MyBookingVO(root.getStoreNo(), store == null ? null : store.storeName(),
                store == null || store.address() == null || store.address().isBlank() ? null : store.address(),
                store == null ? null : store.publicPhone(), root.getStartAt().atOffset(ZoneOffset.UTC),
                root.getEndAt().atOffset(ZoneOffset.UTC), items(plan, work, services, people, rows.requested),
                plan == null ? null : price(plan, work, rows.redos.get(root.getAppointmentNo())), currency,
                root.getTimezone(),
                order == null ? prepaid(root, rows) : settled(order, work, rows),
                actions(root, confirmed, blocked, order, rows, online),
                confirmed && plan.cancelRule().allowCustomerCancel()
                        ? plan.cancelUntil(root.getStartAt()).atOffset(ZoneOffset.UTC) : null, blocked);
    }

    /** 各项价格合计；免费补做的那一项不算，到店后加的照算。 */
    private static long price(AppointmentMatching.Snapshot plan, List<BtyServiceTask> work, String aftersaleNo) {
        var tasks = work.stream().collect(Collectors.toMap(BtyServiceTask::getAppointmentItemNo, Function.identity(),
                (one, other) -> other));
        return plan.items().stream().filter(item -> {
            var task = tasks.get(item.appointmentItemNo());
            return task == null ? aftersaleNo == null : !BtyServiceTask.VOIDED.equals(task.getStatus())
                    && !RedoAppointments.free(aftersaleNo, task);
        }).mapToLong(AppointmentPlanItemVO::priceMinor).sum();
    }

    /** 顾客现在为什么不能自己取消，先后与真的去取消时相同；能取消为空。 */
    private static String cancelBlocked(BtyAppointment root, AppointmentMatching.Snapshot plan, Rows rows) {
        if (!plan.customerMayCancel(root.getStartAt(), AppointmentPersistence.now())) {
            return BeautyReasons.SELF_CANCEL_CLOSED;
        }
        return TradeState.PAID.equals(online(root, rows.trades)) ? BeautyReasons.APPOINTMENT_PAID_CONTACT_STORE : null;
    }

    /** 顾客现在能做的，条件与真正执行时相同。 */
    private static List<String> actions(BtyAppointment root, boolean confirmed, String cancelBlocked,
            BtyWorkOrder order, Rows rows, boolean online) {
        var actions = new ArrayList<String>();
        String trade = online(root, rows.trades);
        if (confirmed) actions.add(MyBookingVO.CHANGE);
        if (confirmed && cancelBlocked == null) actions.add(MyBookingVO.CANCEL);
        if (online && !rows.redos.containsKey(root.getAppointmentNo()) && EXPECTED.contains(root.getStatus())
                && (TradeState.ACTIVE.contains(trade == null ? "" : trade) ? PAYABLE.contains(trade)
                : confirmed && order == null)) {
            actions.add(MyBookingVO.PAY);
        }
        return List.copyOf(actions);
    }

    private Map<String, String> services(String entity, String store, Collection<AppointmentMatching.Snapshot> plans) {
        return names.services(entity, store, plans.stream().flatMap(plan -> plan.items().stream())
                .map(AppointmentPlanItemVO::goodsNo).toList());
    }

    private Map<String, String> people(String entity, String store, Collection<AppointmentMatching.Snapshot> plans,
            Map<String, String> requested) {
        return names.people(entity, store, Stream.concat(plans.stream().flatMap(plan -> plan.assignments().stream())
                .map(AppointmentAssignmentVO::personnelNo), requested.values().stream()).toList());
    }

    /** 这几版安排里的项目各自指定的人。 */
    private static Map<String, String> requested(Collection<AppointmentMatching.Snapshot> plans,
            Map<String, String> all) {
        return plans.stream().flatMap(plan -> plan.items().stream()).map(AppointmentPlanItemVO::appointmentItemNo)
                .filter(all::containsKey).collect(Collectors.toMap(Function.identity(), all::get, (one, same) -> one));
    }

    /** 这笔预约的服务单号；还没开单、作废了为空。 */
    String workOrderNo(BtyAppointment root) {
        var order = db.read(() -> opened(List.of(root.getEntityNo()), List.of(root.getAppointmentNo())))
                .get(root.getAppointmentNo());
        return order == null ? null : order.getWorkOrderNo();
    }

    /** 预约号 → 它的服务单，作废的不算；一笔预约最多一张。 */
    private Map<String, BtyWorkOrder> opened(List<String> entities, List<String> appointmentNos) {
        return orders.selectList(Wrappers.<BtyWorkOrder>lambdaQuery()
                        .eq(BtyWorkOrder::getTenantNo, BeautyTenant.NO).in(BtyWorkOrder::getEntityNo, entities)
                        .in(BtyWorkOrder::getAppointmentNo, appointmentNos)
                        .ne(BtyWorkOrder::getStatus, BtyWorkOrder.VOIDED)).stream()
                .collect(Collectors.toMap(BtyWorkOrder::getAppointmentNo, Function.identity(), (one, other) -> other));
    }

    /** 一页可以跨主体；单号全局唯一，主体只用来走索引、收窄范围。 */
    private Rows rows(List<BtyAppointment> roots) {
        var entities = roots.stream().map(BtyAppointment::getEntityNo).distinct().toList();
        var numbers = roots.stream().map(BtyAppointment::getAppointmentNo).toList();
        var current = roots.stream().filter(root -> revision(root) != null)
                .collect(Collectors.toMap(BtyAppointment::getAppointmentNo, BtyAppointment::getCurrentRevision));
        var arrangements = current.isEmpty() ? Map.<String, AppointmentMatching.Snapshot>of()
                : db.arrangements.selectList(Wrappers.<BtyAppointmentArrangement>lambdaQuery()
                        .select(BtyAppointmentArrangement::getAppointmentNo,
                                BtyAppointmentArrangement::getArrangementRevision,
                                BtyAppointmentArrangement::getSnapshot)
                        .eq(BtyAppointmentArrangement::getTenantNo, BeautyTenant.NO)
                        .in(BtyAppointmentArrangement::getEntityNo, entities)
                        .in(BtyAppointmentArrangement::getAppointmentNo, current.keySet())
                        .in(BtyAppointmentArrangement::getArrangementRevision, Set.copyOf(current.values()))).stream()
                .filter(row -> row.getArrangementRevision().equals(current.get(row.getAppointmentNo())))
                .collect(Collectors.toMap(BtyAppointmentArrangement::getAppointmentNo,
                        row -> db.json.readValue(row.getSnapshot(), AppointmentMatching.Snapshot.class)));
        var found = opened(entities, numbers);
        var orderNos = found.values().stream().map(BtyWorkOrder::getWorkOrderNo).toList();
        var work = orderNos.isEmpty() ? List.<BtyServiceTask>of()
                : tasks.selectList(Wrappers.<BtyServiceTask>lambdaQuery()
                        .eq(BtyServiceTask::getTenantNo, BeautyTenant.NO).in(BtyServiceTask::getEntityNo, entities)
                        .in(BtyServiceTask::getWorkOrderNo, orderNos));
        var revisions = work.stream().collect(Collectors.toMap(BtyServiceTask::getTaskNo,
                BtyServiceTask::getBindingRevision));
        var bound = work.isEmpty() ? List.<BtyTradeBinding>of()
                : bindings.selectList(Wrappers.<BtyTradeBinding>lambdaQuery()
                        .eq(BtyTradeBinding::getTenantNo, BeautyTenant.NO).in(BtyTradeBinding::getEntityNo, entities)
                        .in(BtyTradeBinding::getTaskNo, revisions.keySet()));
        var trades = submissions.selectList(Wrappers.<BtyServiceSubmission>lambdaQuery()
                .eq(BtyServiceSubmission::getTenantNo, BeautyTenant.NO).in(BtyServiceSubmission::getEntityNo, entities)
                .in(BtyServiceSubmission::getAction, Action.TRADE)
                .and(any -> any.in(BtyServiceSubmission::getAppointmentNo, numbers)
                        .or(!orderNos.isEmpty(), sold -> sold.in(BtyServiceSubmission::getWorkOrderNo, orderNos)))
                .orderByAsc(BtyServiceSubmission::getId));
        return new Rows(arrangements, found,
                work.stream().collect(Collectors.groupingBy(BtyServiceTask::getWorkOrderNo)),
                bound.stream().filter(row -> row.getBindingRevision().equals(revisions.get(row.getTaskNo())))
                        .collect(Collectors.toMap(BtyTradeBinding::getTaskNo, Function.identity(),
                                (one, other) -> other)), trades, redos.aftersales(entities, numbers),
                db.requestedPersonnel(entities, numbers));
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

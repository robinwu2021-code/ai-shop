package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.BusinessTraceVO;
import ai.neargo.shop.beauty.dto.CurrencyBillVO;
import ai.neargo.shop.beauty.dto.SourceBillVO;
import ai.neargo.shop.beauty.dto.SubmissionTaskVO;
import ai.neargo.shop.beauty.dto.UnusedLineVO;
import ai.neargo.shop.beauty.dto.WorkOrderBillVO;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.Action;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtySourceAllocationGuard;
import ai.neargo.shop.beauty.entity.BtyTradeBinding;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.ServiceSubmissionAccess;
import ai.neargo.shop.beauty.service.WorkOrderBillService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.UncheckedIOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Reads a local RR manifest, then one current owner response per source outside all local locks.
 */
public final class WorkOrderBillServiceImpl implements WorkOrderBillService {
    /** 零售门店订单来源还没付清（含还在建单）：账单不完整（TDD-美业结账改走零售门店订单 AC8）。 */
    static final String SOURCE_UNPAID = BeautyReasons.SOURCE_UNPAID;
    /** 有随单买的商品还没出账。 */
    static final String UNBILLED_GOODS = BeautyReasons.UNBILLED_GOODS;
    /** 来源的所有者读不到（零售不可用、查无此单）：金额未知，不当作零。 */
    static final String SOURCE_UNAVAILABLE = BeautyReasons.SOURCE_UNAVAILABLE;
    /** 零售门店订单来源的金额口径：钱的真相在零售那张门店订单。 */
    static final String RETAIL_STORE_ORDER = "RETAIL_STORE_ORDER";
    /** 零售读不到时按「暂不可用」显示、不打断整张账单的错误码；其余照常抛出。 */
    private static final Set<ErrorCode> RETAIL_UNAVAILABLE = Set.of(ErrorCode.NOT_FOUND,
            ErrorCode.CHECKOUT_DEPENDENCY_UNAVAILABLE, ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);

    private final AppointmentPersistence db;
    private final ServiceSubmissionAccess access;
    private final ServiceSubmissionQuery query;
    private final BeautyMappers.WorkOrderMapper orders;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final BeautyMappers.ServiceSubmissionMapper submissions;
    private final BeautyMappers.TradeBindingMapper bindings;
    private final TransactionTemplate reads;
    private final ObjectProvider<IndustryStoreOrderPort> storeOrders;
    private final BeautyMappers.SourceAllocationGuardMapper guards;
    private final StoreSaleCheckout storeSales;
    private final RedoAppointments redos;
    private final Clock clock;

    public WorkOrderBillServiceImpl(
            AppointmentPersistence db,
            ServiceSubmissionAccess access,
            ServiceSubmissionQuery query,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.TradeBindingMapper bindings,
            PlatformTransactionManager manager,
            Clock clock,
            ObjectProvider<IndustryStoreOrderPort> storeOrders,
            BeautyMappers.SourceAllocationGuardMapper guards,
            StoreSaleCheckout storeSales,
            RedoAppointments redos) {
        this.redos = redos;
        this.db = db;
        this.access = access;
        this.query = query;
        this.orders = orders;
        this.tasks = tasks;
        this.submissions = submissions;
        this.bindings = bindings;
        this.storeOrders = storeOrders;
        this.guards = guards;
        this.storeSales = storeSales;
        this.clock = clock;
        reads = new TransactionTemplate(manager);
        reads.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        reads.setReadOnly(true);
    }

    /** {@code guards}：清单里零售门店订单（{@link Action#TRADE}）各行的仲裁行，只用来算「已付未用」。 */
    record Manifest(
            ServiceSubmissionQuery.Root root,
            List<BtyServiceSubmission> submissions,
            List<BtyTradeBinding> bindings,
            List<BtySourceAllocationGuard> guards,
            String hash) {}

    @Override
    public WorkOrderBillVO getBill(String entity, String store, String actor, String workOrder) {
        access.authorize(entity, store, actor, false, false);
        for (int attempt = 0; ; attempt++) {
            var manifest = snapshot(entity, store, workOrder);

            // 被拒、已取消的送审是历史（任务已回到未结），不算来源
            var sources =
                    manifest.submissions().stream()
                            .filter(
                                    row ->
                                            !TradeState.REJECTED.equals(row.getTradeState())
                                                    && !TradeState.CANCELLED.equals(
                                                            row.getTradeState()))
                            .map(row -> storeSaleSource(entity, store, manifest, row))
                            .toList();
            boolean unchanged = manifest.hash().equals(snapshot(entity, store, workOrder).hash());
            if (!unchanged && attempt == 0) {
                continue;
            }
            var blockers = new ArrayList<String>();
            if (!unchanged) {
                blockers.add(BeautyReasons.LOCAL_SNAPSHOT_CHANGED);
            }
            // 免费补做的那一项没有要收的，不算漏结
            String redo = redos.aftersaleOf(manifest.root().order());
            var owed = manifest.root().tasks().stream().filter(task -> !RedoAppointments.free(redo, task)).toList();
            if (owed.stream()
                    .anyMatch(task -> TaskBindingState.unbound(task, manifest.bindings()))) {
                blockers.add(BeautyReasons.UNBOUND_TASKS);
            }
            if (!WorkOrderGoods.unbilled(WorkOrderGoods.stated(db, manifest.root().order(), manifest.submissions()))
                    .isEmpty()) {
                blockers.add(UNBILLED_GOODS);
            }
            if (sources.isEmpty() && (redo == null || !owed.isEmpty())) {
                blockers.add(BeautyReasons.NO_SOURCE);
            }
            // 绑在旧准入上的任务没有对应来源，金额未知：账单不完整
            boolean unknownBinding =
                    manifest.bindings().stream()
                            .anyMatch(
                                    binding ->
                                            !BtyTradeBinding.ADMISSION_STORE_SALE.equals(
                                                    binding.getAdmissionKind()));
            boolean complete =
                    unchanged
                            && blockers.isEmpty()
                            && !unknownBinding
                            && sources.stream().allMatch(SourceBillVO::complete);
            if (unknownBinding || sources.stream().anyMatch(source -> !source.complete())) {
                blockers.add(BeautyReasons.SOURCE_INCOMPLETE);
            }
            if (sources.stream()
                    .anyMatch(source -> source.blockingReasons().contains(SOURCE_UNPAID))) {
                blockers.add(SOURCE_UNPAID);
            }
            var totals = currencies(sources, unchanged && !unknownBinding && !blockers.contains(BeautyReasons.UNBOUND_TASKS)
                    && !blockers.contains(UNBILLED_GOODS));
            if (totals.stream().anyMatch(total -> !total.complete())) {
                complete = false;
                blockers.add(BeautyReasons.CURRENCY_AGGREGATE_INCOMPLETE);
            }
            return new WorkOrderBillVO(
                    workOrder,
                    manifest.root().order().getScopeRevision(),
                    manifest.hash(),
                    clock.instant(),
                    sources,
                    totals,
                    complete,
                    blockers);
        }
    }

    private Manifest snapshot(String entity, String store, String workOrder) {
        return db.read(
                () ->
                        reads.execute(
                                status -> {
                                    var root = query.root(entity, store, workOrder);
                                    long max = submissions.sourceMaximum(entity, store, workOrder);
                                    long cursor = 0;
                                    var rows = new ArrayList<BtyServiceSubmission>();
                                    while (cursor < max) {
                                        var page =
                                                submissions.selectWorkOrderPage(
                                                        entity, store, workOrder, cursor, max);
                                        if (page.isEmpty()) {
                                            break;
                                        }
                                        rows.addAll(page);
                                        cursor = page.getLast().getId();
                                    }
                                    var currentBindings =
                                            bindings.selectCurrentForWorkOrder(
                                                    entity, store, workOrder);
                                    var lineGuards = storeSaleGuards(entity, rows);
                                    String hash =
                                            IdempotencyScope.requestHash(
                                                    "BEAUTY_BILL_MANIFEST_V1",
                                                    workOrder,
                                                    root.order().getVersion().toString(),
                                                    root.order().getScopeRevision().toString(),
                                                    taskWatermark(root.tasks()),
                                                    db.json.writeValueAsString(
                                                            rows.stream()
                                                                    .map(
                                                                            row ->
                                                                                    List.of(
                                                                                            row
                                                                                                    .getSubmissionNo(),
                                                                                            row
                                                                                                    .getVersion(),
                                                                                            row
                                                                                                    .getPayloadHash()))
                                                                    .toList()),
                                                    db.json.writeValueAsString(currentBindings));
                                    return new Manifest(
                                            root,
                                            List.copyOf(rows),
                                            List.copyOf(currentBindings),
                                            List.copyOf(lineGuards),
                                            hash);
                                }));
    }

    /** 清单里零售门店订单的仲裁行（同一只读 RR 事务内）。 */
    private List<BtySourceAllocationGuard> storeSaleGuards(
            String entity, List<BtyServiceSubmission> rows) {
        var storeOrderNos =
                rows.stream()
                        .map(BtyServiceSubmission::getStoreOrderNo)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList();
        if (storeOrderNos.isEmpty()) {
            return List.of();
        }
        return guards.selectList(
                Wrappers.<BtySourceAllocationGuard>lambdaQuery()
                        .eq(BtySourceAllocationGuard::getTenantNo, BeautyTenant.NO)
                        .eq(BtySourceAllocationGuard::getEntityNo, entity)
                        .eq(
                                BtySourceAllocationGuard::getSourceKind,
                                BtyTradeBinding.SOURCE_STORE_ORDER)
                        .eq(
                                BtySourceAllocationGuard::getAdmissionKind,
                                BtyTradeBinding.ADMISSION_STORE_SALE)
                        .in(BtySourceAllocationGuard::getSourceNo, storeOrderNos));
    }

    private String taskWatermark(List<BtyServiceTask> rows) {
        return db.json.writeValueAsString(
                rows.stream()
                        .map(
                                task ->
                                        List.of(
                                                task.getTaskNo(),
                                                task.getVersion(),
                                                task.getBindingRevision()))
                        .toList());
    }

    /**
     * 零售门店订单来源（TDD-美业结账改走零售门店订单 S6、AC8、AC17）：只调零售 {@code get} 读那张单的现状；不刷新送审行、
     * GET 不写库。应收 = 订单总额，实收 = 零售已收；零售 {@code PAID} 才算完整（已全额退款的两边都清楚，也算完整）。
     * 已付时把仲裁行上没绑到任务的数量列为「已付未用」（{@code unusedLines}），由前台在零售那张单上退款。
     * 来源的任务是当前绑在这张送审上的；还在建单的送审没有绑定、也没有订单号，显示为未付。
     */
    SourceBillVO storeSaleSource(
            String entity, String store, Manifest manifest, BtyServiceSubmission row) {
        String storeOrderNo = row.getStoreOrderNo();
        var linked =
                manifest.bindings().stream()
                        .filter(binding -> row.getSubmissionNo().equals(binding.getSubmissionNo()))
                        .map(BtyTradeBinding::getTaskNo)
                        .distinct()
                        .toList();
        var projected =
                manifest.root().tasks().stream()
                        .filter(task -> linked.contains(task.getTaskNo()))
                        .map(task -> taskView(task, manifest.bindings()))
                        .toList();
        IndustryStoreOrderPort.View order = null;
        String unavailable = null;
        if (storeOrderNo != null) {
            try {
                var owner = storeOrders.getIfAvailable();
                if (owner == null) {
                    throw BizException.of(ErrorCode.CHECKOUT_DEPENDENCY_UNAVAILABLE);
                }
                order = owner.get(entity, store, storeOrderNo);
                AppointmentPersistence.require(
                        order != null && storeOrderNo.equals(order.storeOrderNo()));
            } catch (UncheckedIOException transport) {
                unavailable = SOURCE_UNAVAILABLE;
            } catch (BizException failed) {
                if (!RETAIL_UNAVAILABLE.contains(failed.errorCode())) {
                    throw failed;
                }
                unavailable = SOURCE_UNAVAILABLE;
            }
        }
        String status = order == null ? null : order.status();
        boolean paid = IndustryStoreOrderPort.View.PAID.equals(status);
        boolean refunded = IndustryStoreOrderPort.View.REFUNDED.equals(status);
        boolean complete = paid || refunded;
        List<String> reasons =
                unavailable != null
                        ? List.of(unavailable)
                        : complete ? List.of() : List.of(SOURCE_UNPAID);
        Long due = null, received = null, refundedMinor = null, net = null, outstanding = null;
        if (order != null) {
            due = order.totalMinor();
            // 零售的已收是收进来的合计，退款后不减；部分退款的金额端口不给，这里仍记 0。全额退款按订单总额记
            received = refunded ? order.totalMinor() : order.paidMinor();
            refundedMinor = refunded ? order.totalMinor() : order.refundedMinor();
            net = refunded ? 0L : order.paidMinor() - order.refundedMinor();
            outstanding = refunded ? 0L : Math.max(0L, order.totalMinor() - order.paidMinor());
        }
        return new SourceBillVO(
                row.getSubmissionNo(),
                storeOrderNo,
                storeOrderNo,
                order == null ? null : order.currency(),
                due,
                received,
                refundedMinor,
                net,
                outstanding,
                "WHOLE_SOURCE",
                projected,
                complete,
                reasons,
                BtyTradeBinding.ADMISSION_STORE_SALE,
                RETAIL_STORE_ORDER,
                SourceBillVO.KIND_STORE_SALE,
                storeOrderNo,
                status,
                order == null ? null : order.paidMinor(),
                row.getTradeState(),
                paid ? unused(manifest, storeOrderNo) : List.of(),
                order == null ? null : StoreSaleCheckout.discount(order),
                order == null ? null : order.paymentMethods());
    }

    /** 「已付未用」：这张单各行的仲裁行上，行数量多于当前已绑数量的部分（AC17）。 */
    private static List<UnusedLineVO> unused(Manifest manifest, String storeOrderNo) {
        return manifest.guards().stream()
                .filter(guard -> storeOrderNo.equals(guard.getSourceNo()))
                .filter(guard -> guard.getSourceQty().compareTo(guard.getAllocatedQty()) > 0)
                .sorted(Comparator.comparing(BtySourceAllocationGuard::getSourceLineRef))
                .map(
                        guard ->
                                new UnusedLineVO(
                                        guard.getSourceLineRef(),
                                        guard.getSourceQty().subtract(guard.getAllocatedQty())))
                .toList();
    }

    /** 按币别汇总：读到了订单就算金额已知（未付也有应收、待收）；读不到的来源让该币别不完整、各项为空，不当作零。 */
    private List<CurrencyBillVO> currencies(List<SourceBillVO> sources, boolean localComplete) {
        var groups = new TreeMap<String, List<SourceBillVO>>();
        for (var source : sources) {
            if (source.currency() != null) {
                groups.computeIfAbsent(source.currency(), ignored -> new ArrayList<>()).add(source);
            }
        }
        return groups.entrySet().stream()
                .map(entry -> currency(entry.getKey(), entry.getValue(), localComplete))
                .toList();
    }

    private static CurrencyBillVO currency(String code, List<SourceBillVO> sources, boolean localComplete) {
        if (localComplete && sources.stream().allMatch(source -> source.dueMinor() != null)) {
            try {
                long due = 0, received = 0, refunded = 0, net = 0, outstanding = 0;
                for (var source : sources) {
                    due = Math.addExact(due, source.dueMinor());
                    received = Math.addExact(received, source.receivedMinor());
                    refunded = Math.addExact(refunded, source.refundedMinor());
                    net = Math.addExact(net, source.netReceivedMinor());
                    outstanding = Math.addExact(outstanding, source.outstandingMinor());
                }
                return new CurrencyBillVO(code, due, received, refunded, net, outstanding, true, RETAIL_STORE_ORDER);
            } catch (ArithmeticException overflow) {
                // 溢出按不完整给出
            }
        }
        return new CurrencyBillVO(code, null, null, null, null, null, false, RETAIL_STORE_ORDER);
    }

    private SubmissionTaskVO taskView(BtyServiceTask task, List<BtyTradeBinding> bindings) {
        var binding =
                bindings.stream()
                        .filter(row -> row.getTaskNo().equals(task.getTaskNo()))
                        .findFirst()
                        .orElse(null);
        return new SubmissionTaskVO(
                task.getTaskNo(),
                task.getSkuNo(),
                task.getDefinitionVersionNo(),
                task.getQty(),
                task.getUom(),
                task.getVersion(),
                task.getBindingRevision(),
                binding == null ? null : binding.getSourceLineRef(),
                binding == null ? "UNBOUND" : "BOUND_OBSERVED");
    }

    @Override
    public BusinessTraceVO getTrace(String entity, String store, String actor, String businessNo) {
        access.authorize(entity, store, actor, false, false);
        String workOrder =
                db.read(
                        () -> {
                            var root = orders.selectScoped(entity, store, businessNo);
                            if (root != null) {
                                return root.getWorkOrderNo();
                            }
                            var submission =
                                    submissions.selectSubmission(entity, store, businessNo);
                            if (submission != null
                                    && submission.getWorkOrderNo() != null
                                    && Action.TRADE.contains(submission.getAction())) {
                                return submission.getWorkOrderNo();
                            }
                            // 门店订单号（N62：预约 → 工单 → 门店订单 → 收款）
                            var sale = submissions.selectByStoreOrder(entity, businessNo);
                            if (sale != null
                                    && store.equals(sale.getStoreNo())
                                    && sale.getWorkOrderNo() != null) {
                                return sale.getWorkOrderNo();
                            }
                            var task =
                                    tasks.selectOne(
                                            Wrappers.<BtyServiceTask>lambdaQuery()
                                                    .eq(BtyServiceTask::getTenantNo, BeautyTenant.NO)
                                                    .eq(BtyServiceTask::getEntityNo, entity)
                                                    .eq(BtyServiceTask::getTaskNo, businessNo));
                            if (task != null
                                    && orders.selectScoped(entity, store, task.getWorkOrderNo())
                                            != null) {
                                return task.getWorkOrderNo();
                            }
                            throw BizException.of(ErrorCode.NOT_FOUND);
                        });
        var bill = getBill(entity, store, actor, workOrder);
        var manifest = snapshot(entity, store, workOrder);
        boolean complete = bill.complete() && bill.localWatermark().equals(manifest.hash());
        // 与送审查询同一投影（只读零售）
        var views = manifest.submissions().stream().map(storeSales::view).toList();
        return new BusinessTraceVO(
                businessNo,
                workOrder,
                manifest.root().order().getAppointmentNo(),
                bill.scopeRevision(),
                views,
                bill,
                complete,
                complete ? List.of() : List.of("SOURCE_INCOMPLETE"));
    }
}

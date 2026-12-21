package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.BusinessTraceVO;
import ai.neargo.shop.beauty.dto.CurrencyBillVO;
import ai.neargo.shop.beauty.dto.ManualReceiptSummaryVO;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SourceBillVO;
import ai.neargo.shop.beauty.dto.SourceObservationVO;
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
import ai.neargo.shop.beauty.policy.ServiceSourceFacts;
import ai.neargo.shop.beauty.policy.ServiceSubmissionAccess;
import ai.neargo.shop.beauty.service.WorkOrderBillService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.trade.CheckoutPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Reads a local RR manifest, then one current owner response per source outside all local locks.
 */
public final class WorkOrderBillServiceImpl implements WorkOrderBillService {
    /** 零售门店订单来源还没付清（含还在建单）：账单不完整（TDD-美业结账改走零售门店订单 AC8）。 */
    static final String SOURCE_UNPAID = "SOURCE_UNPAID";
    /** 来源的所有者读不到（零售不可用、查无此单）：金额未知，不当作零。 */
    static final String SOURCE_UNAVAILABLE = "SOURCE_UNAVAILABLE";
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
    private final ObjectProvider<CheckoutPort> checkout;
    private final ServiceSourceObservation observations;
    private final TransactionTemplate reads;
    private ObjectProvider<ManualServiceAdmissionPort> manual;
    private ObjectProvider<IndustryStoreOrderPort> storeOrders;
    private BeautyMappers.SourceAllocationGuardMapper guards;
    private StoreSaleCheckout storeSales;
    private final Clock clock;

    public WorkOrderBillServiceImpl(
            AppointmentPersistence db,
            ServiceSubmissionAccess access,
            ServiceSubmissionQuery query,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.TradeBindingMapper bindings,
            ObjectProvider<CheckoutPort> checkout,
            ServiceSourceObservation observations,
            PlatformTransactionManager manager,
            Clock clock) {
        this.db = db;
        this.access = access;
        this.query = query;
        this.orders = orders;
        this.tasks = tasks;
        this.submissions = submissions;
        this.bindings = bindings;
        this.checkout = checkout;
        this.observations = observations;
        this.clock = clock;
        reads = new TransactionTemplate(manager);
        reads.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        reads.setReadOnly(true);
    }

    public WorkOrderBillServiceImpl(
            AppointmentPersistence db,
            ServiceSubmissionAccess access,
            ServiceSubmissionQuery query,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.TradeBindingMapper bindings,
            ObjectProvider<CheckoutPort> checkout,
            ServiceSourceObservation observations,
            PlatformTransactionManager manager,
            Clock clock,
            ObjectProvider<ManualServiceAdmissionPort> manual) {
        this(
                db,
                access,
                query,
                orders,
                tasks,
                submissions,
                bindings,
                checkout,
                observations,
                manager,
                clock);
        this.manual = manual;
    }

    /** 加零售门店订单来源（S6）：读零售 {@code get}、仲裁行（「已付未用」）、送审行投影（追踪）。 */
    public WorkOrderBillServiceImpl(
            AppointmentPersistence db,
            ServiceSubmissionAccess access,
            ServiceSubmissionQuery query,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.TradeBindingMapper bindings,
            ObjectProvider<CheckoutPort> checkout,
            ServiceSourceObservation observations,
            PlatformTransactionManager manager,
            Clock clock,
            ObjectProvider<ManualServiceAdmissionPort> manual,
            ObjectProvider<IndustryStoreOrderPort> storeOrders,
            BeautyMappers.SourceAllocationGuardMapper guards,
            StoreSaleCheckout storeSales) {
        this(
                db,
                access,
                query,
                orders,
                tasks,
                submissions,
                bindings,
                checkout,
                observations,
                manager,
                clock,
                manual);
        this.storeOrders = storeOrders;
        this.guards = guards;
        this.storeSales = storeSales;
    }

    /** {@code guards}：清单里零售门店订单（{@link Action#TRADE}）各行的仲裁行，只用来算「已付未用」。 */
    record Manifest(
            ServiceSubmissionQuery.Root root,
            List<BtyServiceSubmission> submissions,
            List<BtyTradeBinding> bindings,
            List<BtySourceAllocationGuard> guards,
            String hash) {}

    record ReadSource(SourceBillVO view, List<String> receiptKeys) {}

    @Override
    public WorkOrderBillVO getBill(String entity, String store, String actor, String workOrder) {
        access.authorize(entity, store, actor, false, false);
        for (int attempt = 0; ; attempt++) {
            var manifest = snapshot(entity, store, workOrder);

            var groups = new TreeMap<String, List<BtyServiceSubmission>>();
            var storeSaleRows = new ArrayList<BtyServiceSubmission>();
            for (var submission : manifest.submissions()) {
                if (Action.TRADE.contains(submission.getAction())) {
                    // 零售门店订单送审：一行一张单，不是旧冻结命令；被拒、已取消的是历史（任务已回到未结）
                    if (!TradeState.REJECTED.equals(submission.getTradeState())
                            && !TradeState.CANCELLED.equals(submission.getTradeState())) {
                        storeSaleRows.add(submission);
                    }
                    continue;
                }
                var command = command(submission);
                if (command.schemaVersion() == 2) {
                    var buyer = access.buyer(manifest.root().context(), null);
                    AppointmentPersistence.require(
                            command.buyerNo().equals(buyer.userNo())
                                    && Objects.equals(
                                            command.claimReceiptHash(), buyer.receiptHash())
                                    && Objects.equals(
                                            command.claimRevision(), buyer.claimRevision()));
                }
                groups.computeIfAbsent(command.operationNo(), ignored -> new ArrayList<>())
                        .add(submission);
            }
            var sourceReads =
                    new ArrayList<>(
                            groups.values().stream()
                                    .map(rows -> source(entity, store, actor, manifest, rows))
                                    .toList());
            storeSaleRows.forEach(row -> sourceReads.add(storeSaleSource(entity, store, manifest, row)));
            var sources = new ArrayList<>(sourceReads.stream().map(ReadSource::view).toList());
            var receipts = new HashMap<String, Integer>();
            for (int index = 0; index < sourceReads.size(); index++) {
                for (String receipt : sourceReads.get(index).receiptKeys()) {
                    Integer previous = receipts.putIfAbsent(receipt, index);
                    if (previous != null
                            && !Objects.equals(
                                    sources.get(previous).orderNo(),
                                    sources.get(index).orderNo())) {
                        sources.set(
                                previous,
                                unavailable(sources.get(previous), "SOURCE_RECEIPT_CROSS_ORDER"));
                        sources.set(
                                index,
                                unavailable(sources.get(index), "SOURCE_RECEIPT_CROSS_ORDER"));
                    }
                }
            }
            boolean unchanged = manifest.hash().equals(snapshot(entity, store, workOrder).hash());
            if (!unchanged && attempt == 0) {
                continue;
            }
            var blockers = new ArrayList<String>();
            if (!unchanged) {
                blockers.add("LOCAL_SNAPSHOT_CHANGED");
            }
            if (manifest.root().tasks().stream()
                    .anyMatch(task -> TaskBindingState.unbound(task, manifest.bindings()))) {
                blockers.add("UNBOUND_TASKS");
            }
            if (sources.isEmpty()) {
                blockers.add("NO_SOURCE");
            }
            boolean complete =
                    unchanged
                            && blockers.isEmpty()
                            && sources.stream().allMatch(SourceBillVO::complete);
            if (sources.stream().anyMatch(source -> !source.complete())) {
                blockers.add("SOURCE_INCOMPLETE");
            }
            if (sources.stream()
                    .anyMatch(source -> source.blockingReasons().contains(SOURCE_UNPAID))) {
                blockers.add(SOURCE_UNPAID);
            }
            var totals = currencies(sources, unchanged && !blockers.contains("UNBOUND_TASKS"));
            if (totals.stream().anyMatch(total -> !total.complete())) {
                complete = false;
                blockers.add("CURRENCY_AGGREGATE_INCOMPLETE");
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
                        .filter(row -> Action.TRADE.contains(row.getAction()))
                        .map(BtyServiceSubmission::getStoreOrderNo)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList();
        if (guards == null || storeOrderNos.isEmpty()) {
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

    private ReadSource source(
            String entity,
            String store,
            String actor,
            Manifest manifest,
            List<BtyServiceSubmission> rows) {
        // A failed historical V2 intent remains history after the same original gains a valid V3
        // intent.
        // Revalidate only the V3 owner party in the manual domain; never reinterpret old financial
        // hashes.
        var manualRows = rows.stream().filter(row -> command(row).schemaVersion() == 3).toList();
        var command = command(manualRows.isEmpty() ? rows.getFirst() : manualRows.getFirst());
        var linkedTasks =
                rows.stream()
                        .flatMap(row -> command(row).tasks().stream())
                        .map(ServiceSubmissionServiceImpl.FrozenTask::taskNo)
                        .distinct()
                        .toList();
        var projected =
                manifest.root().tasks().stream()
                        .filter(task -> linkedTasks.contains(task.getTaskNo()))
                        .map(task -> taskView(task, manifest.bindings()))
                        .toList();
        if (command.schemaVersion() == 3)
            return manualSource(entity, store, actor, manifest, manualRows, projected);
        var owner = checkout.getIfAvailable();
        String currency = null;
        var history = observations.history(entity, store, command.buyerNo(), command.operationNo());
        String order = history == null ? null : history.getOrderNo();
        String sub = history == null ? null : history.getSourceNo();
        SourceObservationVO projection = observations.unavailableHistory(history);
        try {
            if (owner == null) {
                projection =
                        observations.unavailableHistory(
                                observations.invalidateKnown(
                                        entity,
                                        store,
                                        command.buyerNo(),
                                        command.operationNo(),
                                        actor));
                return pending(
                        command.operationNo(),
                        order,
                        sub,
                        null,
                        projected,
                        projection,
                        "SOURCE_UNAVAILABLE");
            }
            var scope = new CheckoutPort.CheckoutScope(BeautyTenant.NO, entity, store, actor);
            var operation = new CheckoutPort.OperationRef("BEAUTY", command.operationNo());
            var quote = owner.readQuote(scope, operation);
            AppointmentPersistence.require(
                    quote != null
                            && operation.equals(quote.operation())
                            && entity.equals(quote.entityNo())
                            && store.equals(quote.storeNo())
                            && command.buyerNo().equals(quote.buyerNo())
                            && "STORE_VERIFY".equals(quote.fulfillment())
                            && "SERVICE_EXECUTION".equals(quote.fulfillmentAuthority()));
            currency =
                    quote.currency() != null && quote.currency().matches("[A-Z]{3}")
                            ? quote.currency()
                            : null;
            var result = owner.findOperation(scope, operation);
            AppointmentPersistence.require(result != null && operation.equals(result.operation()));
            if (!"CREATED".equals(result.phase())) {
                projection =
                        observations.unavailableHistory(
                                observations.invalidateKnown(
                                        entity,
                                        store,
                                        command.buyerNo(),
                                        command.operationNo(),
                                        actor));
                return pending(
                        command.operationNo(),
                        order,
                        sub,
                        currency,
                        projected,
                        projection,
                        history == null ? "AWAITING_CUSTOMER" : "SOURCE_UNKNOWN");
            }
            order = result.orderNo();
            sub = result.subOrderNo();
            for (var row : rows) {
                var selected = command(row);
                AppointmentPersistence.require(
                        !"EXISTING".equals(selected.sourceMode())
                                || selected.expectedSourceNo().equals(sub));
            }
            var observed =
                    observations.observe(
                            new ServiceSourceObservation.Canonical(
                                    entity,
                                    store,
                                    command.buyerNo(),
                                    command.operationNo(),
                                    order,
                                    sub),
                            actor);
            projection = projection(observed);
            var facts = observed.facts();
            var fence = observed.row();
            boolean current =
                    facts != null
                            && fence.getObservationEpoch() == observed.ticket()
                            && Objects.equals(fence.getVerifiedRevision(), facts.sourceRevision())
                            && Objects.equals(fence.getVerifiedHash(), facts.sourceHash())
                            && Objects.equals(fence.getSourceRevision(), facts.sourceRevision())
                            && Objects.equals(fence.getSourceHash(), facts.sourceHash());
            if (!current) {
                return pending(
                        command.operationNo(),
                        order,
                        sub,
                        currency,
                        projected,
                        projection,
                        "SOURCE_UNKNOWN");
            }
            var money = ServiceSourceFacts.money(facts);
            if (!money.complete() || !Objects.equals(currency, money.currency())) {
                return pending(
                        command.operationNo(),
                        order,
                        sub,
                        currency,
                        projected,
                        projection,
                        "SOURCE_MONEY_INVALID");
            }
            final String source = sub;
            var allocated = new TreeMap<String, BigDecimal>();
            for (var binding : manifest.bindings()) {
                if (source.equals(binding.getSourceNo())
                        && "STORE_ORDER".equals(binding.getSourceKind())) {
                    allocated.merge(binding.getSourceLineRef(), binding.getQty(), BigDecimal::add);
                }
            }
            boolean attributable =
                    allocated.size() == facts.lines().size()
                            && facts.lines().stream()
                                    .allMatch(
                                            line ->
                                                    BigDecimal.valueOf(line.orderedQuantity())
                                                                    .compareTo(
                                                                            allocated.getOrDefault(
                                                                                    line
                                                                                            .sourceLineNo(),
                                                                                    BigDecimal
                                                                                            .ZERO))
                                                            == 0);
            var reasons = new ArrayList<String>();
            if (!attributable) {
                reasons.add("SOURCE_AMOUNT_NOT_ATTRIBUTABLE");
            }
            if (!observed.ready()) {
                reasons.add("SOURCE_OWNER_BLOCKED");
            }
            var view =
                    new SourceBillVO(
                            command.operationNo(),
                            order,
                            sub,
                            money.currency(),
                            money.due(),
                            money.received(),
                            money.refunded(),
                            money.netReceived(),
                            money.outstanding(),
                            "WHOLE_SOURCE",
                            money.receipts(),
                            projected,
                            projection,
                            attributable,
                            reasons);
            return new ReadSource(
                    view,
                    facts.payments().stream()
                            .map(
                                    payment ->
                                            ServiceSourceFacts.receiptIdentity(
                                                    facts.orderNo(), payment))
                            .distinct()
                            .toList());
        } catch (UncheckedIOException transport) {
            projection =
                    observations.unavailableHistory(
                            observations.invalidateKnown(
                                    entity,
                                    store,
                                    command.buyerNo(),
                                    command.operationNo(),
                                    actor));
            return pending(
                    command.operationNo(),
                    order,
                    sub,
                    currency,
                    projected,
                    projection,
                    "SOURCE_UNAVAILABLE");
        } catch (BizException invalid) {
            if (invalid.errorCode() != ErrorCode.NOT_FOUND
                    && invalid.errorCode() != ErrorCode.CONFLICT
                    && invalid.errorCode() != ErrorCode.CHECKOUT_DEPENDENCY_UNAVAILABLE) {
                throw invalid;
            }
            projection =
                    observations.unavailableHistory(
                            observations.invalidateKnown(
                                    entity,
                                    store,
                                    command.buyerNo(),
                                    command.operationNo(),
                                    actor));
            return pending(
                    command.operationNo(),
                    order,
                    sub,
                    currency,
                    projected,
                    projection,
                    invalid.errorCode() == ErrorCode.CONFLICT
                            ? "SOURCE_IDENTITY_MISMATCH"
                            : "SOURCE_UNAVAILABLE");
        }
    }

    /**
     * 零售门店订单来源（TDD-美业结账改走零售门店订单 S6、AC8、AC17）：只调零售 {@code get} 读那张单的现状；不刷新送审行、
     * 不写观察表（GET 不写库）。应收 = 订单总额，实收 = 零售已收；零售 {@code PAID} 才算完整（已全额退款的两边都清楚，也算完整）。
     * 已付时把仲裁行上没绑到任务的数量列为「已付未用」（{@code unusedLines}），由前台在零售那张单上退款。
     * 来源的任务是当前绑在这张送审上的；还在建单的送审没有绑定、也没有订单号，显示为未付。
     */
    ReadSource storeSaleSource(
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
                var owner = storeOrders == null ? null : storeOrders.getIfAvailable();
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
            // 全额退款：收的全数退回（零售已收可能已扣掉退款，按订单总额记）
            received = refunded ? order.totalMinor() : order.paidMinor();
            refundedMinor = refunded ? order.totalMinor() : 0L;
            net = refunded ? 0L : order.paidMinor();
            outstanding = refunded ? 0L : Math.max(0L, order.totalMinor() - order.paidMinor());
        }
        return new ReadSource(
                new SourceBillVO(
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
                        List.of(),
                        projected,
                        null,
                        complete,
                        reasons,
                        BtyTradeBinding.ADMISSION_STORE_SALE,
                        RETAIL_STORE_ORDER,
                        null,
                        null,
                        SourceBillVO.KIND_STORE_SALE,
                        storeOrderNo,
                        status,
                        order == null ? null : order.paidMinor(),
                        row.getTradeState(),
                        paid ? unused(manifest, storeOrderNo) : List.of()),
                List.of());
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

    /** Cash declarations are a separate display subtotal; no Pay or funded quote is read here. */
    private ReadSource manualSource(
            String entity,
            String store,
            String actor,
            Manifest manifest,
            List<BtyServiceSubmission> rows,
            List<SubmissionTaskVO> projected) {
        var c = command(rows.getFirst());
        String order = null, sub = c.expectedSourceNo(), currency = null;
        SourceObservationVO projection = null;
        var known = observations.manualKnown(entity, store, c.party(), c.operationNo());
        if (known != null
                && "MANUAL_OFFLINE".equals(observations.manualHistory(known).getAdmissionKind()))
            observations.invalidateManual(known, actor);
        try {
            var owner = manual == null ? null : manual.getIfAvailable();
            if (owner == null) throw BizException.of(ErrorCode.CHECKOUT_DEPENDENCY_UNAVAILABLE);
            var facts =
                    owner.source(
                            new CheckoutPort.CheckoutScope(BeautyTenant.NO, entity, store, actor),
                            new CheckoutPort.SourceLookup(
                                    new CheckoutPort.OperationRef("BEAUTY", c.operationNo()), sub));
            if (facts == null || facts.orderNo() == null)
                return manualPending(c.operationNo(), order, sub, currency, projected, projection);
            for (var row : rows) {
                var selected = command(row);
                var party = access.manualParty(manifest.root().context(), facts);
                var relation = access.manualBuyer(manifest.root().context(), party);
                AppointmentPersistence.require(
                        selected.party().equals(party)
                                && selected.counterQuoteAuthority()
                                        .equals(facts.purchaseAuthority())
                                && Objects.equals(
                                        selected.claimReceiptHash(), relation.receiptHash())
                                && Objects.equals(
                                        selected.claimRevision(), relation.claimRevision())
                                && new CheckoutPort.OperationRef("BEAUTY", selected.operationNo())
                                        .equals(facts.operation())
                                && (!"MANUAL_EXISTING".equals(selected.sourceMode())
                                        || selected.expectedSourceNo().equals(facts.subOrderNo())));
            }
            order = facts.orderNo();
            sub = facts.subOrderNo();
            currency = facts.currency();
            var observed =
                    observations.observeManual(
                            new ServiceSourceObservation.ManualCanonical(
                                    entity, store, c.party(), c.operationNo(), order, sub),
                            actor);
            projection = observations.manualProjection(observed.row(), observed.manualReady());
            access.authorize(entity, store, actor, false, false);
            if (observed.facts() == null || !observed.manualReady() && !refundedAll(observed.facts()))
                return manualPending(c.operationNo(), order, sub, currency, projected, projection);
            facts = observed.facts();
            // The second owner read is independently identity checked, including current claim
            // linkage.
            AppointmentPersistence.require(
                    c.party().equals(access.manualParty(manifest.root().context(), facts))
                            && c.counterQuoteAuthority().equals(facts.purchaseAuthority()));
            var relation = access.manualBuyer(manifest.root().context(), facts.party());
            AppointmentPersistence.require(
                    Objects.equals(c.claimReceiptHash(), relation.receiptHash())
                            && Objects.equals(c.claimRevision(), relation.claimRevision()));
            var allocated = new TreeMap<String, BigDecimal>();
            for (var binding : manifest.bindings())
                if (facts.subOrderNo().equals(binding.getSourceNo())
                        && "MANUAL_OFFLINE".equals(binding.getAdmissionKind())
                        && Objects.equals(c.party().kind(), binding.getCustomerKind())
                        && Objects.equals(c.party().userNo(), binding.getBuyerNo())
                        && Objects.equals(c.party().guestNo(), binding.getGuestNo())
                        && Objects.equals(
                                c.party().identityRevision(), binding.getIdentityRevision()))
                    allocated.merge(binding.getSourceLineRef(), binding.getQty(), BigDecimal::add);
            boolean attributable =
                    allocated.size() == facts.lines().size()
                            && facts.lines().stream()
                                    .allMatch(
                                            l ->
                                                    BigDecimal.valueOf(l.orderedQuantity())
                                                                    .compareTo(
                                                                            allocated.getOrDefault(
                                                                                    l
                                                                                            .sourceLineNo(),
                                                                                    BigDecimal
                                                                                            .ZERO))
                                                            == 0);
            var declaration = facts.declaration();
            // 已退完的单没有可分摊的行了，只核对金额
            boolean refundedAll = refundedAll(facts);
            boolean complete =
                    (attributable || refundedAll)
                            && declaration != null
                            && declaration.declaredMinor() != null
                            && facts.dueMinor() != null
                            && facts.currency() != null
                            && ("ADMITTED".equals(declaration.admissionState()) || refundedAll)
                            && "MANUAL_DECLARATION".equals(declaration.receiptProvenance())
                            && facts.dueMinor().equals(declaration.declaredMinor());
            ManualReceiptSummaryVO receipt =
                    !complete
                            ? null
                            : new ManualReceiptSummaryVO(
                                    declaration.manualDeclarationNo(),
                                    declaration.method().name(),
                                    declaration.declaredMinor(),
                                    declaration.currency(),
                                    declaration.receivedAt(),
                                    declaration.recordedAt(),
                                    declaration.receiptProvenance(),
                                    "NOT_APPLICABLE_MANUAL");
            return new ReadSource(
                    new SourceBillVO(
                            c.operationNo(),
                            order,
                            sub,
                            facts.currency(),
                            facts.dueMinor(),
                            null,
                            complete ? facts.refundedMinor() : null,
                            null,
                            null,
                            "WHOLE_SOURCE",
                            List.of(),
                            projected,
                            projection,
                            complete,
                            complete ? List.of() : List.of("MANUAL_SOURCE_INCOMPLETE"),
                            "MANUAL_OFFLINE",
                            "NOT_APPLICABLE_MANUAL",
                            receipt,
                            complete ? declaration.declaredMinor() : null),
                    List.of());
        } catch (UncheckedIOException unavailable) {
            return manualPending(c.operationNo(), order, sub, currency, projected, projection);
        } catch (BizException unavailable) {
            if (unavailable.errorCode() != ErrorCode.NOT_FOUND
                    && unavailable.errorCode() != ErrorCode.CHECKOUT_DEPENDENCY_UNAVAILABLE
                    && unavailable.errorCode() != ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE)
                throw unavailable;
            return manualPending(c.operationNo(), order, sub, currency, projected, projection);
        }
    }

    /** 门店订单已退完、美业那笔收款已反转（订单领域 E4）：钱的两边都清楚，帐单可以算完整 */
    private static boolean refundedAll(ManualServiceAdmissionPort.ManualSourceFacts facts) {
        return "CANCELLED".equals(facts.admissionState())
                && facts.declaration() != null
                && facts.declaration().declaredMinor() != null
                && facts.declaration().declaredMinor().equals(facts.refundedMinor());
    }

    private ReadSource manualPending(
            String operation,
            String order,
            String sub,
            String currency,
            List<SubmissionTaskVO> tasks,
            SourceObservationVO projection) {
        return new ReadSource(
                new SourceBillVO(
                        operation,
                        order,
                        sub,
                        currency,
                        null,
                        null,
                        null,
                        null,
                        null,
                        "WHOLE_SOURCE",
                        List.of(),
                        tasks,
                        projection,
                        false,
                        List.of("SOURCE_UNKNOWN"),
                        "MANUAL_OFFLINE",
                        "NOT_APPLICABLE_MANUAL",
                        null,
                        null),
                List.of());
    }

    private ReadSource pending(
            String operation,
            String order,
            String source,
            String currency,
            List<SubmissionTaskVO> tasks,
            SourceObservationVO observation,
            String reason) {
        return new ReadSource(
                new SourceBillVO(
                        operation,
                        order,
                        source,
                        currency,
                        null,
                        null,
                        null,
                        null,
                        null,
                        "WHOLE_SOURCE",
                        List.of(),
                        tasks,
                        observation,
                        false,
                        List.of(reason)),
                List.of());
    }

    private SourceBillVO unavailable(SourceBillVO row, String reason) {
        return pending(
                        row.checkoutOperationNo(),
                        row.orderNo(),
                        row.sourceNo(),
                        row.currency(),
                        row.tasks(),
                        row.observation(),
                        reason)
                .view();
    }

    private SourceObservationVO projection(ServiceSourceObservation.Observed observed) {
        var row = observed.row();
        return new SourceObservationVO(
                row.getState(),
                row.getObservationEpoch(),
                row.getSourceRevision(),
                row.getSourceHash(),
                row.getVerifiedRevision(),
                row.getVerifiedHash(),
                row.getObservedAt() == null ? null : row.getObservedAt().toInstant(ZoneOffset.UTC),
                row.getFailureCode(),
                false);
    }

    /**
     * 按币别汇总。零售门店订单来源（{@code STORE_SALE}）读到了订单就算金额已知（未付也有应收、待收），与资金来源同一组
     * 应收、实收、退款、净实收、待收；人工声明单列。金额未知的来源让该币别不完整、各项为空，不当作零。
     */
    private List<CurrencyBillVO> currencies(List<SourceBillVO> sources, boolean localComplete) {
        var groups = new TreeMap<String, List<SourceBillVO>>();
        for (var source : sources)
            if (source.currency() != null)
                groups.computeIfAbsent(source.currency(), ignored -> new ArrayList<>()).add(source);
        return groups.entrySet().stream()
                .map(
                        entry -> {
                            long due = 0,
                                    received = 0,
                                    refunded = 0,
                                    net = 0,
                                    outstanding = 0,
                                    declared = 0,
                                    manualRefunded = 0;
                            boolean complete =
                                    localComplete
                                            && entry.getValue().stream()
                                                    .allMatch(WorkOrderBillServiceImpl::amountKnown);
                            boolean hasManual =
                                    entry.getValue().stream()
                                            .anyMatch(
                                                    x ->
                                                            "MANUAL_OFFLINE"
                                                                    .equals(x.admissionKind()));
                            boolean hasFunded =
                                    entry.getValue().stream()
                                            .anyMatch(
                                                    x -> "LEGACY_FUNDED".equals(x.admissionKind()));
                            boolean hasStoreSale =
                                    entry.getValue().stream()
                                            .anyMatch(
                                                    x ->
                                                            SourceBillVO.KIND_STORE_SALE.equals(
                                                                    x.kind()));
                            boolean hasPaid = hasFunded || hasStoreSale;
                            if (complete)
                                try {
                                    for (var source : entry.getValue()) {
                                        if ("MANUAL_OFFLINE".equals(source.admissionKind())) {
                                            declared =
                                                    Math.addExact(
                                                            declared, source.manualDeclaredMinor());
                                            if (source.refundedMinor() != null)
                                                manualRefunded =
                                                        Math.addExact(
                                                                manualRefunded,
                                                                source.refundedMinor());
                                        } else {
                                            due = Math.addExact(due, source.dueMinor());
                                            received =
                                                    Math.addExact(received, source.receivedMinor());
                                            refunded =
                                                    Math.addExact(refunded, source.refundedMinor());
                                            net = Math.addExact(net, source.netReceivedMinor());
                                            outstanding =
                                                    Math.addExact(
                                                            outstanding, source.outstandingMinor());
                                        }
                                    }
                                } catch (ArithmeticException overflow) {
                                    complete = false;
                                }
                            return new CurrencyBillVO(
                                    entry.getKey(),
                                    complete && hasPaid ? due : null,
                                    complete && hasPaid ? received : null,
                                    complete && hasPaid ? refunded : null,
                                    complete && hasPaid ? net : null,
                                    complete && hasPaid ? outstanding : null,
                                    complete,
                                    complete && hasManual ? declared : null,
                                    complete && hasManual ? manualRefunded : null,
                                    hasManual
                                            ? "NOT_APPLICABLE_MANUAL"
                                            : hasFunded ? "VERIFIED_PAYMENT" : RETAIL_STORE_ORDER);
                        })
                .toList();
    }

    /** 来源的金额能不能进币别汇总：完整的；或读到了订单的零售门店订单来源（未付也知道应收与待收）。 */
    private static boolean amountKnown(SourceBillVO source) {
        return source.complete()
                || SourceBillVO.KIND_STORE_SALE.equals(source.kind()) && source.dueMinor() != null;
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

    private ServiceSubmissionServiceImpl.Command command(BtyServiceSubmission row) {
        var command =
                db.json.readValue(
                        row.getFrozenCommand(), ServiceSubmissionServiceImpl.Command.class);
        AppointmentPersistence.require(ServiceSubmissionServiceImpl.validCommand(command, row));
        return command;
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
                                    && (List.of("SUBMIT_SOURCE", "ADD_SOURCE")
                                                    .contains(submission.getAction())
                                            || Action.TRADE.contains(submission.getAction()))) {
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
        var views =
                manifest.submissions().stream()
                        .map(
                                row -> {
                                    if (Action.TRADE.contains(row.getAction())) {
                                        // 零售门店订单送审：与送审查询同一投影（只读零售）
                                        return storeSales.view(row);
                                    }
                                    var command = command(row);
                                    var source =
                                            bill.sources().stream()
                                                    .filter(
                                                            candidate ->
                                                                    candidate
                                                                            .checkoutOperationNo()
                                                                            .equals(
                                                                                    command
                                                                                            .operationNo()))
                                                    .findFirst()
                                                    .orElse(null);
                                    return new ServiceSubmissionVO(
                                            row.getSubmissionNo(),
                                            workOrder,
                                            row.getAction(),
                                            row.getVersion(),
                                            command.originalScopeRevision(),
                                            command.targetScopeRevision(),
                                            row.getStatus(),
                                            "BOUND".equals(row.getStatus())
                                                    ? "BOUND"
                                                    : row.getFailureCode(),
                                            command.operationNo(),
                                            null,
                                            source == null ? null : source.orderNo(),
                                            source == null ? null : source.sourceNo(),
                                            source == null ? null : source.observation(),
                                            source == null ? List.of() : source.tasks(),
                                            "READ_ORIGINAL",
                                            source == null
                                                    ? List.of("SOURCE_UNAVAILABLE")
                                                    : source.blockingReasons());
                                })
                        .toList();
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

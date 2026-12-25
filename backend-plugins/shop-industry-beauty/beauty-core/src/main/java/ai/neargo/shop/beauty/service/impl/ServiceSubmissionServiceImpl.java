package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.Action;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission.TradeState;
import ai.neargo.shop.beauty.policy.ReceptionIdentity.VerifiedIdentity;
import ai.neargo.shop.beauty.dto.CounterCustomerRef;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.CheckoutQuoteVO;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.ServiceSubmissionAccess;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;

import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;

/** 工单送审：在一个行业库事务里选定并锁住任务、写下送审行，再由 {@link StoreSaleCheckout} 在事务外建零售门店订单并绑定。 */
public final class ServiceSubmissionServiceImpl implements ServiceSubmissionService {
    /** 10409 明细：送审不接受现加的项目。 */
    public static final String ADD_ITEM_FIRST = BeautyReasons.ADD_ITEM_FIRST;

    private final AppointmentPersistence db;
    private final ServiceSubmissionAccess access;
    private final ServiceSubmissionQuery query;
    private final BeautyMappers.WorkOrderMapper orders;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final BeautyMappers.TradeBindingMapper bindings;
    private final BeautyMappers.ServiceSubmissionMapper submissions;
    private final Clock clock;
    private final StoreSaleCheckout storeSaleCheckout;
    private final PricedCheckout pricedCheckout;
    private final CheckoutBenefits benefits;
    private final RedoAppointments redos;

    public ServiceSubmissionServiceImpl(
            AppointmentPersistence db,
            ServiceSubmissionAccess access,
            ServiceSubmissionQuery query,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.TradeBindingMapper bindings,
            Clock clock,
            StoreSaleCheckout storeSaleCheckout,
            PricedCheckout pricedCheckout,
            CheckoutBenefits benefits,
            RedoAppointments redos) {
        this.redos = redos;
        this.benefits = benefits;
        this.storeSaleCheckout = storeSaleCheckout;
        this.pricedCheckout = pricedCheckout;
        this.db = db;
        this.access = access;
        this.query = query;
        this.orders = orders;
        this.tasks = tasks;
        this.bindings = bindings;
        this.submissions = submissions;
        this.clock = clock;
    }

    /** Safe immutable task selection contains no quantity/price authored by an employee. */
    public record FrozenTask(
            String taskNo,
            String selectionRef,
            String skuNo,
            String goodsNo,
            String definitionVersionNo,
            BigDecimal qty,
            String uom,
            long revision,
            long bindingRevision,
            String executionHash,
            String clientLineRef,
            String sourceLineNo) {
        /** {@code ord_item.source_batch_no} 的长度。 */
        private static final int LINE_REF_MAX = 32;

        /** 旧包冻结过 64 位的行号，零售存不下；截到 32 位正好是现在的算法给出的那个。 */
        public FrozenTask {
            if (clientLineRef != null && clientLineRef.length() > LINE_REF_MAX) {
                clientLineRef = clientLineRef.substring(0, LINE_REF_MAX);
            }
        }

        /** 会改变「卖的是什么」的事实都没变，还能按它建单、绑定；指派技师等改了任务版本不妨碍。 */
        boolean stillOpen(BtyServiceTask current, String workOrderNo, BeautyMappers.TradeBindingMapper bindings) {
            return current != null
                    && workOrderNo.equals(current.getWorkOrderNo())
                    && qty.compareTo(current.getQty()) == 0
                    && skuNo.equals(current.getSkuNo())
                    && current.getBindingRevision() == bindingRevision
                    && TaskBindingState.open(current, bindings);
        }
    }

    @Override
    public ServiceSubmissionVO submitForWorkOrder(
            String entity,
            String store,
            String actor,
            String workOrder,
            SubmitServicesReq req,
            String key) {
        // 请求体与幂等键的形状已在接入边界校验（公开端点注解、内部协议记录），这里不再重复
        // 送审即建零售门店销售单（TDD-美业结账改走零售门店订单 AC1）：选定与锁定在这里，建单与绑定交给 StoreSaleCheckout
        var user = access.authorize(entity, store, actor, true, true);
        return submit(user, "BAPI-056", actor, entity, store, workOrder, req, key);
    }

    /**
     * 顾客自己付时建单（TDD-美业顾客自助付款与加项确认 §2.2）：与柜台走同一条路、抢同一把服务单锁，送审行记顾客本人，
     * 向零售建单没有店员，操作人记 {@code SYSTEM}。能不能看这张服务单由调用者先核对。必须在事务外调用。
     */
    ServiceSubmissionVO submitForCustomer(LoginUser customer, BtyWorkOrder order, SubmitServicesReq req, String key) {
        return submit(customer, "CUSTOMER_PAY", StoreSaleCheckout.SYSTEM, order.getEntityNo(), order.getStoreNo(),
                order.getWorkOrderNo(), req, key);
    }

    /** 顾客自己结这些要收多少：没有活动和券，会员价照零售的规则。必须在事务外调用。 */
    long customerTotal(BtyWorkOrder order, List<BtyServiceTask> selected, List<WorkOrderGoods.Line> goods) {
        var quantities = new TreeMap<String, Integer>();
        selected.forEach(task -> quantities.merge(task.getSkuNo(), task.getQty().intValueExact(), Math::addExact));
        return storeSaleCheckout.quote(order.getEntityNo(), order.getStoreNo(), StoreSaleCheckout.SYSTEM,
                order.getWorkOrderNo(), quantities, goods,
                new SubmitServicesReq.SourceSelection(SubmitServicesReq.SourceSelection.STORE_SALE, null, null, null),
                buyer(access.customer(order)), false).totalMinor();
    }

    /** @param operator 向零售建单时的操作人 */
    private ServiceSubmissionVO submit(LoginUser user, String operation, String operator, String entity, String store,
            String workOrder, SubmitServicesReq req, String key) {
        String actor = user.userNo();
        var root = query.root(entity, store, workOrder);
        String keyHash = IdempotencyScope.requestHash(key);
        String namespace =
                IdempotencyScope.requestHash(
                        "BEAUTY_STORE_SALE_SUBMISSION_V1",
                        BeautyTenant.NO,
                        entity,
                        store,
                        user.realm().name(),
                        user.subjectKind().name(),
                        actor,
                        operation,
                        keyHash);
        String payloadHash =
                IdempotencyScope.requestHash(workOrder, db.json.writeValueAsString(req));
        var previous = acceptedSubmission(entity, store, namespace, payloadHash, workOrder);
        if (previous != null) {
            AppointmentPersistence.require(payloadHash.equals(previous.getPayloadHash()));
            return storeSaleCheckout.place(previous, operator);
        }
        // 现加的项目没有技师和时段，收了钱也开不了工：先用加项接口排好（TDD-美业加项撤单与排班维护 AC4）
        if (!req.additions().isEmpty()) throw BeautyReasons.conflict(ADD_ITEM_FIRST);
        requireOwed(root, req);
        benefits.require(entity, store, actor, req.source());
        // 用了优惠或改价就要带上顾客看过的应收：零售重算对不上就不建单
        if (req.source().discounted() && req.source().expectedTotalMinor() == null)
            throw BizException.of(ErrorCode.BAD_REQUEST);
        var customer = customer(root.order(), req.source());
        var terms = terms(entity, store, actor, root, req, customer);
        BtyServiceSubmission accepted;
        try {
            accepted =
                    db.industryTx(
                            () -> {
                                var locked = orders.selectScopedForUpdate(entity, store, workOrder);
                                var concurrent =
                                        acceptedSubmission(
                                                entity, store, namespace, payloadHash, workOrder);
                                if (concurrent != null) {
                                    return concurrent;
                                }
                                AppointmentPersistence.require(locked != null);
                                var current = query.root(entity, store, workOrder);
                                var goods = WorkOrderGoods.unbilled(WorkOrderGoods.read(db, submissions, locked));
                                // 先说正在结账：建单与付款会改版本，只回版本不对就看不出原因（R7，重叠一律拒绝）
                                requireNotInCheckout(current, req, goods.isEmpty());
                                AppointmentPersistence.require(submittable(locked, req));
                                AppointmentPersistence.require(!req.tasks().isEmpty() || !goods.isEmpty());
                                // 试算的来源只有服务任务，不能悄悄漏掉商品
                                if (terms != null && !goods.isEmpty()) {
                                    throw BizException.of(ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION);
                                }
                                String number = BizKey.next("BTSU");
                                var selected = new ArrayList<BtyServiceTask>();
                                var selectionRefs = new TreeMap<String, String>();
                                for (var selection :
                                        req.tasks().stream()
                                                .sorted(
                                                        Comparator.comparing(
                                                                SubmitServicesReq.TaskSelection
                                                                        ::taskNo))
                                                .toList()) {
                                    var task =
                                            tasks.selectScopedForUpdate(
                                                    entity, store, selection.taskNo());
                                    AppointmentPersistence.require(
                                            task != null
                                                    && workOrder.equals(task.getWorkOrderNo())
                                                    && current.tasks().stream()
                                                            .anyMatch(
                                                                    t ->
                                                                            t.getTaskNo()
                                                                                    .equals(
                                                                                            task
                                                                                                    .getTaskNo()))
                                                    && task.getVersion()
                                                            == selection.expectedRevision()
                                                    && task.getBindingRevision()
                                                            == selection.expectedBindingRevision());
                                    firstBinding(task);
                                    selected.add(task);
                                    selectionRefs.put(task.getTaskNo(), task.getTaskNo());
                                }
                                var pricing = terms == null ? null
                                        : pricedCheckout.freeze(locked, selected, terms, actor, now());
                                var grouped = new TreeMap<String, List<BtyServiceTask>>();
                                selected.forEach(
                                        task ->
                                                grouped.computeIfAbsent(
                                                                task.getSkuNo(),
                                                                ignored -> new ArrayList<>())
                                                        .add(task));
                                var frozen = new ArrayList<FrozenTask>();
                                grouped.forEach(
                                        (sku, rows) -> {
                                            // 32 位以内：写进 ord_item.source_batch_no
                                            String ref =
                                                    "BTSL"
                                                            + IdempotencyScope.requestHash(
                                                                            number,
                                                                            sku,
                                                                            String.join(
                                                                                    ",",
                                                                                    rows.stream()
                                                                                            .map(
                                                                                                    BtyServiceTask
                                                                                                            ::getTaskNo)
                                                                                            .toList()))
                                                                    .substring(0, 28);
                                            for (var task : rows) {
                                                var snapshot =
                                                        db.json.readValue(
                                                                task.getExecutionSnapshot(),
                                                                WorkOrderCoordinator
                                                                        .TaskExecutionSnapshot
                                                                        .class);
                                                frozen.add(
                                                        new FrozenTask(
                                                                task.getTaskNo(),
                                                                selectionRefs.get(task.getTaskNo()),
                                                                sku,
                                                                snapshot.taskSnapshot().goodsNo(),
                                                                task.getDefinitionVersionNo(),
                                                                task.getQty(),
                                                                task.getUom(),
                                                                task.getVersion(),
                                                                task.getBindingRevision(),
                                                                IdempotencyScope.requestHash(
                                                                        task
                                                                                .getExecutionSnapshot()),
                                                                // 走试算的一项任务一行：退哪项、做完哪项都按行记
                                                                pricing == null
                                                                        ? ref
                                                                        : task.getTaskNo(),
                                                                null));
                                            }
                                        });
                                var manual = req.source().manual();
                                if (manual != null) {
                                    db.audit.record(BeautyAudit.Action.CHECKOUT_REPRICE, entity, store, workOrder,
                                            manual.reason(), BeautyAudit.facts("workOrderNo", workOrder,
                                                    "submissionNo", number, "kind", manual.kind(),
                                                    "amountMinor", manual.amountMinor(),
                                                    "payableRateBp", manual.payableRateBp(),
                                                    "totalMinor", req.source().expectedTotalMinor()));
                                }
                                return storeSaleCheckout.accept(
                                        new StoreSaleCheckout.SubmissionContext(
                                                entity,
                                                store,
                                                workOrder,
                                                number,
                                                actor,
                                                user.realm().name(),
                                                user.subjectKind().name(),
                                                namespace,
                                                keyHash,
                                                payloadHash,
                                                current.original().originalScopeRevision(),
                                                locked.getScopeRevision()),
                                        frozen,
                                        goods,
                                        req.source(),
                                        buyer(customer),
                                        pricing,
                                        terms == null ? null : terms.quote());
                            });
        } catch (DuplicateKeyException collision) {
            // REQUIRES_NEW has rolled back before reading the winning permanent endpoint receipt.
            accepted = acceptedSubmission(entity, store, namespace, payloadHash, workOrder);
            if (accepted == null) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
        }
        return storeSaleCheckout.place(accepted, operator);
    }

    @Override
    public CheckoutQuoteVO quoteForWorkOrder(String entity, String store, String actor, String workOrder,
            SubmitServicesReq req) {
        access.authorize(entity, store, actor, true, true);
        var root = query.root(entity, store, workOrder);
        if (!req.additions().isEmpty()) throw BeautyReasons.conflict(ADD_ITEM_FIRST);
        requireOwed(root, req);
        benefits.require(entity, store, actor, req.source());
        // 走试算引擎的门店由它自己出试算单，这里算出来的不会是它要收的
        if (req.source().quote() != null || pricedCheckout.enabled(entity, store))
            throw BizException.of(ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION);
        var unbilled = db.read(() -> {
            var left = WorkOrderGoods.unbilled(WorkOrderGoods.read(db, submissions, root.order()));
            requireNotInCheckout(root, req, left.isEmpty());
            return left;
        });
        AppointmentPersistence.require(submittable(root.order(), req));
        var quantities = new TreeMap<String, Integer>();
        db.read(() -> {
            for (var selection : req.tasks()) {
                var task = root.tasks().stream().filter(row -> row.getTaskNo().equals(selection.taskNo()))
                        .findFirst().orElseThrow(() -> BizException.of(ErrorCode.CONFLICT));
                AppointmentPersistence.require(task.getVersion() == selection.expectedRevision()
                        && task.getBindingRevision() == selection.expectedBindingRevision()
                        && TaskBindingState.open(task, bindings));
                quantities.merge(task.getSkuNo(), task.getQty().intValueExact(), Math::addExact);
            }
            return null;
        });
        AppointmentPersistence.require(!quantities.isEmpty() || !unbilled.isEmpty());
        return storeSaleCheckout.quote(entity, store, actor, workOrder, quantities, unbilled, req.source(),
                buyer(customer(root.order(), req.source())),
                benefits.enabled(entity, store));
    }

    /** 免费补做的那一项没有要收的，不能送审。 */
    private void requireOwed(ServiceSubmissionQuery.Root root, SubmitServicesReq req) {
        String redo = redos.aftersaleOf(root.order());
        if (root.tasks().stream().anyMatch(task -> RedoAppointments.free(redo, task)
                && overlaps(List.of(task.getTaskNo()), req))) {
            throw BeautyReasons.conflict(BeautyReasons.REDO_FREE);
        }
    }

    /** 选的项目（只结商品时是剩下的商品）已经在另一次结账里的，说清是正在结还是已付。 */
    private void requireNotInCheckout(ServiceSubmissionQuery.Root root, SubmitServicesReq req, boolean noGoods) {
        var wanted = req.tasks().stream().map(SubmitServicesReq.TaskSelection::taskNo).collect(Collectors.toSet());
        for (var row : occupying(root.order())) {
            boolean paid = TradeState.PAID.equals(row.getTradeState());
            // 没建成的预约线上付还没有任务可对，它要收的就是开单时带进来的那些
            boolean covered = wanted.isEmpty() ? noGoods && !paid
                    : row.getWorkOrderNo() != null ? storeSaleCheckout.covers(row, wanted)
                    : root.tasks().stream().anyMatch(task -> wanted.contains(task.getTaskNo())
                            && task.getScopeRevision() == BtyWorkOrder.OPENING_SCOPE);
            if (covered) {
                throw BeautyReasons.conflict(paid ? BeautyReasons.TASK_BILLED : BeautyReasons.CHECKOUT_IN_PROGRESS);
            }
        }
    }

    /** 占着这张服务单的送审；预约线上付在建成之前没有挂到服务单上，按预约找。 */
    private List<BtyServiceSubmission> occupying(BtyWorkOrder order) {
        return db.read(() -> {
            var rows = new ArrayList<>(submissions.selectActiveForWorkOrder(order.getEntityNo(), order.getStoreNo(),
                    order.getWorkOrderNo()));
            if (order.getAppointmentNo() != null) {
                submissions.selectActivePrepay(order.getEntityNo(), order.getStoreNo(), order.getAppointmentNo())
                        .stream().filter(row -> row.getWorkOrderNo() == null).forEach(rows::add);
            }
            return rows;
        });
    }

    /** 工单还是端上看到的那一版，也还能出账。 */
    private static boolean submittable(BtyWorkOrder order, SubmitServicesReq req) {
        return order.getVersion() == req.expectedRevision()
                && order.getScopeRevision() == req.expectedScopeRevision()
                // 只有商品的不看服务范围：服务都做完了也能出账
                && (req.tasks().isEmpty() ? order.billable()
                        : !order.getScopeFrozen() && BtyWorkOrder.WORKING.contains(order.getStatus()));
    }

    /** 请求没带顾客就按服务单认；带了的为空，按请求的走。认不出账号的用不了券。必须在事务外调用。 */
    private VerifiedIdentity customer(BtyWorkOrder order, SubmitServicesReq.SourceSelection source) {
        if (source.counterCustomer() != null) return null;
        var customer = access.customer(order);
        if (source.benefit() != null && source.benefit().couponNo() != null && buyer(customer) == null)
            throw BizException.of(ErrorCode.COUPON_NOT_APPLICABLE);
        return customer;
    }

    private static String buyer(VerifiedIdentity customer) {
        return customer != null && CounterCustomerRef.USER.equals(customer.kind()) ? customer.reference() : null;
    }

    /** 门店启用了试算就备好买家、价格与带来的试算单；没启用返回 null，此时不能带试算单。必须在事务外调用。 */
    private PricedCheckout.Terms terms(
            String entity, String store, String actor, ServiceSubmissionQuery.Root root, SubmitServicesReq req,
            VerifiedIdentity customer) {
        var quote = req.source().quote();
        boolean enabled = pricedCheckout.enabled(entity, store);
        // 试算单是照当时的工单算的：没启用试算的用不了它
        AppointmentPersistence.require(quote == null || enabled);
        if (!enabled) return null;
        // 试算引擎还不算活动和券，也不算商品，也不核对端上的应收：不能收下选择却按没有优惠结
        if (req.source().discounted() || req.source().expectedTotalMinor() != null || req.tasks().isEmpty()) throw BizException.of(ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION);
        var skus = new TreeSet<String>();
        root.tasks().stream().filter(task -> overlaps(List.of(task.getTaskNo()), req))
                .forEach(task -> skus.add(task.getSkuNo()));
        return pricedCheckout.terms(entity, store, actor, root.order().getWorkOrderNo(), req.expectedRevision(),
                customer != null ? customer : access.customer(entity, store, req.source().counterCustomer()), skus,
                quote);
    }

    /**
     * 已受理的那一单：提交单自己记着请求键摘要（命名空间），按它找回（TDD §2.6 第 12 项，不再靠操作日志里的回执）。
     * 找到的单内容对不上（参数或工单不同）就是同键改了内容，拒绝。
     */
    private BtyServiceSubmission acceptedSubmission(
            String entity, String store, String namespace, String payload, String workOrder) {
        var found = db.read(() -> submissions.selectByRequestKey(entity, store, namespace));
        if (found == null) {
            return null;
        }
        var row = query.submission(entity, store, found.getSubmissionNo());
        AppointmentPersistence.require(
                namespace.equals(row.getRequestKeyHash())
                        && payload.equals(row.getPayloadHash())
                        && workOrder.equals(row.getWorkOrderNo()));
        return row;
    }

    private boolean overlaps(List<String> taskNos, SubmitServicesReq request) {
        return request.tasks().stream()
                .map(SubmitServicesReq.TaskSelection::taskNo)
                .anyMatch(taskNos::contains);
    }

    @Override
    public List<ServiceSubmissionVO> listActive(String entity, String store, String actor, String workOrder) {
        access.authorize(entity, store, actor, false, false);
        return occupying(query.root(entity, store, workOrder).order()).stream()
                .filter(row -> !TradeState.PAID.equals(row.getTradeState())).map(storeSaleCheckout::view).toList();
    }

    @Override
    public ServiceSubmissionVO resume(String entity, String store, String actor, String number) {
        access.authorize(entity, store, actor, true, true);
        var row = db.read(() -> submissions.selectScoped(entity, store, number));
        if (row == null || !Action.APPOINTMENT_PREPAY.equals(row.getAction())) {
            return storeSaleCheckout.place(query.submission(entity, store, number), actor);
        }
        storeSaleCheckout.recover(entity, number);
        return storeSaleCheckout.view(db.read(() -> submissions.selectScoped(entity, store, number)));
    }

    private void firstBinding(BtyServiceTask task) {
        AppointmentPersistence.require(
                TaskBindingState.open(task, bindings)
                        && "COUNT".equals(task.getUom())
                        && task.getQty().intValueExact() > 0
                        && task.getQty().intValueExact() <= 10);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}

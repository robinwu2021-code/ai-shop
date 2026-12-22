package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.ServiceSubmissionVO;
import ai.neargo.shop.beauty.dto.SubmitServicesReq;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.ReceptionIdentity;
import ai.neargo.shop.beauty.policy.ServiceSubmissionAccess;
import ai.neargo.shop.beauty.service.ServiceSubmissionService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;


import org.springframework.dao.DuplicateKeyException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/** 工单送审：在一个行业库事务里选定并锁住任务、写下送审行，再由 {@link StoreSaleCheckout} 在事务外建零售门店订单并绑定。 */
public final class ServiceSubmissionServiceImpl implements ServiceSubmissionService {
    private final AppointmentPersistence db;
    private final ServiceSubmissionAccess access;
    private final ServiceSubmissionQuery query;
    private final BeautyMappers.WorkOrderMapper orders;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final BeautyMappers.TradeBindingMapper bindings;
    private final BeautyMappers.ServiceSubmissionMapper submissions;
    private final Clock clock;
    private final WorkOrderPreparation preparation;
    private final StoreSaleCheckout storeSaleCheckout;
    private final PricedCheckout pricedCheckout;

    public ServiceSubmissionServiceImpl(
            AppointmentPersistence db,
            ServiceSubmissionAccess access,
            ServiceSubmissionQuery query,
            BeautyMappers.WorkOrderMapper orders,
            BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceSubmissionMapper submissions,
            BeautyMappers.TradeBindingMapper bindings,
            Clock clock,
            WorkOrderPreparation preparation,
            StoreSaleCheckout storeSaleCheckout,
            PricedCheckout pricedCheckout) {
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
        this.preparation = preparation;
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
                        "BAPI-056",
                        keyHash);
        String payloadHash =
                IdempotencyScope.requestHash(workOrder, db.json.writeValueAsString(req));
        var previous = acceptedSubmission(entity, store, namespace, payloadHash, workOrder);
        if (previous != null) {
            AppointmentPersistence.require(payloadHash.equals(previous.getPayloadHash()));
            return storeSaleCheckout.place(previous, actor);
        }
        var terms = terms(entity, store, actor, root, req);
        var preparedScope =
                req.additions().isEmpty()
                        ? null
                        : preparation.unassigned(
                                entity,
                                store,
                                new ReceptionIdentity.VerifiedIdentity(
                                        root.context().getIdentityKind(),
                                        root.context().getIdentityRef()),
                                req.additions().stream()
                                        .map(
                                                item ->
                                                        new AppointmentItemReq(
                                                                item.skuNo(), item.quantity()))
                                        .toList());
        BtyServiceSubmission accepted;
        try {
            accepted =
                    db.industryTx(
                            () -> {
                                if (preparedScope != null) {
                                    preparation.verifyLocked(preparedScope);
                                }
                                var locked = orders.selectScopedForUpdate(entity, store, workOrder);
                                var concurrent =
                                        acceptedSubmission(
                                                entity, store, namespace, payloadHash, workOrder);
                                if (concurrent != null) {
                                    return concurrent;
                                }
                                AppointmentPersistence.require(
                                        locked != null
                                                && locked.getVersion() == req.expectedRevision()
                                                && locked.getScopeRevision()
                                                        == req.expectedScopeRevision()
                                                && !locked.getScopeFrozen()
                                                && List.of("OPEN", "IN_SERVICE")
                                                        .contains(locked.getStatus()));
                                var current = query.root(entity, store, workOrder);
                                for (var active :
                                        submissions.selectActiveForWorkOrder(
                                                entity, store, workOrder)) {
                                    // 交易进度仍有效的零售门店订单送审行也占着它的任务（R7）：重叠一律拒绝
                                    AppointmentPersistence.require(
                                            !overlaps(storeSaleCheckout.frozen(active).taskNos(), req));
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
                                appendScope(
                                        entity,
                                        store,
                                        actor,
                                        workOrder,
                                        req,
                                        preparedScope,
                                        selected,
                                        selectionRefs);
                                locked = orders.selectScopedForUpdate(entity, store, workOrder);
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
                                                                    .substring(0, 60);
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
                                        req.source().counterCustomer(),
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
        return storeSaleCheckout.place(accepted, actor);
    }

    /** 门店启用了试算就备好买家、价格与带来的试算单；没启用返回 null，此时不能带试算单。必须在事务外调用。 */
    private PricedCheckout.Terms terms(
            String entity, String store, String actor, ServiceSubmissionQuery.Root root, SubmitServicesReq req) {
        var quote = req.source().quote();
        boolean enabled = pricedCheckout.enabled(entity, store);
        // 试算单是照当时的工单算的：没启用试算、或这次还要加项的，用不了它
        AppointmentPersistence.require(quote == null || enabled && req.additions().isEmpty());
        if (!enabled) return null;
        var skus = new TreeSet<String>();
        root.tasks().stream().filter(task -> overlaps(List.of(task.getTaskNo()), req))
                .forEach(task -> skus.add(task.getSkuNo()));
        req.additions().forEach(added -> skus.add(added.skuNo()));
        return pricedCheckout.terms(entity, store, actor, root.order().getWorkOrderNo(), req.expectedRevision(),
                access.customer(entity, store, req.source().counterCustomer()), skus, quote);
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

    private void appendScope(
            String entity,
            String store,
            String actor,
            String workOrder,
            SubmitServicesReq req,
            PreparedWorkOrderScope prepared,
            List<BtyServiceTask> selected,
            Map<String, String> selectionRefs) {
        if (prepared == null) {
            return;
        }
        var root = orders.selectScopedForUpdate(entity, store, workOrder);
        AppointmentPersistence.require(
                orders.advanceScope(
                                entity,
                                store,
                                workOrder,
                                root.getVersion(),
                                root.getScopeRevision(),
                                actor,
                                now())
                        == 1);
        long targetScope = Math.addExact(root.getScopeRevision(), 1);
        int index = 0;
        for (var added : req.additions()) {
            for (int unit = 0; unit < added.quantity(); unit++) {
                var item = prepared.frozen().items().get(index);
                var definition = prepared.frozen().definitions().get(index++);
                AppointmentPersistence.require(
                        added.skuNo().equals(item.skuNo())
                                && added.definitionVersionNo().equals(item.definitionVersionNo()));
                var row = new BtyServiceTask();
                row.setEntityNo(entity);
                row.setTaskNo(BizKey.next("BTST"));
                row.setWorkOrderNo(workOrder);
                row.setScopeRevision(targetScope);
                row.setSkuNo(item.skuNo());
                row.setDefinitionVersionNo(item.definitionVersionNo());
                row.setQty(BigDecimal.ONE);
                row.setDoneQty(BigDecimal.ZERO);
                row.setVoidedQty(BigDecimal.ZERO);
                row.setUom("COUNT");
                row.setStatus("PENDING");
                row.setBindingRevision(0L);
                row.setExecutionSnapshot(
                        db.json.writeValueAsString(
                                new WorkOrderCoordinator.TaskExecutionSnapshot(
                                        1, "UNASSIGNED", definition, List.of(), null, null)));
                tasks.insert(row);
                selected.add(tasks.selectScopedForUpdate(entity, store, row.getTaskNo()));
                selectionRefs.put(row.getTaskNo(), added.clientItemRef());
            }
        }
    }

    @Override
    public ServiceSubmissionVO getSubmission(
            String entity, String store, String actor, String number) {
        access.authorize(entity, store, actor, false, false);
        return storeSaleCheckout.view(query.submission(entity, store, number));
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

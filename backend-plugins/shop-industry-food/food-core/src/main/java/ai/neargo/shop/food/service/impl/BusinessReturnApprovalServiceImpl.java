package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ApprovalVO;
import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ApproveReq;
import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ReplacementReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.Frozen;
import ai.neargo.shop.food.entity.FnbCheckCart;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnAmendment;
import ai.neargo.shop.food.mapper.FoodMappers.CheckCartMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodReturnAmendmentMapper;
import ai.neargo.shop.food.observability.FoodRecoveryLog;
import ai.neargo.shop.food.policy.BusinessReturnDocuments;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.service.support.BatchStock;
import ai.neargo.shop.food.service.BusinessReturnApprovalService;
import ai.neargo.shop.food.service.CheckBusinessGuardService;
import ai.neargo.shop.food.service.FoodMaintenanceService.Report;
import ai.neargo.shop.food.service.support.OrderBatchLock;
import ai.neargo.shop.food.service.support.OrderChangeEvents;
import ai.neargo.shop.food.service.support.PaidReturnApproval;
import ai.neargo.shop.spi.trade.IndustryAmendmentSourcePort;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.Reference;
import ai.neargo.shop.spi.trade.IndustryOrderAmendmentPort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceRef;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Approval stays pending until both kitchen disposition and the original unpaid debt owner confirm.
 */
public class BusinessReturnApprovalServiceImpl implements BusinessReturnApprovalService {
    private final FoodRecoveryLog recoveryLog = new FoodRecoveryLog(
            LoggerFactory.getLogger(BusinessReturnApprovalServiceImpl.class), "food.return-amendment.recovery");
    private final FoodReturnAmendmentMapper intents;
    private final ReturnMapper returns;
    private final OrderBatchMapper batches;
    private final CoreOrderBindingMapper bindings;
    private final CheckCartMapper carts;
    private final IndustryAmendmentSourcePort sources;
    private final ObjectProvider<IndustryOrderAmendmentPort> owner;
    private final ObjectMapper json;
    private OutboxPublisher outbox;

    /** 审批通过发「批次变了」（{@link OrderChangeEvents}）；没装配时不发。 */
    @Autowired(required = false)
    public void orderChangePublisher(@Qualifier("foodOutboxPublisher") OutboxPublisher publisher) {
        outbox = publisher;
    }

    private BatchStock stock;

    /** 没有零售单的批次，核准后由它把没做的放回库存 */
    @Autowired(required = false)
    public void batchStock(BatchStock stock) {
        this.stock = stock;
    }

    private PaidReturnApproval paid;

    /** 付过钱的退菜走这里：停做、放库存、退款；没装配时这种退菜批不了。 */
    @Autowired(required = false)
    public void paidReturns(PaidReturnApproval paid) {
        this.paid = paid;
    }

    private final TransactionTemplate tx;
    private final TransactionTemplate orderTx;
    private final OrderBatchLock batchLock;
    @Autowired private CheckBusinessGuardService checkGuard;

    /** 单库：订单表与本模块的表同一个事务管理器。 */
    public BusinessReturnApprovalServiceImpl(
            FoodReturnAmendmentMapper intents,
            ReturnMapper returns,
            OrderBatchMapper batches,
            CoreOrderBindingMapper bindings,
            CheckCartMapper carts,
            IndustryAmendmentSourcePort sources,
            ObjectProvider<IndustryOrderAmendmentPort> owner,
            ObjectMapper json,
            PlatformTransactionManager manager) {
        this(intents, returns, batches, bindings, carts, sources, owner, json, manager, manager);
    }

    /** @param orderManager 批次、预点单所在库（行业库）的事务管理器；{@code manager} 是本模块表所在库（交易库）的 */
    public BusinessReturnApprovalServiceImpl(
            FoodReturnAmendmentMapper intents,
            ReturnMapper returns,
            OrderBatchMapper batches,
            CoreOrderBindingMapper bindings,
            CheckCartMapper carts,
            IndustryAmendmentSourcePort sources,
            ObjectProvider<IndustryOrderAmendmentPort> owner,
            ObjectMapper json,
            PlatformTransactionManager manager,
            PlatformTransactionManager orderManager) {
        this.intents = intents;
        this.returns = returns;
        this.batches = batches;
        this.bindings = bindings;
        this.carts = carts;
        this.sources = sources;
        this.owner = owner;
        this.json = json;
        tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        batchLock = new OrderBatchLock(batches, orderManager);
        orderTx = new TransactionTemplate(orderManager);
        orderTx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public ApprovalVO approve(
            String e, String s, String actor, String number, ApproveReq req, String key) {
        outside();
        keys(e, s, actor, number);
        if (req == null
                || req.version() == null
                || req.version() < 0
                || req.reason() == null
                || req.reason().isBlank()
                || req.reason().length() > 255
                || key == null
                || key.isBlank()
                || key.length() > 128) throw bad();
        String operation = FoodCommandFingerprint.hash("return-approval-key:v1", e, s, key),
                hash =
                        FoodCommandFingerprint.hash(
                                "return-approval:v1", actor, number, json.writeValueAsString(req));
        var source = read(() -> head(e, s, number, false));
        var paidReturn = paidReturn(source);
        if (paidReturn != null) return paid.approve(source, paidReturn, actor, req, operation, hash);
        var previous = read(() -> intent(e, s, number, false));
        if (previous != null) {
            if (!operation.equals(previous.getOperationKey())
                    || !hash.equals(previous.getRequestHash())) throw conflict();
            return execute(previous);
        }
        Runnable checksFirst =
                checkGuard == null ? null : () -> lockChecks(e, s, source);
        var row =
                read(() -> batchLock.hold(e, s, source.getBatchNo(), checksFirst, batch -> tx.execute(
                        status -> {
                            var current = head(e, s, number, true);
                            var frozen = BusinessReturnDocuments.read(current, json);
                            var prior = intent(e, s, number, false);
                            if (prior != null) {
                                if (!operation.equals(prior.getOperationKey())
                                        || !hash.equals(prior.getRequestHash())) throw conflict();
                                return prior;
                            }
                            if (!req.version().equals(current.getVersion())
                                    || !FnbReturn.BUSINESS_REQUESTED.equals(current.getStatus()))
                                throw conflict();
                            if (!batch.getBatchNo().equals(current.getBatchNo())) throw conflict();
                            if (req.replacementCartNo() != null) {
                                var cart =
                                        carts.selectOne(
                                                Wrappers.<FnbCheckCart>lambdaQuery()
                                                        .eq(FnbCheckCart::getEntityNo, e)
                                                        .eq(FnbCheckCart::getStoreNo, s)
                                                        .eq(
                                                                FnbCheckCart::getCartNo,
                                                                req.replacementCartNo()));
                                if (cart == null
                                        || !Objects.equals(batch.getCheckNo(), cart.getCheckNo())
                                        || req.replacementCartNo().equals(batch.getCartNo()))
                                    throw conflict();
                            }
                            var created = new FnbReturnAmendment();
                            created.setEntityNo(e);
                            created.setStoreNo(s);
                            created.setApprovalNo(BizKey.next("FAPR"));
                            created.setReturnNo(number);
                            created.setActorNo(actor);
                            created.setOperationKey(operation);
                            created.setRequestHash(hash);
                            created.setSourceHash(frozen.sourceHash());
                            created.setRequestSnapshot(json.writeValueAsString(req));
                            created.setReplacementCartNo(req.replacementCartNo());
                            created.setStatus(
                                    "HANDLED".equals(current.getKitchenStatus())
                                            ? "PREPARED"
                                            : FnbReturn.WAIT_KITCHEN);
                            stamp(created, actor);
                            if (intents.insert(created) != 1) throw conflict();
                            current.setStatus(FnbReturn.APPROVAL_PENDING);
                            current.setApprovalRef(created.getApprovalNo());
                            current.setUpdatedBy(actor);
                            if (returns.updateById(current) != 1) throw conflict();
                            return created;
                        })));
        return execute(row);
    }

    @Override
    public ApprovalVO get(String e, String s, String actor, String number) {
        outside();
        keys(e, s, actor, number);
        var row = read(() -> intent(e, s, number, true));
        try {
            return execute(row);
        } catch (BizException stuck) {
            // 读的时候顺便往下做一步；做不成也要能看到停在哪，才能续做或撤回
            var frozen = read(() -> paidReturn(head(e, s, number, false)));
            if (frozen == null) throw stuck;
            return paid.view(read(() -> intent(e, s, number, true)), frozen);
        }
    }

    @Override
    public ApprovalVO retryRefund(String e, String s, String actor, String number, String key) {
        outside();
        keys(e, s, actor, number);
        if (key == null || key.isBlank() || key.length() > 128) throw bad();
        var source = read(() -> head(e, s, number, false));
        var frozen = paidReturn(source);
        if (frozen == null) throw conflict();
        return paid.retry(source, frozen, actor,
                FoodCommandFingerprint.hash("return-refund-retry-key:v1", e, s, number, key));
    }

    private void lockChecks(String e, String s, FnbReturn row) {
        var frozen = BusinessReturnDocuments.read(row, json);
        checkGuard.lockDishChecks(e, s, row.getBatchNo(),
                frozen.items().stream().map(i -> i.foodLineNo()).distinct().toList(),
                BusinessReturnDocuments.portionNos(frozen));
    }

    /** 这张退菜要退钱时回它的冻结内容；没收过钱的、以及旧的顾客售后回空 */
    private Frozen paidReturn(FnbReturn row) {
        if (!FnbReturn.NOT_REQUESTED.equals(row.getFinancialStatus())) return null;
        var frozen = BusinessReturnDocuments.read(row, json);
        if (frozen.refund() == null) return null;
        if (paid == null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        return frozen;
    }

    private ApprovalVO execute(FnbReturnAmendment initial) {
        String e = initial.getEntityNo(), s = initial.getStoreNo(), number = initial.getReturnNo();
        var row = read(() -> head(e, s, number, false));
        var paidReturn = paidReturn(row);
        if (paidReturn != null) return paid.execute(initial, paidReturn);
        if ("CONFIRMED".equals(initial.getStatus())) return view(initial);
        if (!"HANDLED".equals(row.getKitchenStatus())) return view(initial);
        try {
            if (checkGuard != null)
                guarded(
                        () -> {
                            lockChecks(e, s, row);
                            checkGuard.invalidateBatchShares(
                                    e,
                                    s,
                                    row.getBatchNo(),
                                    initial.getActorNo(),
                                    "RETURN_APPROVAL");
                            return null;
                        });
            var batch = read(() -> batch(e, s, row.getBatchNo()));
            var binding =
                    read(
                            () ->
                                    bindings.selectOne(
                                            Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                                                    .eq(FnbCoreOrderBinding::getEntityNo, e)
                                                    .eq(
                                                            FnbCoreOrderBinding::getBatchNo,
                                                            row.getBatchNo())
                                                    .eq(FnbCoreOrderBinding::getStatus, "BOUND")));
            if (binding == null) {
                // 没有零售订单的后付堂食批次：不调零售改单，直接核准；应收到结帐时按核准的退菜扣。
                if (!unbilled(e, batch)) throw conflict();
                // 核准在交易库，和批次不在同一个事务：前一次保证中途断掉也有人补，后一次保证补做看得到这张
                if (stock != null) stock.changed(batch);
                var approved = guarded(() -> {
                    var current = intent(e, s, number, true);
                    if ("CONFIRMED".equals(current.getStatus())) return current;
                    current.setStatus("CONFIRMED");
                    current.setUpdatedBy(initial.getActorNo());
                    if (intents.updateById(current) != 1) throw conflict();
                    var original = head(e, s, number, true);
                    original.setStatus("APPROVED");
                    original.setUpdatedBy(initial.getActorNo());
                    if (returns.updateById(original) != 1) throw conflict();
                    OrderChangeEvents.publish(outbox, original, "RETURN_APPROVED", number,
                            Objects.requireNonNullElse(original.getVersion(), 0L), List.of());
                    if (checkGuard != null)
                        checkGuard.invalidateBatchShares(e, s, row.getBatchNo(), initial.getActorNo(),
                                "RETURN_CONFIRMED");
                    return current;
                });
                if (stock != null) {
                    stock.changed(batch);
                    stock.sync(batch);
                }
                return view(approved);
            }
            var ref =
                    new Reference(
                            new Scope("MAIN", e, s),
                            new PricingSourceRef(
                                    "FOOD",
                                    "CART",
                                    batch.getCartNo(),
                                    batch.getCartVersion(),
                                    null,
                                    null),
                            binding.getPaymentRootNo(),
                            binding.getStoreOrderNo());
            var provider = provider();
            String ownerKey = "RETURN_APPROVAL_V1:" + initial.getApprovalNo();
            var known = provider.query(ref, initial.getActorNo(), ownerKey);
            IndustryOrderAmendmentPort.Command command;
            if (initial.getCommandSnapshot() == null) {
                var evidence = sources.get(ref, number);
                var req = json.readValue(initial.getRequestSnapshot(), ApproveReq.class);
                command =
                        new IndustryOrderAmendmentPort.Command(
                                ref,
                                initial.getActorNo(),
                                known.subOrderVersion(),
                                number,
                                evidence.sourceHash(),
                                evidence.lines(),
                                req.reason(),
                                initial.getReplacementCartNo());
                final var frozen = command;
                write(
                        () -> {
                            var current = intent(e, s, number, true);
                            if (current.getCommandSnapshot() == null) {
                                current.setCommandSnapshot(json.writeValueAsString(frozen));
                                current.setStatus("PREPARED");
                                current.setUpdatedBy(initial.getActorNo());
                                if (intents.updateById(current) != 1) throw conflict();
                            }
                            return null;
                        });
                command =
                        read(
                                () ->
                                        json.readValue(
                                                intent(e, s, number, true).getCommandSnapshot(),
                                                IndustryOrderAmendmentPort.Command.class));
            } else
                command =
                        json.readValue(
                                initial.getCommandSnapshot(),
                                IndustryOrderAmendmentPort.Command.class);
            var receipt =
                    "NOT_STARTED".equals(known.status())
                            ? provider.amend(command, ownerKey)
                            : known;
            if (receipt == null || !ref.equals(receipt.reference())) throw conflict();
            final var confirmed = receipt;
            var completed =
                    guarded(
                            () -> {
                                var current = intent(e, s, number, true);
                                current.setReceiptSnapshot(json.writeValueAsString(confirmed));
                                current.setStatus(confirmed.pending() ? "UNKNOWN" : "CONFIRMED");
                                current.setUpdatedBy(initial.getActorNo());
                                if (intents.updateById(current) != 1) throw conflict();
                                var original = head(e, s, number, true);
                                original.setStatus(
                                        confirmed.pending() ? FnbReturn.APPROVAL_UNKNOWN : "APPROVED");
                                original.setUpdatedBy(initial.getActorNo());
                                if (returns.updateById(original) != 1) throw conflict();
                                if (!confirmed.pending())
                                    OrderChangeEvents.publish(outbox, original, "RETURN_APPROVED", number,
                                            Objects.requireNonNullElse(original.getVersion(), 0L), List.of());
                                if (checkGuard != null)
                                    checkGuard.invalidateBatchShares(
                                            e,
                                            s,
                                            row.getBatchNo(),
                                            initial.getActorNo(),
                                            "RETURN_CONFIRMED");
                                return current;
                            });
            return view(completed);
        } catch (RuntimeException unknown) {
            write(
                    () -> {
                        var current = intent(e, s, number, true);
                        if (!"CONFIRMED".equals(current.getStatus())) {
                            current.setStatus("UNKNOWN");
                            current.setUpdatedBy(initial.getActorNo());
                            intents.updateById(current);
                        }
                        return null;
                    });
            throw unknown;
        }
    }

    @Override
    public ApprovalVO linkReplacement(
            String e, String s, String actor, String number, ReplacementReq req, String key) {
        outside();
        keys(e, s, actor, number);
        if (req == null
                || req.version() == null
                || req.reason() == null
                || req.reason().isBlank()
                || req.reason().length() > 255
                || key == null
                || key.isBlank()
                || key.length() > 128) throw bad();
        keys(req.replacementBatchNo());
        String operation = FoodCommandFingerprint.hash("return-replace-key:v1", e, s, key),
                hash =
                        FoodCommandFingerprint.hash(
                                "return-replace:v1", actor, number, json.writeValueAsString(req));
        // 退菜单的批次号不会变：锁外先读出来，按「原批次、新批次」的顺序锁，再开审批自己的事务
        var originalBatchNo = read(() -> head(e, s, number, false)).getBatchNo();
        return read(() -> batchLock.hold(e, s, originalBatchNo, null, old -> batchLock.hold(e, s,
                req.replacementBatchNo(), null, replacement -> tx.execute(status -> {
                    var intent = intent(e, s, number, true);
                    if (intent.getReplacementKey() != null) {
                        if (!operation.equals(intent.getReplacementKey())
                                || !hash.equals(intent.getReplacementHash())) throw conflict();
                        return view(intent);
                    }
                    if (!"CONFIRMED".equals(intent.getStatus())
                            || !req.version().equals(intent.getVersion())) throw conflict();
                    var original = head(e, s, number, true);
                    if (!old.getBatchNo().equals(original.getBatchNo())) throw conflict();
                    if (old.getBatchNo().equals(replacement.getBatchNo())
                            || !Objects.equals(old.getCheckNo(), replacement.getCheckNo())
                            || !"ACCEPTED".equals(replacement.getStatus())
                            || replacement.getAcceptedAt() == null
                            || intent.getReplacementCartNo() != null
                                    && !intent.getReplacementCartNo()
                                            .equals(replacement.getCartNo())) throw conflict();
                    var binding =
                            bindings.selectOne(
                                    Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                                            .eq(FnbCoreOrderBinding::getEntityNo, e)
                                            .eq(
                                                    FnbCoreOrderBinding::getBatchNo,
                                                    replacement.getBatchNo())
                                            .eq(FnbCoreOrderBinding::getStatus, "BOUND"));
                    // 新的一批没有零售单时只记批次号，零售单号留空
                    if (binding == null ? !unbilled(e, replacement) : binding.getPaymentRootNo() == null)
                        throw conflict();
                    intent.setReplacementBatchNo(replacement.getBatchNo());
                    intent.setReplacementOrderNo(binding == null ? null : binding.getPaymentRootNo());
                    intent.setReplacementKey(operation);
                    intent.setReplacementHash(hash);
                    intent.setUpdatedBy(actor);
                    if (intents.updateById(intent) != 1) throw conflict();
                    return view(intent);
                }))));
    }

    @Override
    public Report recover(int limit) {
        outside();
        if (limit < 1 || limit > 200) throw bad();
        var rows =
                read(
                        () ->
                                intents.selectList(
                                        Wrappers.<FnbReturnAmendment>lambdaQuery()
                                                .in(
                                                        FnbReturnAmendment::getStatus,
                                                        List.of(
                                                                FnbReturn.WAIT_KITCHEN,
                                                                "PREPARED",
                                                                "UNKNOWN"))
                                                .orderByAsc(FnbReturnAmendment::getUpdatedAt)
                                                .last("LIMIT " + limit)));
        int completed = 0;
        for (var row : rows) {
            ApprovalVO result;
            try {
                result = execute(row);
            } catch (RuntimeException unresolved) {
                recoveryLog.failed(row.getApprovalNo(), unresolved);
                continue;
            }
            if (result.pending()) {
                recoveryLog.pending(row.getApprovalNo(), result.status());
            } else {
                completed++;
                recoveryLog.resolved(row.getApprovalNo());
            }
        }
        return new Report(completed, rows.size() - completed);
    }

    private ApprovalVO view(FnbReturnAmendment row) {
        var receipt =
                row.getReceiptSnapshot() == null
                        ? null
                        : json.readValue(
                                row.getReceiptSnapshot(), IndustryOrderAmendmentPort.Receipt.class);
        boolean confirmed =
                "CONFIRMED".equals(row.getStatus())
                        && receipt != null
                        && !receipt.pending()
                        && "CONFIRMED".equals(receipt.status());
        return new ApprovalVO(
                row.getApprovalNo(),
                row.getReturnNo(),
                row.getVersion(),
                row.getStatus(),
                !confirmed,
                confirmed,
                receipt,
                row.getReplacementBatchNo(),
                row.getReplacementOrderNo(),
                null);
    }

    private FnbReturnAmendment intent(String e, String s, String n, boolean required) {
        var row =
                intents.selectOne(
                        Wrappers.<FnbReturnAmendment>lambdaQuery()
                                .eq(FnbReturnAmendment::getEntityNo, e)
                                .eq(FnbReturnAmendment::getStoreNo, s)
                                .eq(FnbReturnAmendment::getReturnNo, n)
                                .last(required ? "FOR UPDATE" : ""));
        if (row == null && required) throw missing();
        return row;
    }

    private FnbReturn head(String e, String s, String n, boolean lock) {
        var row =
                returns.selectOne(
                        Wrappers.<FnbReturn>lambdaQuery()
                                .eq(FnbReturn::getEntityNo, e)
                                .eq(FnbReturn::getStoreNo, s)
                                .eq(FnbReturn::getReturnNo, n)
                                .last(lock ? "FOR UPDATE" : ""));
        if (row == null) throw missing();
        return row;
    }

    private FnbOrderBatch batch(String e, String s, String n) {
        var row =
                batches.selectOne(
                        Wrappers.<FnbOrderBatch>lambdaQuery()
                                .eq(FnbOrderBatch::getEntityNo, e)
                                .eq(FnbOrderBatch::getStoreNo, s)
                                .eq(FnbOrderBatch::getBatchNo, n));
        if (row == null) throw missing();
        return row;
    }

    private boolean unbilled(String e, FnbOrderBatch batch) {
        return "POSTPAY".equals(batch.getPayMode()) && "DINE_IN".equals(batch.getFulfillment())
                && batch.getCheckNo() != null
                && read(() -> bindings.selectCount(Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                        .eq(FnbCoreOrderBinding::getEntityNo, e)
                        .eq(FnbCoreOrderBinding::getBatchNo, batch.getBatchNo()))) == 0;
    }

    private IndustryOrderAmendmentPort provider() {
        var ps = owner.orderedStream().limit(2).toList();
        if (ps.size() != 1) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        return ps.getFirst();
    }

    private static void stamp(FnbReturnAmendment row, String actor) {
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        row.setCreatedAt(LocalDateTime.now());
        row.setUpdatedAt(row.getCreatedAt());
        row.setVersion(0L);
    }

    private static void keys(String... keys) {
        for (var key : keys) if (key == null || key.isBlank() || key.length() > 32) throw bad();
    }

    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Return approval cannot join a caller transaction");
    }

    private static <T> T read(Supplier<T> work) {
        return DataScopeContext.executeWithoutScope(work);
    }

    private <T> T write(Supplier<T> work) {
        return read(() -> tx.execute(s -> work.get()));
    }

    /** 作废预点单上的平分方案要先锁预点单：外层开行业事务拿锁，里层写交易库，里层先提交。 */
    private <T> T guarded(Supplier<T> work) {
        return read(() -> orderTx.execute(locked -> tx.execute(s -> work.get())));
    }

    private static BizException bad() {
        return BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }

    private static BizException missing() {
        return BizException.of(ErrorCode.NOT_FOUND);
    }
}

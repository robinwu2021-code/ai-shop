package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ApprovalVO;
import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ApproveReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.Frozen;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnAmendment;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodReturnAmendmentMapper;
import ai.neargo.shop.food.policy.BusinessReturnDocuments;
import ai.neargo.shop.food.service.support.ReturnRefundRecords.Attempt;
import ai.neargo.shop.food.service.support.ReturnRefundRecords.Progress;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Command;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Line;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Release;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.View;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 付过钱的退菜批准之后怎么走（TDD-餐饮付款后退菜退款 §2）：落审批意图 → 厨房停做或报损 → 没做的放回库存 → 退款 → 定案。
 *
 * <p>每一步做完都记在意图上，中断了由 {@code recover} 从断的那步接着走；退款用审批号当请求键，重发不会退第二次。
 * 有一部分退不成的停在 {@link ReturnRefundRecords#REFUND_FAILED}，等店员补退，不自动重试。
 */
public final class PaidReturnApproval {
    private static final Logger log = LoggerFactory.getLogger(PaidReturnApproval.class);
    private static final String CONFIRMED = "CONFIRMED";

    private final FoodReturnAmendmentMapper intents;
    private final ReturnMapper returns;
    private final OrderBatchMapper batches;
    private final ReturnKitchenSettlement kitchen;
    private final PaidBatchRefunds paid;
    private final Supplier<IndustryOrderRefundPort> refunds;
    private final ReturnRefundRecords records;
    private final KitchenStops stops;
    private final ObjectMapper json;
    private final OrderBatchLock batchLock;
    private final TransactionTemplate tx;
    private OutboxPublisher outbox;
    private BatchStock stock;
    private UndeliveredReturns undelivered;

    /** 单库：订单表与本模块的表同一个事务管理器。 */
    public PaidReturnApproval(FoodReturnAmendmentMapper intents, ReturnMapper returns, ReturnItemMapper returnItems,
            OrderBatchMapper batches, ReturnKitchenSettlement kitchen, PaidBatchRefunds paid,
            Supplier<IndustryOrderRefundPort> refunds, ObjectMapper json, PlatformTransactionManager manager) {
        this(intents, returns, returnItems, batches, kitchen, paid, refunds, json, manager, manager);
    }

    /** @param orderManager 批次、预点单所在库（行业库）的事务管理器；{@code manager} 是本模块表所在库（交易库）的 */
    public PaidReturnApproval(FoodReturnAmendmentMapper intents, ReturnMapper returns, ReturnItemMapper returnItems,
            OrderBatchMapper batches, ReturnKitchenSettlement kitchen, PaidBatchRefunds paid,
            Supplier<IndustryOrderRefundPort> refunds, ObjectMapper json, PlatformTransactionManager manager,
            PlatformTransactionManager orderManager) {
        this.intents = intents;
        this.returns = returns;
        this.batches = batches;
        this.kitchen = kitchen;
        this.paid = paid;
        this.refunds = refunds;
        this.records = new ReturnRefundRecords(intents, json);
        this.stops = new KitchenStops(returns, returnItems, records, json);
        this.json = json;
        batchLock = new OrderBatchLock(batches, orderManager);
        tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 没有零售单的批次，停做的数量由它放回 */
    public PaidReturnApproval withStock(BatchStock stock) {
        this.stock = stock;
        return this;
    }

    /** 后付单收款之后退的，剩下的交完零售那张点菜单才能完成 */
    public PaidReturnApproval withUndelivered(UndeliveredReturns undelivered) {
        this.undelivered = undelivered;
        return this;
    }

    public PaidReturnApproval withEvents(OutboxPublisher publisher) {
        outbox = publisher;
        return this;
    }

    public ApprovalVO approve(FnbReturn source, Frozen frozen, String actor, ApproveReq req, String operation,
            String hash) {
        String e = source.getEntityNo(), s = source.getStoreNo(), number = source.getReturnNo();
        // 换菜是改应收的做法；钱收过了就退这道、另下一单
        if (req.replacementCartNo() != null) throw bad();
        var known = records.intent(e, s, number, false);
        if (known == null || reopened(known, operation)) {
            // 先问一次能不能退：额度不够就不要让厨房先停了菜
            paid.priced(batch(e, s, source.getBatchNo()), actor, frozen.refund());
        }
        var intent = sql(() -> batchLock.hold(e, s, source.getBatchNo(), null, batch -> tx.execute(status -> {
            var row = head(e, s, number, true);
            var prior = records.intent(e, s, number, true);
            // 上次厨房没做成、停在批准中：再点一次同意就接着做，仍算第一次批的那个人
            if (prior != null && ReturnRefundRecords.stalled(row, prior) && req.version().equals(row.getVersion())) {
                return prior;
            }
            if (prior != null && !reopened(prior, operation)) {
                if (!operation.equals(prior.getOperationKey()) || !hash.equals(prior.getRequestHash())) {
                    throw conflict();
                }
                return prior;
            }
            if (!req.version().equals(row.getVersion())
                    || !FnbReturn.BUSINESS_REQUESTED.equals(row.getStatus())) throw conflict();
            var intentRow = prior == null ? created(row, frozen, actor) : prior;
            intentRow.setActorNo(actor);
            intentRow.setOperationKey(operation);
            intentRow.setRequestHash(hash);
            intentRow.setRequestSnapshot(json.writeValueAsString(req));
            intentRow.setStatus("HANDLED".equals(row.getKitchenStatus()) ? "PREPARED" : FnbReturn.WAIT_KITCHEN);
            save(intentRow, actor, prior == null);
            row.setStatus(FnbReturn.APPROVAL_PENDING);
            row.setApprovalRef(intentRow.getApprovalNo());
            save(row, actor);
            return intentRow;
        })));
        return execute(intent, frozen);
    }

    /** 上次没受理的可以重新批；同一个请求键是重放，不算重新批 */
    private static boolean reopened(FnbReturnAmendment prior, String operation) {
        return ReturnRefundRecords.REFUND_REFUSED.equals(prior.getStatus())
                && !operation.equals(prior.getOperationKey());
    }

    private static FnbReturnAmendment created(FnbReturn row, Frozen frozen, String actor) {
        var intent = new FnbReturnAmendment();
        intent.setEntityNo(row.getEntityNo());
        intent.setStoreNo(row.getStoreNo());
        intent.setApprovalNo(BizKey.next("FAPR"));
        intent.setReturnNo(row.getReturnNo());
        intent.setSourceHash(frozen.sourceHash());
        intent.setCreatedBy(actor);
        intent.setCreatedAt(LocalDateTime.now());
        intent.setVersion(0L);
        return intent;
    }

    /** 只看：已经有退款单、还没退成的问一次最新结果；不停菜、不放库存、不发起退款 */
    public ApprovalVO look(FnbReturnAmendment intent, Frozen frozen) {
        String e = intent.getEntityNo(), s = intent.getStoreNo();
        var progress = records.progress(intent);
        var last = progress.last();
        var known = last.view();
        if (known == null || IndustryOrderRefundPort.SUCCEEDED.equals(known.status())) return view(intent, frozen);
        try {
            var result = refunds.get().get(e, s, known.storeOrderNo(), known.refundNo());
            if (result.equals(known)) return view(intent, frozen);
            return finish(intent, frozen, last.key(), result, progress.stockReleased(), progress.told());
        } catch (RuntimeException unanswered) {
            log.warn("[food] 退菜 {} 没问到退款结果，照上次记的显示", intent.getReturnNo(), unanswered);
            return view(sql(() -> records.intent(e, s, intent.getReturnNo(), false)), frozen);
        }
    }

    /** 从意图上记的那一步接着走 */
    public ApprovalVO execute(FnbReturnAmendment intent, Frozen frozen) {
        if (List.of(CONFIRMED, ReturnRefundRecords.REFUND_REFUSED).contains(intent.getStatus())) {
            return view(intent, frozen);
        }
        String e = intent.getEntityNo(), s = intent.getStoreNo(), number = intent.getReturnNo();
        try {
            var req = json.readValue(intent.getRequestSnapshot(), ApproveReq.class);
            var row = sql(() -> head(e, s, number, false));
            if (!"HANDLED".equals(row.getKitchenStatus())) {
                kitchen.settle(row, frozen, intent.getActorNo(), intent.getApprovalNo(), req.reason(), stopped -> {
                    var current = records.intent(e, s, number, true);
                    records.stopped(current, stopped);
                    save(current, intent.getActorNo(), false);
                });
            }
            var progress = records.progress(records.intent(e, s, number, false));
            boolean released = progress.stockReleased() || release(row, frozen, intent.getApprovalNo());
            var last = progress.last();
            var result = refund(intent, frozen, last, req.reason());
            boolean told = progress.told() || IndustryOrderRefundPort.SUCCEEDED.equals(result.status())
                    && waive(row, frozen, intent.getActorNo());
            if (result.equals(last.view()) && released == progress.stockReleased() && told == progress.told())
                return view(intent, frozen);
            return finish(intent, frozen, last.key(), result, released, told);
        } catch (RuntimeException unknown) {
            tx(() -> {
                var current = records.intent(e, s, number, true);
                if (List.of(FnbReturn.WAIT_KITCHEN, "PREPARED").contains(current.getStatus())) {
                    current.setStatus("UNKNOWN");
                    save(current, intent.getActorNo(), false);
                }
                return null;
            });
            throw unknown;
        }
    }

    private View refund(FnbReturnAmendment intent, Frozen frozen, Attempt attempt, String reason) {
        String e = intent.getEntityNo(), s = intent.getStoreNo();
        var known = attempt.view();
        if (known != null) {
            boolean settled = IndustryOrderRefundPort.SUCCEEDED.equals(known.status());
            return settled ? known : refunds.get().get(e, s, known.storeOrderNo(), known.refundNo());
        }
        if (attempt.amountMinor() == null && PaidBatchRefunds.nothing(frozen.refund()))
            return new View(attempt.key(), frozen.refund().storeOrderNo(), IndustryOrderRefundPort.SUCCEEDED, 0, 0,
                    frozen.refund().currency(), List.of(), null, null);
        var lines = attempt.amountMinor() != null ? null : frozen.refund().lines().stream()
                .map(l -> new Line(l.orderItemId(), l.quantity())).toList();
        return refunds.get().refund(new Command(e, s, intent.getActorNo(), frozen.refund().storeOrderNo(), lines,
                attempt.amountMinor(), reason, attempt.key()));
    }

    private ApprovalVO finish(FnbReturnAmendment intent, Frozen frozen, String attemptKey, View result,
            boolean released, boolean told) {
        String e = intent.getEntityNo(), s = intent.getStoreNo(), number = intent.getReturnNo();
        boolean refused = IndustryOrderRefundPort.REFUSED.equals(result.status());
        var saved = tx(() -> {
            // 先锁退菜单再锁意图，与厨房处理、批准同一个顺序
            var row = head(e, s, number, true);
            var current = records.intent(e, s, number, true);
            if (CONFIRMED.equals(current.getStatus())) return current;
            var progress = records.progress(current);
            var attempts = new ArrayList<Attempt>();
            for (var attempt : progress.attempts()) {
                if (!attempt.key().equals(attemptKey)) attempts.add(attempt);
                else if (!refused) attempts.add(attempt.answered(result));
            }
            boolean stock = released || progress.stockReleased();
            boolean waived = told || progress.told();
            // 退款发出去的同时别人又补退了一次：以最后那次为准
            var last = refused || attempts.getLast().view() == null ? null : attempts.getLast().view().status();
            if (refused) {
                boolean first = attempts.isEmpty();
                if (first) attempts.add(new Attempt(current.getApprovalNo(), null, null));
                current.setStatus(first ? ReturnRefundRecords.REFUND_REFUSED : ReturnRefundRecords.REFUND_FAILED);
                row.setStatus(first ? FnbReturn.BUSINESS_REQUESTED : FnbReturn.APPROVAL_UNKNOWN);
            } else if (IndustryOrderRefundPort.SUCCEEDED.equals(last)) {
                current.setStatus(stock && waived ? CONFIRMED : "PREPARED");
                if (!"APPROVED".equals(row.getStatus())) {
                    OrderChangeEvents.publish(outbox, row, "RETURN_APPROVED", number, row.getVersion(), List.of());
                }
                row.setStatus("APPROVED");
            } else if (IndustryOrderRefundPort.FAILED.equals(last)) {
                current.setStatus(ReturnRefundRecords.REFUND_FAILED);
                row.setStatus(FnbReturn.APPROVAL_UNKNOWN);
            } else {
                current.setStatus("PREPARED");
                row.setStatus(FnbReturn.APPROVAL_PENDING);
            }
            records.progress(current, new Progress(attempts, stock, waived));
            save(current, intent.getActorNo(), false);
            save(row, intent.getActorNo());
            return current;
        });
        if (refused) throw PaidBatchRefunds.refused();
        return view(saved, frozen);
    }

    /** 放回库存失败不挡退款：记一笔，下次 {@code recover} 再放 */
    private boolean release(FnbReturn row, Frozen frozen, String approvalNo) {
        if (frozen.refund().stockOrderNo() == null) {
            if (stock == null) return true;
            var batch = batch(row.getEntityNo(), row.getStoreNo(), row.getBatchNo());
            stock.changed(batch);
            return stock.sync(batch);
        }
        var releases = cumulative(row);
        if (releases.isEmpty()) return true;
        try {
            refunds.get().releaseStock(row.getEntityNo(), row.getStoreNo(), frozen.refund().stockOrderNo(),
                    approvalNo, releases);
            return true;
        } catch (RuntimeException failure) {
            log.warn("[food] 退菜 {} 停做的数量没有放回库存，等补偿重放", row.getReturnNo(), failure);
            return false;
        }
    }

    /** 告诉零售退掉的份数不用再交；没报成不挡退款，下次 {@code recover} 接着报。先付单零售自己按已退的份数算，外送等送达 */
    private boolean waive(FnbReturn row, Frozen frozen, String actor) {
        String order = frozen.refund().stockOrderNo();
        if (undelivered == null || order == null) return true;
        try {
            var batch = batch(row.getEntityNo(), row.getStoreNo(), row.getBatchNo());
            if (!"POSTPAY".equals(batch.getPayMode()) || "DELIVERY".equals(batch.getFulfillment())) return true;
            var waived = undelivered.cumulative(batch);
            if (!waived.isEmpty())
                refunds.get().waive(row.getEntityNo(), row.getStoreNo(), order, actor, waived);
            return true;
        } catch (RuntimeException failure) {
            log.warn("[food] 退菜 {} 不用再交的份数没有报给零售，等补偿重放", row.getReturnNo(), failure);
            return false;
        }
    }

    /** 这批到目前为止每个组件累计停做多少：交易那边按累计数放，重发、乱序都不会多放 */
    private List<Release> cumulative(FnbReturn row) {
        return stops.cumulative(row.getEntityNo(), row.getStoreNo(), row.getBatchNo(), any -> true).entrySet().stream()
                .map(t -> new Release(t.getKey(), t.getValue())).toList();
    }

    /** 补退：先问一次上次的结果（可能已经自己退成了），还是失败才按没退成的金额再退一次 */
    public ApprovalVO retry(FnbReturn source, Frozen frozen, String actor, String requestKey) {
        String e = source.getEntityNo(), s = source.getStoreNo(), number = source.getReturnNo();
        var intent = records.intent(e, s, number, false);
        if (intent == null) throw conflict();
        String key = "R" + requestKey.substring(0, 62);
        if (records.progress(intent).attempts().stream().noneMatch(a -> key.equals(a.key()))) {
            var refreshed = execute(intent, frozen);
            if (!IndustryOrderRefundPort.FAILED.equals(refreshed.refund().status())) return refreshed;
            tx(() -> {
                var current = records.intent(e, s, number, true);
                var progress = records.progress(current);
                // 别人刚发起过补退：接着看那一次，不再叠一次
                if (!ReturnRefundRecords.REFUND_FAILED.equals(current.getStatus()) || progress.last().view() == null) {
                    return null;
                }
                var attempts = new ArrayList<>(progress.attempts());
                attempts.add(new Attempt(key, progress.last().view().failedMinor(), null));
                records.progress(current, new Progress(attempts, progress.stockReleased(), progress.waived()));
                current.setActorNo(actor);
                current.setStatus("PREPARED");
                save(current, actor, false);
                return null;
            });
        }
        return execute(records.intent(e, s, number, false), frozen);
    }

    public ApprovalVO view(FnbReturnAmendment row, Frozen frozen) {
        return new ApprovalVO(row.getApprovalNo(), row.getReturnNo(), row.getVersion(), row.getStatus(),
                !CONFIRMED.equals(row.getStatus()), false, null, null, null, records.view(row, frozen));
    }

    private void save(FnbReturnAmendment row, String actor, boolean insert) {
        row.setUpdatedBy(actor);
        row.setUpdatedAt(LocalDateTime.now());
        if ((insert ? intents.insert(row) : intents.updateById(row)) != 1) throw conflict();
    }

    private void save(FnbReturn row, String actor) {
        row.setUpdatedBy(actor);
        if (returns.updateById(row) != 1) throw conflict();
    }

    private FnbReturn head(String e, String s, String number, boolean lock) {
        return returns.selectOne(Wrappers.<FnbReturn>lambdaQuery()
                .eq(FnbReturn::getEntityNo, e)
                .eq(FnbReturn::getStoreNo, s)
                .eq(FnbReturn::getReturnNo, number)
                .last(lock ? "FOR UPDATE" : ""));
    }

    private FnbOrderBatch batch(String e, String s, String number) {
        return sql(() -> batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getEntityNo, e)
                .eq(FnbOrderBatch::getStoreNo, s)
                .eq(FnbOrderBatch::getBatchNo, number)));
    }

    private static <T> T sql(Supplier<T> body) {
        return DataScopeContext.executeWithoutScope(body);
    }

    private <T> T tx(Supplier<T> body) {
        return sql(() -> tx.execute(status -> body.get()));
    }

    private static BizException bad() {
        return BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}

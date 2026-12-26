package ai.neargo.shop.trade.order.aftersale;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.AfterCommit;
import ai.neargo.shop.job.RecoveryBatch;
import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.spi.trade.StatusNote;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.mapper.AfterSaleRefundMapper;
import ai.neargo.shop.trade.order.mapper.AfterSaleRefundMapper.Leg;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.RefundLedgerMapper;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.order.printing.service.OrderPrintFactService;
import ai.neargo.shop.trade.payment.OrderPaymentCodes.RefundKind;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 统一退款单替售后退的钱到账之后（TDD-售后退款走统一退款单 §2.5）：记份数、给售后收尾，提交后归还库存与券。
 *
 * <p>由 {@code StoreOrderSettlementService} 在落帐的同一个事务里调用，订单已锁。一张订单同时只有一张没了结的售后
 * （{@code ord_store_order.open_after_sale_no}），从它找到方案与各次退款，不扫退款表。
 */
@Component
public class AfterSaleRefundSettlement {

    private static final Logger log = LoggerFactory.getLogger(AfterSaleRefundSettlement.class);
    private static final long RETRY_MILLIS = 120_000;
    private static final int ERROR_LENGTH = 128;

    private final AfterSaleRefundMapper plans;
    private final AfterSaleMapper afterSales;
    private final StatusCasMapper orders;
    private final OrderItemMapper items;
    private final RefundLedgerMapper ledger;
    private final AfterSaleRefundCompletion completion;
    private final AfterSaleResourceReturn resources;
    private final ObjectProvider<OrderPrintFactService> printFacts;
    private final ObjectMapper json;
    private final PlatformTransactionManager manager;
    private final TransactionTemplate independent;

    public AfterSaleRefundSettlement(AfterSaleRefundMapper plans, AfterSaleMapper afterSales, StatusCasMapper orders,
            OrderItemMapper items, RefundLedgerMapper ledger, AfterSaleRefundCompletion completion,
            AfterSaleResourceReturn resources, ObjectProvider<OrderPrintFactService> printFacts, ObjectMapper json,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager) {
        this.plans = plans;
        this.afterSales = afterSales;
        this.orders = orders;
        this.items = items;
        this.ledger = ledger;
        this.completion = completion;
        this.resources = resources;
        this.printFacts = printFacts;
        this.json = json;
        this.manager = manager;
        this.independent = new TransactionTemplate(manager);
        this.independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.independent.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 这张订单有没有售后正等着统一退款单把钱退成 */
    public boolean waitingCash(OrdSubOrder order) {
        return waiting(order) != null;
    }

    /** 这笔退款是不是售后发起的：是的话，库存与到账事件归售后，不走门店退款那一套 */
    public boolean owns(OrdSubOrder order, String refundNo) {
        var row = waiting(order);
        return row != null && legs(row).stream().anyMatch(leg -> Objects.equals(leg.refundNo(), refundNo));
    }

    /** 钱退够了就给售后收尾；还差的、已经收过尾的什么也不做 */
    public void settle(OrdSubOrder order) {
        var row = waiting(order);
        if (row == null) {
            return;
        }
        var plan = json.readValue(row.payload(), AfterSaleRefundPlan.class);
        var paid = legs(row).stream().filter(leg -> AfterSaleRefundMapper.DONE.equals(leg.state())).toList();
        if (paid.stream().mapToLong(Leg::amountMinor).sum() < plan.cashMinor()) {
            return;
        }
        var afterSale = unscoped(() -> afterSales.selectOne(Wrappers.<OrdAfterSale>lambdaQuery()
                .eq(OrdAfterSale::getAfterSaleNo, row.afterSaleNo())));
        finish(row, plan, paid, afterSale, order);
    }

    private void finish(AfterSaleRefundMapper.Row row, AfterSaleRefundPlan plan, List<Leg> paid,
            OrdAfterSale afterSale, OrdSubOrder order) {
        long now = System.currentTimeMillis();
        for (var line : plan.plan().lines()) {
            // 钱已经退出去了，份数记不上也不能让退款流水回滚；留给人工核对
            if (unscoped(() -> ledger.addItemRefund(line.itemId(), line.qty(), line.amountMinor())) != 1) {
                log.error("[after-sale] {} 已退款，订单 {} 的行 {} 记不上已退 {} 件，待人工", row.afterSaleNo(),
                        order.getStoreOrderNo(), line.itemId(), line.qty());
            }
        }
        if (!paid.isEmpty()) {
            afterSale.setRefundPaymentNo(paid.getLast().refundNo());
        }
        boolean cash = plan.cashMinor() > 0;
        // 有现金的，订单已由落帐转成已退款；没有现金可退的（零元单）由这里转
        boolean full = cash ? OrdSubOrder.REFUNDED.equals(order.getStatus()) : nothingLeft(order);
        completion.complete(afterSale, order, new AfterSaleRefundCompletion.Refunded(plan.cashMinor(), now, full,
                full && !cash, settledLabel(cash, paid), OrderLogAction.ORDER_CASH_FULLY_REFUNDED.note()));
        printFacts.ifAvailable(facts -> facts.recordControl(
                plan.payGroupNo() != null ? plan.payGroupNo() : order.getStoreOrderNo(), order.getStoreOrderNo(),
                "REFUND_CONFIRMED", "REFUND:" + AfterSaleRefundPlan.planNo(row.afterSaleNo()),
                Instant.ofEpochMilli(now)));
        unscoped(() -> plans.cashDone(row.id(), now));
        AfterCommit.runOutsideTransaction("售后归还库存与券 " + row.afterSaleNo(), manager,
                () -> returnResources(AfterSaleRefundPlan.planNo(row.afterSaleNo())));
    }

    /** 买家在时间线上看得到这句 */
    private static StatusNote settledLabel(boolean cash, List<Leg> paid) {
        if (!cash) return OrderLogAction.ZERO_CASH_REFUND_SETTLED.note();
        boolean inHand = paid.stream().allMatch(leg -> RefundKind.CASH.equals(leg.kind()));
        return (inHand ? OrderLogAction.CASH_REFUNDED : OrderLogAction.REFUND_ARRIVED).note();
    }

    private boolean nothingLeft(OrdSubOrder order) {
        long refunded = order.getRefundedMinor() == null ? 0 : order.getRefundedMinor();
        return refunded >= order.getPayAmount() && unscoped(() -> items.selectList(Wrappers.<OrdItem>lambdaQuery()
                .eq(OrdItem::getStoreOrderNo, order.getStoreOrderNo()))).stream()
                .allMatch(i -> i.getQty().equals(i.getRefundedQty()));
    }

    /** 补偿：钱退了、库存或券还没归还的接着做 */
    public RecoveryBatch.Tally recoverResources(int limit) {
        var due = unscoped(() -> plans.resourcesDue(System.currentTimeMillis(), limit));
        return RecoveryBatch.run(due, row -> returnResources(AfterSaleRefundPlan.planNo(row.afterSaleNo())),
                (row, e) -> log.warn("[after-sale] {} 归还库存或券没做成", row.afterSaleNo(), e));
    }

    /** 归还与「做完了」同一个事务；做不成只记原因，过两分钟再来 */
    private RecoveryBatch.Outcome returnResources(String planNo) {
        try {
            return independent.execute(tx -> {
                var row = unscoped(() -> plans.lock(planNo));
                if (row == null || !AfterSaleRefundMapper.WAITING_RESOURCES.equals(row.state())) {
                    return RecoveryBatch.Outcome.SKIPPED;
                }
                var plan = json.readValue(row.payload(), AfterSaleRefundPlan.class);
                if (!plan.restoreNeeds().isEmpty() && !resources.restoreStock(new AfterSaleResourceReturn.Goods(planNo,
                        plan.payGroupNo(), row.storeOrderNo(), plan.stockAuthority(), plan.restoreNeeds(),
                        plan.plan().allocationReleaseTargets()))) {
                    postpone(row.id(), "STOCK_RESTORE_PENDING");
                    return RecoveryBatch.Outcome.PENDING;
                }
                if (plan.payGroupNo() != null) {
                    resources.returnCouponsIfGroupClosed(plan.payGroupNo());
                }
                unscoped(() -> plans.resourcesDone(row.id()));
                return RecoveryBatch.Outcome.DONE;
            });
        } catch (RuntimeException failure) {
            log.warn("[after-sale] {} 已退款，归还库存或券没做成，稍后重试", planNo, failure);
            var row = unscoped(() -> plans.find(planNo));
            postpone(row.id(), failure instanceof IllegalStateException && failure.getMessage() != null
                    ? failure.getMessage() : "RESOURCE_RECOVERY_FAILED");
            return RecoveryBatch.Outcome.FAILED;
        }
    }

    private void postpone(long id, String error) {
        long now = System.currentTimeMillis();
        String code = error.substring(0, Math.min(error.length(), ERROR_LENGTH));
        unscoped(() -> plans.resourcesFailed(id, code, now + RETRY_MILLIS, now));
    }

    private AfterSaleRefundMapper.Row waiting(OrdSubOrder order) {
        String afterSaleNo = unscoped(() -> orders.openAfterSaleNo(order.getStoreOrderNo()));
        if (afterSaleNo == null) {
            return null;
        }
        var row = unscoped(() -> plans.find(AfterSaleRefundPlan.planNo(afterSaleNo)));
        return row != null && AfterSaleRefundMapper.WAITING_CASH.equals(row.state()) ? row : null;
    }

    private List<Leg> legs(AfterSaleRefundMapper.Row row) {
        return row.attempts() == 0 ? List.of()
                : unscoped(() -> plans.legs(AfterSaleRefundPlan.refundNos(row.afterSaleNo(), row.attempts())));
    }

    private static <T> T unscoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }
}

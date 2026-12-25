package ai.neargo.shop.trade.order.projection;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.AfterCommit;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort.Batch;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort.Share;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort.Status;
import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.spi.trade.StatusNote;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.order.mapper.DineBatchMapper;
import ai.neargo.shop.trade.order.mapper.DineBatchMapper.Bill;
import ai.neargo.shop.trade.order.mapper.DineBatchMapper.Unpaid;
import ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.transition.Aggregate;
import ai.neargo.shop.trade.order.transition.TransitionLog;
import ai.neargo.shop.trade.order.transition.impl.StatusLogStore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 先吃后付的点菜单什么时候算已付（零售-先吃后付点菜单改查询 §2–§4）。一批菜可以拆到两桌各自结帐，所以要整批都收清：
 * 收到过钱记 PAID，一分没收（整桌作废、菜全退光）记 CANCELLED，没收完的不动。只改显示用的 {@code pay_state}，
 * 不动 {@code status}，库存预留不受影响。
 *
 * <p>付清时在提交后处理；漏掉的由 {@link StoreOrderProjectionJob} 补扫。
 */
@Component
public class DineBatchPayStates {

    private static final Logger log = LoggerFactory.getLogger(DineBatchPayStates.class);
    private static final Duration SWEEP_BUDGET = Duration.ofSeconds(20);

    private final DineBatchMapper mapper;
    private final DineBatchCollections collections;
    private final TransitionLog logs;
    private final TransactionTemplate writes;

    public DineBatchPayStates(DineBatchMapper mapper, DineBatchCollections collections, OrderStatusLogMapper logs,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager) {
        this.mapper = mapper;
        this.collections = collections;
        this.logs = new StatusLogStore(logs);
        this.writes = new TransactionTemplate(manager);
    }

    /** 该改成什么、为什么 */
    record Decision(Unpaid order, String payState, StatusNote note) {
        boolean paid() {
            return OrdOrder.PAID.equals(payState);
        }
    }

    boolean available() {
        return collections.available();
    }

    /** 收款事务里调：餐饮可能在别的进程，等提交后再问；问不到不影响收款 */
    void afterBillPaid(String billNo) {
        AfterCommit.runOutsideTransaction("点菜单并入结帐单 " + billNo, writes.getTransactionManager(),
                () -> DataScopeContext.executeWithoutScope(() -> {
                    var orders = mapper.unpaidOf(billNo);
                    if (orders.isEmpty()) return null;
                    if (available()) decide(orders).forEach(this::apply);
                    else log.warn("[dine-batch] 结帐单 {} 已付清，餐饮没有装配，{} 张点菜单仍记未付", billNo, orders.size());
                    return null;
                }));
    }

    /**
     * 按编号往后补扫一段还记着未付的点菜单：付清那一刻漏了的、整桌作废或菜全退光的（没有结帐单会来通知）。
     *
     * @param afterId   上一段扫到的编号；从头扫给 0
     * @param fixFrom   这之后下的单直接改；更早的只统计，除非 {@code fixOld}
     */
    Sweep sweep(long afterId, LocalDateTime fixFrom, boolean fixOld) {
        return DataScopeContext.executeWithoutScope(() -> {
            var orders = mapper.unpaidAfter(afterId, IndustryBatchCollectionPort.MAX_BATCHES);
            var result = new Sweep();
            // 不满一段就是扫到底了，下一轮从头；真没付的单也只占它那一段的名额
            if (orders.size() == IndustryBatchCollectionPort.MAX_BATCHES) result.next = orders.getLast().id();
            long deadline = System.nanoTime() + SWEEP_BUDGET.toNanos();
            for (var store : orders.stream().collect(Collectors.groupingBy(o -> List.of(o.entityNo(), o.storeNo()),
                    LinkedHashMap::new, Collectors.toList())).values()) {
                // 餐饮慢或不通时不占满整轮；没轮到的店等下一遍
                if (System.nanoTime() > deadline) break;
                try {
                    for (var decision : decide(store)) {
                        if (fixOld || !decision.order().createdAt().isBefore(fixFrom)) result.fixed(decision, apply(decision));
                        else result.old(decision);
                    }
                } catch (RuntimeException e) {
                    result.failedStores++;
                    log.warn("[dine-batch] 门店 {} 的点菜单这一轮没扫成，下一遍再来", store.getFirst().storeNo(), e);
                }
            }
            return result;
        });
    }

    /** 一段补扫的结果 */
    static final class Sweep {
        /** 下一段从哪里开始，0 = 扫到底了 */
        long next;
        int paid;
        int cancelled;
        /** 太早的单，只统计：会改成已付、已取消的各几张 */
        int oldPaid;
        int oldCancelled;
        int failedStores;

        private void fixed(Decision decision, boolean changed) {
            if (!changed) return;
            if (decision.paid()) paid++;
            else cancelled++;
        }

        private void old(Decision decision) {
            if (decision.paid()) oldPaid++;
            else oldCancelled++;
        }
    }

    /** @param orders 同一家门店的点菜单 */
    List<Decision> decide(List<Unpaid> orders) {
        var store = orders.getFirst();
        var batches = collections.ask(store.entityNo(), store.storeNo(), orders.stream().map(Unpaid::batchNo).toList());
        var paidBills = collections.paidBills(batches.values());
        // 餐饮不认得的批次（后付外带）只会由一张结帐单收，看那张付清没有
        var others = orders.stream().filter(o -> !batches.containsKey(o.batchNo())).map(Unpaid::storeOrderNo).toList();
        Map<String, List<String>> otherBills = others.isEmpty() ? Map.of() : mapper.paidBillsOf(others).stream()
                .collect(Collectors.groupingBy(Bill::batchOrderNo,
                        Collectors.mapping(Bill::billNo, Collectors.toList())));
        var result = new ArrayList<Decision>();
        for (var order : orders) {
            var batch = batches.get(order.batchNo());
            if (batch == null) {
                var bills = otherBills.get(order.storeOrderNo());
                if (bills != null) result.add(paid(order, bills));
            } else if (batch.concluded(paidBills::contains)) {
                result.add(batch.collectedMinor(paidBills::contains) > 0 ? paid(order, billsOf(batch, paidBills))
                        : new Decision(order, OrdOrder.CANCELLED, uncollected(batch)));
            }
        }
        return result;
    }

    /** 重复处理时只有第一次改得到，状态日志也就只写一次 */
    boolean apply(Decision decision) {
        var order = decision.order();
        return Boolean.TRUE.equals(writes.execute(tx -> {
            if (mapper.conclude(order.storeOrderNo(), decision.payState()) != 1) return false;
            logs.append(new TransitionLog.Entry(Aggregate.ORDER, order.storeOrderNo(), order.storeOrderNo(),
                    decision.paid() ? "DINE_BATCH_PAID" : "DINE_BATCH_CANCELLED", order.status(), order.status(),
                    Actor.SYSTEM, null, decision.note()));
            return true;
        }));
    }

    private static List<String> billsOf(Batch batch, Set<String> paidBills) {
        return batch.shares().stream().filter(s -> s.storeOrderNo() != null
                        && (s.status() == Status.SETTLED || paidBills.contains(s.storeOrderNo())))
                .map(Share::storeOrderNo).distinct().toList();
    }

    private static Decision paid(Unpaid order, List<String> bills) {
        var all = OrderLogAction.DINE_BILL_MERGED.note(String.join("、", bills));
        return new Decision(order, OrdOrder.PAID, all.label().length() <= StatusLogStore.LABEL_WIDTH ? all
                : OrderLogAction.DINE_BILLS_MERGED.note(bills.getFirst(), bills.size()));
    }

    private static StatusNote uncollected(Batch batch) {
        var statuses = batch.shares().stream().map(Share::status).collect(Collectors.toSet());
        if (statuses.contains(Status.WRITTEN_OFF)) return OrderLogAction.DINE_BILL_WRITTEN_OFF.note();
        return (statuses.equals(Set.of(Status.NOTHING_DUE)) ? OrderLogAction.DINE_BILL_ALL_RETURNED
                : OrderLogAction.DINE_BILL_COMPLIMENTARY).note();
    }
}

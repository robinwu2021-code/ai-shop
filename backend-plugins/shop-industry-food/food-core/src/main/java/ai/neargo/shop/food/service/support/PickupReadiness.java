package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.food.entity.FnbKitchenEvent;
import ai.neargo.shop.food.entity.FnbKitchenTask;
import ai.neargo.shop.food.entity.FnbKitchenTicket;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderComponent;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTicketMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * 一张外带单现在能不能叫顾客来取（TDD-餐饮外带叫号与播报改用收件箱 §2.4）。只读，按出品与退菜的当前状态重算，
 * 所以事件重投、先后颠倒都得同一个答案。
 */
public final class PickupReadiness {
    public enum State { READY, NOT_READY, COLLECTED, CANCELLED }

    /** 出品一侧，都在行业库 */
    public record Kitchen(KitchenTicketMapper tickets, KitchenTaskMapper tasks, KitchenEventMapper events) { }

    /** 点了什么、退了什么；退菜在交易库，不联表 */
    public record Ordered(OrderLineMapper lines, OrderComponentMapper components, ReturnItemMapper returns) { }

    private final Kitchen kitchen;
    private final Ordered ordered;
    private final Predicate<FnbOrderBatch> writtenOff;

    /** @param writtenOff 没收到钱、已经作废的 */
    public PickupReadiness(Kitchen kitchen, Ordered ordered, Predicate<FnbOrderBatch> writtenOff) {
        this.kitchen = kitchen;
        this.ordered = ordered;
        this.writtenOff = writtenOff;
    }

    public State of(FnbOrderBatch batch) {
        return DataScopeContext.executeWithoutScope(() -> evaluate(batch));
    }

    private State evaluate(FnbOrderBatch batch) {
        if (!"ACCEPTED".equals(batch.getStatus()) || writtenOff.test(batch)) return State.CANCELLED;
        String entity = batch.getEntityNo();
        var lines = ordered.lines().selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                        .eq(FnbOrderLine::getEntityNo, entity).eq(FnbOrderLine::getBatchNo, batch.getBatchNo()))
                .stream().collect(Collectors.toMap(FnbOrderLine::getFoodLineNo, Function.identity()));
        if (lines.isEmpty()) return State.NOT_READY;
        var kept = kept(entity, lines);
        if (kept.values().stream().allMatch(qty -> qty.signum() == 0)) return State.CANCELLED;
        var tickets = kitchen.tickets().selectList(Wrappers.<FnbKitchenTicket>lambdaQuery()
                        .eq(FnbKitchenTicket::getEntityNo, entity)
                        .eq(FnbKitchenTicket::getBatchNo, batch.getBatchNo()))
                .stream().collect(Collectors.toMap(FnbKitchenTicket::getTicketNo, FnbKitchenTicket::getKind));
        if (tickets.isEmpty()) return State.NOT_READY;
        var tasks = kitchen.tasks().selectList(Wrappers.<FnbKitchenTask>lambdaQuery()
                .eq(FnbKitchenTask::getEntityNo, entity).in(FnbKitchenTask::getTicketNo, tickets.keySet()));
        if (tasks.isEmpty()) return State.NOT_READY;
        var components = ordered.components().selectList(Wrappers.<FnbOrderComponent>lambdaQuery()
                        .eq(FnbOrderComponent::getEntityNo, entity)
                        .in(FnbOrderComponent::getFoodLineNo, lines.keySet()))
                .stream().collect(Collectors.toMap(FnbOrderComponent::getComponentNo, FnbOrderComponent::getQty));
        var made = new Made(tasks.stream().filter(t -> "REMAKE".equals(tickets.get(t.getTicketNo())))
                .collect(Collectors.groupingBy(FnbKitchenTask::getTaskPartKey)), readyLosses(entity, tasks));
        boolean wanted = false, ready = true, collected = true;
        for (var task : tasks) {
            if (!"MAKE".equals(tickets.get(task.getTicketNo()))) continue;
            var line = lines.get(task.getFoodLineNo());
            BigDecimal whole = task.getComponentNo() == null ? line.getQty() : components.get(task.getComponentNo());
            // 停做已经从任务上扣掉；厨房开单前就取消的、做好后退掉的，任务上看不出，按这行还剩几份折算
            BigDecimal need = task.getQty().subtract(task.getVoidQty()).min(whole
                    .multiply(kept.get(line.getFoodLineNo())).divide(line.getQty(), 6, RoundingMode.DOWN));
            if (need.signum() <= 0) continue;
            wanted = true;
            ready &= made.ready(task).compareTo(need) >= 0;
            collected &= made.served(task).compareTo(need) >= 0;
        }
        if (!wanted) return State.CANCELLED;
        return collected ? State.COLLECTED : ready ? State.READY : State.NOT_READY;
    }

    /** 每行退菜后还剩几份 */
    private Map<String, BigDecimal> kept(String entity, Map<String, FnbOrderLine> lines) {
        var gone = new HashMap<String, BigDecimal>();
        ordered.returns().cancelledMainQtys(entity, lines.keySet())
                .forEach(r -> gone.merge(r.foodLineNo(), r.qty(), BigDecimal::add));
        ordered.returns().lossMainQtys(entity, lines.keySet())
                .forEach(r -> gone.merge(r.foodLineNo(), r.qty(), BigDecimal::add));
        var kept = new HashMap<String, BigDecimal>();
        lines.forEach((no, line) -> kept.put(no,
                line.getQty().subtract(gone.getOrDefault(no, BigDecimal.ZERO)).max(BigDecimal.ZERO)));
        return kept;
    }

    private Map<String, BigDecimal> readyLosses(String entity, List<FnbKitchenTask> tasks) {
        var losses = new HashMap<String, BigDecimal>();
        kitchen.events().selectList(Wrappers.<FnbKitchenEvent>lambdaQuery()
                        .eq(FnbKitchenEvent::getEntityNo, entity)
                        .in(FnbKitchenEvent::getTaskNo, tasks.stream().map(FnbKitchenTask::getTaskNo).toList())
                        .eq(FnbKitchenEvent::getAction, "LOSS"))
                .forEach(e -> losses.merge(e.getTaskNo(),
                        e.getReadyLossQty() == null ? e.getQty() : e.getReadyLossQty(), BigDecimal::add));
        return losses;
    }

    /** 连同补做的一起算：补做的任务记着它补的是哪一个，补做的还可以再补 */
    private record Made(Map<String, List<FnbKitchenTask>> remakes, Map<String, BigDecimal> losses) {
        BigDecimal ready(FnbKitchenTask task) {
            return sum(task, t -> t.getReadyQty().subtract(losses.getOrDefault(t.getTaskNo(), BigDecimal.ZERO)));
        }

        BigDecimal served(FnbKitchenTask task) {
            return sum(task, FnbKitchenTask::getServedQty);
        }

        private BigDecimal sum(FnbKitchenTask task, Function<FnbKitchenTask, BigDecimal> qty) {
            return remakes.getOrDefault(task.getTaskNo(), List.of()).stream().map(t -> sum(t, qty))
                    .reduce(qty.apply(task), BigDecimal::add);
        }
    }
}

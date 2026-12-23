package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.KitchenReturnContracts.HandleReq;
import ai.neargo.shop.food.dto.KitchenReturnContracts.HandledVO;
import ai.neargo.shop.food.dto.KitchenReturnContracts.ItemVO;
import ai.neargo.shop.food.dto.KitchenReturnContracts.ReturnKitchenVO;
import ai.neargo.shop.food.entity.FnbReturnAction;
import ai.neargo.shop.food.entity.FnbCoreLineAllocation;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderComponent;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnItem;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnActionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreLineAllocationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTicketMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.policy.KitchenQuantityPolicy;
import ai.neargo.shop.food.service.KitchenReturnService;
import ai.neargo.shop.food.service.KitchenTaskService;

import ai.neargo.shop.food.service.support.ReturnKitchenClaims;
import ai.neargo.shop.food.service.support.ReturnKitchenClaims.Act;
import ai.neargo.shop.food.service.support.ReturnKitchenClaims.Plan;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 店员、厨房处理退菜：批次锁让它和出品进度排队；退菜单与出品任务不在一个库，先后次序见 {@link ReturnKitchenClaims}。 */
public class KitchenReturnServiceImpl implements KitchenReturnService {
    private final ReturnMapper returns;
    private final ReturnItemMapper items;
    private final OrderLineMapper lines;
    private final CoreLineAllocationMapper allocations;
    private final ReturnActionMapper actions;
    private final KitchenTaskService kitchen;
    private final KitchenTicketMapper tickets;
    private final OrderComponentMapper components;
    private final ObjectMapper json;
    private final ReturnKitchenClaims claims;

    /** 单库：订单表与本模块的表同一个事务管理器。 */
    public KitchenReturnServiceImpl(
            ReturnMapper returns,
            ReturnItemMapper items,
            OrderBatchMapper batches,
            OrderLineMapper lines,
            CoreLineAllocationMapper allocations,
            ReturnActionMapper actions,
            KitchenTaskService kitchen,
            ObjectMapper json,
            PlatformTransactionManager manager,
            KitchenTicketMapper tickets,
            OrderComponentMapper components) {
        this(returns, items, batches, lines, allocations, actions, kitchen, json, manager, tickets, components,
                manager);
    }

    /** @param orderManager 批次、预点单所在库（行业库）的事务管理器；{@code manager} 是本模块表所在库（交易库）的 */
    public KitchenReturnServiceImpl(
            ReturnMapper returns,
            ReturnItemMapper items,
            OrderBatchMapper batches,
            OrderLineMapper lines,
            CoreLineAllocationMapper allocations,
            ReturnActionMapper actions,
            KitchenTaskService kitchen,
            ObjectMapper json,
            PlatformTransactionManager manager,
            KitchenTicketMapper tickets,
            OrderComponentMapper components,
            PlatformTransactionManager orderManager) {
        this.returns = returns;
        this.items = items;
        this.lines = lines;
        this.allocations = allocations;
        this.actions = actions;
        this.kitchen = kitchen;
        this.tickets = tickets;
        this.components = components;
        this.json = json;
        claims = new ReturnKitchenClaims(returns, items, batches, actions, () -> kitchen, manager, orderManager);
    }

    /** 恢复作业：认领后久没定案的收尾。 */
    public int recover(Duration grace, int limit) {
        return claims.recover(LocalDateTime.now().minus(grace), limit);
    }

    @Override
    public ReturnKitchenVO get(String entity, String store, String number) {
        id(entity);
        id(store);
        id(number);
        return DataScopeContext.executeWithoutScope(
                () -> {
                    var row = head(entity, store, number, false);
                    return new ReturnKitchenVO(
                            number,
                            row.getBatchNo(),
                            row.getKitchenStatus(),
                            row.getVersion(),
                            items(entity, number).stream()
                                    .map(
                                            i ->
                                                    new ItemVO(
                                                            i.getReturnItemNo(),
                                                            i.getFoodLineNo(),
                                                            i.getComponentNo(),
                                                            i.getQty(),
                                                            i.getKitchenDisposition()))
                                    .toList());
                });
    }

    @Override
    public HandledVO handle(
            String entity, String store, String actor, String number, HandleReq req, String key) {
        id(entity);
        id(store);
        id(actor);
        id(number);
        if (key == null
                || key.isBlank()
                || key.length() > 128
                || req == null
                || req.version() == null
                || req.version() < 0
                || req.version() == Long.MAX_VALUE
                || req.decisions() == null
                || req.decisions().isEmpty()
                || req.decisions().size() > 1000
                || req.reason() == null
                || req.reason().isBlank()
                || req.reason().length() > 255) throw bad();
        var desired = new HashMap<String, String>();
        for (var d : req.decisions()) {
            if (d == null) throw bad();
            id(d.returnItemNo());
            if (d.disposition() == null
                    || !Set.of("CANCEL", "LOSS", "KEEP", "COMP", "GIFT").contains(d.disposition())
                    || desired.put(d.returnItemNo(), d.disposition()) != null) throw bad();
        }
        String request =
                FoodCommandFingerprint.hash("return-kitchen-key:v1", entity, store, number, key);
        String hash =
                FoodCommandFingerprint.hash(
                        "return-kitchen-command:v1",
                        number,
                        actor,
                        req.version().toString(),
                        req.reason(),
                        json.writeValueAsString(new TreeMap<>(desired)));
        // 退菜单的批次号不会变：锁外先读出来，由下单模块锁批次，锁里开退菜自己的事务
        var initial = DataScopeContext.executeWithoutScope(() -> head(entity, store, number, false));
        claims.resolve(initial);
        var prior = DataScopeContext.executeWithoutScope(() -> replay(entity, store, actor, number, request, hash));
        if (prior != null) return prior;
        var handled = claims.handle(initial, new ReturnKitchenClaims.Request(actor, request, hash, req.reason()),
                (row, batch) -> plan(row, batch, req, desired));
        return new HandledVO(handled.getOperationNo(), number, "HANDLED");
    }

    private HandledVO replay(
            String entity, String store, String actor, String number, String request, String hash) {
        var prior =
                actions.selectList(
                        Wrappers.<FnbReturnAction>lambdaQuery()
                                .eq(FnbReturnAction::getEntityNo, entity)
                                .eq(FnbReturnAction::getStoreNo, store)
                                .eq(FnbReturnAction::getReturnNo, number)
                                .eq(FnbReturnAction::getRequestNo, request));
        if (prior.isEmpty()) return null;
        var original = prior.getFirst();
        if (!actor.equals(original.getOperatorNo()) || !hash.equals(original.getRequestHash()))
            throw conflict();
        return new HandledVO(original.getOperationNo(), number, "HANDLED");
    }

    private Plan plan(FnbReturn row, FnbOrderBatch batch, HandleReq req, Map<String, String> desired) {
        String entity = row.getEntityNo(), store = row.getStoreNo(), number = row.getReturnNo();
        if (!req.version().equals(row.getVersion())
                || !"PENDING".equals(row.getKitchenStatus())
                || Set.of("CANCELLED", "REJECTED", FnbReturn.CANCEL_PENDING)
                        .contains(row.getStatus())) throw conflict();
        var acts = new ArrayList<Act>();
        var dispositions = new LinkedHashMap<String, String>();
        var source = items(entity, number);
        if (source.isEmpty() || source.size() != desired.size())
            throw bad();
        var queue =
                kitchen.queue(entity, store, null, batch.getBatchNo());
        for (var item : source) {
            var decision = desired.get(item.getReturnItemNo());
            if (decision == null) throw bad();
            var line =
                    lines.selectOne(
                            Wrappers.<FnbOrderLine>lambdaQuery()
                                    .eq(
                                            FnbOrderLine::getEntityNo,
                                            entity)
                                    .eq(
                                            FnbOrderLine::getBatchNo,
                                            batch.getBatchNo())
                                    .eq(
                                            FnbOrderLine::getFoodLineNo,
                                            item.getFoodLineNo()));
            if (line == null) throw conflict();
            FnbOrderComponent returnedComponent = null;
            if (item.getComponentNo() != null) {
                returnedComponent =
                        components.selectOne(
                                Wrappers
                                        .<FnbOrderComponent>
                                                lambdaQuery()
                                        .eq(
                                                FnbOrderComponent
                                                        ::getEntityNo,
                                                entity)
                                        .eq(
                                                FnbOrderComponent
                                                        ::getFoodLineNo,
                                                line.getFoodLineNo())
                                        .eq(
                                                FnbOrderComponent
                                                        ::getComponentNo,
                                                item.getComponentNo()));
                if (returnedComponent == null) throw conflict();
            }
            final FnbOrderComponent selectedComponent =
                    returnedComponent;
            BigDecimal originalQty =
                    returnedComponent == null
                            ? line.getQty()
                            : returnedComponent.getQty();
            KitchenQuantityPolicy.positive(item.getQty());
            // 未付的后付堂食没有零售订单，退菜行上就没有行分配的引用：这时只按批次行（或组件）的数量核对。
                var allocation = item.getCoreLineAllocationRef() == null ? null :
                        allocations.selectOne(
                            Wrappers
                                    .<FnbCoreLineAllocation>
                                            lambdaQuery()
                                    .eq(
                                            FnbCoreLineAllocation
                                                    ::getEntityNo,
                                            entity)
                                    .eq(
                                            FnbCoreLineAllocation
                                                    ::getAllocationNo,
                                            item
                                                    .getCoreLineAllocationRef())
                                    .eq(
                                            FnbCoreLineAllocation
                                                    ::getFoodLineNo,
                                            item.getFoodLineNo()));
            if (item.getCoreLineAllocationRef() == null
                        ? item.getQty().compareTo(originalQty) > 0
                        : allocation == null
                                || item.getQty().compareTo(allocation.getQty()) > 0
                                || allocation.getQty().compareTo(originalQty) != 0
                                || selectedComponent != null
                                        && !selectedComponent
                                                .getSourceComponentRef()
                                                .equals(allocation
                                                        .getSourceComponentRef()))
                    throw conflict();
            var targets =
                    queue.stream()
                            .filter(
                                    t ->
                                            "MAKE"
                                                            .equals(
                                                                    t
                                                                            .ticketKind())
                                                    && item.getFoodLineNo()
                                                            .equals(
                                                                    t
                                                                            .foodLineNo())
                                                    && (selectedComponent
                                                                    == null
                                                            || selectedComponent
                                                                    .getComponentNo()
                                                                    .equals(
                                                                            t
                                                                                    .componentNo())))
                            .toList();
            if ("CANCEL".equals(decision)
                    && selectedComponent == null) {
                BigDecimal priorCancelled =
                        items.cancelledMainQty(
                                entity, line.getFoodLineNo());
                if (priorCancelled == null)
                    priorCancelled = BigDecimal.ZERO;
                if (priorCancelled
                                .add(item.getQty())
                                .compareTo(line.getQty())
                        > 0) throw conflict();
            }
            if ("LOSS".equals(decision) && targets.isEmpty())
                throw conflict();
            // KEEP is an explicit operational choice, not a conclusion
            // drawn from the financial case.
            if (Set.of("CANCEL", "LOSS").contains(decision))
                for (var task : targets) {
                    BigDecimal sourceQty = line.getQty();
                    if (task.componentNo() != null) {
                        var component =
                                components.selectOne(
                                        Wrappers
                                                .<FnbOrderComponent>
                                                        lambdaQuery()
                                                .eq(
                                                        FnbOrderComponent
                                                                ::getEntityNo,
                                                        entity)
                                                .eq(
                                                        FnbOrderComponent
                                                                ::getFoodLineNo,
                                                        line
                                                                .getFoodLineNo())
                                                .eq(
                                                        FnbOrderComponent
                                                                ::getComponentNo,
                                                        task
                                                                .componentNo()));
                        if (component == null) throw conflict();
                        sourceQty = component.getQty();
                    }
                    BigDecimal quantity =
                            quantity(
                                    item.getQty(),
                                    sourceQty,
                                    originalQty);
                    acts.add(
                            new Act(
                                    item.getFoodLineNo(),
                                    task,
                                    "CANCEL".equals(decision) ? "VOID" : "RETURN_DISPOSE",
                                    quantity));
                }
            dispositions.put(item.getReturnItemNo(), decision);
        }
        return new Plan(dispositions, acts);
    }

    public static BigDecimal quantity(BigDecimal returning, BigDecimal target, BigDecimal line) {
        KitchenQuantityPolicy.positive(returning);
        KitchenQuantityPolicy.positive(target);
        KitchenQuantityPolicy.positive(line);
        try {
            BigDecimal result =
                    returning.multiply(target).divide(line, 6, RoundingMode.UNNECESSARY);
            KitchenQuantityPolicy.positive(result);
            return result;
        } catch (ArithmeticException unsupportedPrecision) {
            throw conflict();
        }
    }

    private FnbReturn head(String entity, String store, String number, boolean lock) {
        var row =
                returns.selectOne(
                        Wrappers.<FnbReturn>lambdaQuery()
                                .eq(FnbReturn::getEntityNo, entity)
                                .eq(FnbReturn::getStoreNo, store)
                                .eq(FnbReturn::getReturnNo, number)
                                .last(lock ? "FOR UPDATE" : ""));
        if (row == null) throw missing();
        return row;
    }

    private List<FnbReturnItem> items(String entity, String number) {
        return items.selectList(
                Wrappers.<FnbReturnItem>lambdaQuery()
                        .eq(FnbReturnItem::getEntityNo, entity)
                        .eq(FnbReturnItem::getReturnNo, number)
                        .orderByAsc(FnbReturnItem::getReturnItemNo));
    }

    private static void id(String value) {
        if (value == null || value.isBlank() || value.length() > 32 || !value.equals(value.trim()))
            throw bad();
    }

    private static BizException bad() {
        return BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static BizException missing() {
        return BizException.of(ErrorCode.NOT_FOUND);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}

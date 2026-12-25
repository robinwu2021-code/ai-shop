package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.KitchenContracts.TaskActionReq;
import ai.neargo.shop.food.dto.KitchenContracts.TaskVO;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnAction;
import ai.neargo.shop.food.entity.FnbReturnItem;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnActionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.service.KitchenTaskService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 退菜的厨房处理跨两个库：退菜单在交易库，出品任务在行业库。一律按「认领 → 厨房 → 定案」走：
 *
 * <ol>
 *   <li>批次锁里先把打算怎么处理写在退菜单这边并提交（认领：处理记录的 {@code result_hash} 为空）；</li>
 *   <li>同一把批次锁里做厨房动作，行业库提交；</li>
 *   <li>放锁后定案：退菜单记「厨房已处理」。退钱、放回库存只认定案。</li>
 * </ol>
 *
 * <p>中途断了由 {@link #resolve} 收尾：拿到批次锁就说明上一次已经结束，厨房做过就补定案，没做过就撤掉认领。
 * 厨房动作在一个事务里，做过一条就是全做过。
 */
public final class ReturnKitchenClaims {
    static final String HANDLED = "HANDLED";
    private static final String RELEASED = "RELEASED";
    private static final Logger log = LoggerFactory.getLogger(ReturnKitchenClaims.class);

    /** 一次处理请求；{@code requestHash} 为空表示同键不比内容（批准付款退菜自己比过了）。 */
    public record Request(String actor, String requestNo, String requestHash, String reason) { }

    /** 一个出品任务要做的动作：{@code VOID} 停做、{@code RETURN_DISPOSE} 报损。 */
    public record Act(String foodLineNo, TaskVO task, String action, BigDecimal qty) { }

    /** 每行菜怎么处理（退菜明细号 → 处理方式）与要做的厨房动作。 */
    public record Plan(Map<String, String> dispositions, List<Act> acts) { }

    private final ReturnMapper returns;
    private final ReturnItemMapper items;
    private final ReturnActionMapper actions;
    private final Supplier<KitchenTaskService> kitchen;
    private final OrderBatchLock batchLock;
    private final TransactionTemplate write;

    /** @param orderManager 批次、出品任务所在库（行业库）的事务管理器；{@code manager} 是退菜单所在库（交易库）的 */
    public ReturnKitchenClaims(ReturnMapper returns, ReturnItemMapper items, OrderBatchMapper batches,
            ReturnActionMapper actions, Supplier<KitchenTaskService> kitchen, PlatformTransactionManager manager,
            PlatformTransactionManager orderManager) {
        this.returns = returns;
        this.items = items;
        this.actions = actions;
        this.kitchen = kitchen;
        batchLock = new OrderBatchLock(batches, orderManager);
        write = new TransactionTemplate(manager);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /**
     * 处理一张退菜。{@code planner} 在批次锁与退菜单行锁里、同一个交易事务中执行，可以顺便写自己的计划；
     * 返回空表示已经处理过、什么都不用做。
     *
     * @return 这次的处理记录；别人已经处理过时为空
     */
    public FnbReturnAction handle(FnbReturn source, Request request,
            BiFunction<FnbReturn, FnbOrderBatch, Plan> planner) {
        String entity = source.getEntityNo(), store = source.getStoreNo(), number = source.getReturnNo();
        resolve(source);
        FnbReturnAction claim;
        try {
            claim = sql(() -> hold(source, batch -> {
                var acts = new ArrayList<Act>();
                var made = write.execute(tx -> {
                    var row = head(entity, store, number, true);
                    var plan = planner.apply(row, batch);
                    if (plan == null) return null;
                    if (open(row) != null) throw conflict();
                    plan.dispositions().forEach((item, disposition) ->
                            disposition(entity, item, disposition, request.actor()));
                    var action = record(row, request);
                    acts.addAll(plan.acts());
                    if (acts.isEmpty()) finish(row, action);
                    return action;
                });
                perform(entity, store, number, batch.getBatchNo(), request, acts);
                return made;
            }));
        } catch (RuntimeException failure) {
            // 厨房那边可能已经提交、只是没收到回音：做过就补定案，没做过就撤掉认领，不挡下一次
            if (!resolvedQuietly(source)) throw failure;
            return replay(entity, store, number, request.requestNo());
        }
        if (claim != null && claim.getResultHash() == null) finish(source, claim);
        return claim;
    }

    /** 收掉没做完的认领。有认领且厨房确实做过时回 true。 */
    public boolean resolve(FnbReturn source) {
        String entity = source.getEntityNo(), store = source.getStoreNo(), number = source.getReturnNo();
        if (sql(() -> open(source)) == null) return false;
        return sql(() -> hold(source, batch -> {
            boolean performed = performed(source);
            return write.execute(tx -> {
                var row = head(entity, store, number, true);
                var claim = open(row);
                if (claim == null) return HANDLED.equals(row.getKitchenStatus());
                if (performed) finish(row, claim);
                else release(row, claim);
                return performed;
            });
        }));
    }

    /** 恢复作业：认领后久没定案的逐张收尾。一张失败不影响别的。 */
    public int recover(LocalDateTime before, int limit) {
        var stale = sql(() -> actions.selectList(Wrappers.<FnbReturnAction>lambdaQuery()
                .eq(FnbReturnAction::getAction, HANDLED)
                .isNull(FnbReturnAction::getResultHash)
                .lt(FnbReturnAction::getCreatedAt, before)
                .orderByAsc(FnbReturnAction::getUpdatedAt)
                .last("LIMIT " + limit)));
        int settled = 0;
        for (var claim : stale) {
            try {
                resolve(sql(() -> head(claim.getEntityNo(), claim.getStoreNo(), claim.getReturnNo(), false)));
                settled++;
            } catch (RuntimeException later) {
                log.warn("[food] 退菜 {} 的厨房处理没能收尾，下次再试", claim.getReturnNo(), later);
            }
        }
        return settled;
    }

    /** 拿着批次锁做完再放；厨房那边提交后要做的事等锁的连接还回去再跑。 */
    private <T> T hold(FnbReturn source, Function<FnbOrderBatch, T> work) {
        return CommitBoundary.run(() -> batchLock.hold(
                source.getEntityNo(), source.getStoreNo(), source.getBatchNo(), null, work));
    }

    private boolean resolvedQuietly(FnbReturn source) {
        try {
            return resolve(source);
        } catch (RuntimeException later) {
            log.warn("[food] 退菜 {} 的厨房处理没能收尾，交给恢复作业", source.getReturnNo(), later);
            return false;
        }
    }

    private void perform(String entity, String store, String number, String batch, Request request, List<Act> acts) {
        var touched = new HashSet<String>();
        for (var act : acts) {
            String taskNo = act.task().taskNo();
            long version = touched.add(taskNo) ? act.task().version() : kitchen.get().queue(entity, store, null, batch)
                    .stream().filter(t -> taskNo.equals(t.taskNo())).findFirst()
                    .orElseThrow(ReturnKitchenClaims::conflict).version();
            kitchen.get().returnAct(entity, store, request.actor(), taskNo,
                    new TaskActionReq(version, act.action(), act.qty(), request.reason()),
                    key(number, act.foodLineNo(), taskNo, act.action()));
        }
    }

    private boolean performed(FnbReturn row) {
        var foodLines = items.selectList(Wrappers.<FnbReturnItem>lambdaQuery()
                .eq(FnbReturnItem::getEntityNo, row.getEntityNo())
                .eq(FnbReturnItem::getReturnNo, row.getReturnNo())).stream()
                .map(FnbReturnItem::getFoodLineNo).distinct().toList();
        var keys = kitchen.get().queue(row.getEntityNo(), row.getStoreNo(), null, row.getBatchNo()).stream()
                .filter(t -> foodLines.contains(t.foodLineNo()))
                .flatMap(t -> Stream.of("VOID", "RETURN_DISPOSE")
                        .map(action -> key(row.getReturnNo(), t.foodLineNo(), t.taskNo(), action))).toList();
        return !keys.isEmpty() && kitchen.get().returnActed(row.getEntityNo(), row.getStoreNo(), keys);
    }

    /** 同一张退菜对同一个任务的同一种动作只会做一次，和是谁、第几次发起无关。 */
    private static String key(String number, String foodLineNo, String taskNo, String action) {
        return FoodCommandFingerprint.hash("return-task:v2", number, foodLineNo, taskNo, action);
    }

    /** 这张退菜单上没定案的认领；同一时刻最多一条（认领在退菜单行锁里写）。 */
    private FnbReturnAction open(FnbReturn row) {
        return actions.selectList(Wrappers.<FnbReturnAction>lambdaQuery()
                .eq(FnbReturnAction::getEntityNo, row.getEntityNo())
                .eq(FnbReturnAction::getStoreNo, row.getStoreNo())
                .eq(FnbReturnAction::getReturnNo, row.getReturnNo())
                .eq(FnbReturnAction::getAction, HANDLED)
                .isNull(FnbReturnAction::getResultHash)).stream()
                .filter(action -> action.getResultHash() == null).findFirst().orElse(null);
    }

    private FnbReturnAction replay(String entity, String store, String number, String requestNo) {
        return sql(() -> actions.selectList(Wrappers.<FnbReturnAction>lambdaQuery()
                .eq(FnbReturnAction::getEntityNo, entity)
                .eq(FnbReturnAction::getStoreNo, store)
                .eq(FnbReturnAction::getReturnNo, number)
                .eq(FnbReturnAction::getAction, HANDLED)
                .eq(FnbReturnAction::getRequestNo, requestNo))).stream().findFirst()
                .orElseThrow(ReturnKitchenClaims::conflict);
    }

    private FnbReturnAction record(FnbReturn row, Request request) {
        var now = LocalDateTime.now();
        var action = new FnbReturnAction();
        action.setTenantNo("MAIN");
        action.setEntityNo(row.getEntityNo());
        action.setStoreNo(row.getStoreNo());
        action.setOperationNo(BizKey.next("FACT"));
        action.setReturnNo(row.getReturnNo());
        action.setAction(HANDLED);
        action.setOperatorNo(request.actor());
        action.setRequestNo(request.requestNo());
        action.setRequestHash(request.requestHash());
        action.setReason(request.reason());
        action.setCreatedBy(request.actor());
        action.setUpdatedBy(request.actor());
        action.setCreatedAt(now);
        action.setUpdatedAt(now);
        action.setVersion(0L);
        action.setDeleted(0);
        actions.insert(action);
        return action;
    }

    private void disposition(String entity, String itemNo, String disposition, String actor) {
        if (items.update(null, Wrappers.<FnbReturnItem>lambdaUpdate()
                .eq(FnbReturnItem::getEntityNo, entity)
                .eq(FnbReturnItem::getReturnItemNo, itemNo)
                .set(FnbReturnItem::getKitchenDisposition, disposition)
                .set(FnbReturnItem::getUpdatedBy, actor)
                .set(FnbReturnItem::getUpdatedAt, LocalDateTime.now())
                .setSql("version=version+1")) != 1) throw conflict();
    }

    /** 定案；别的线程或恢复作业先定过了就什么都不做。 */
    private void finish(FnbReturn source, FnbReturnAction claim) {
        String result = FoodCommandFingerprint.hash(HANDLED, source.getReturnNo());
        sql(() -> write.execute(tx -> {
            var row = head(source.getEntityNo(), source.getStoreNo(), source.getReturnNo(), true);
            int closed = actions.update(null, Wrappers.<FnbReturnAction>lambdaUpdate()
                    .eq(FnbReturnAction::getOperationNo, claim.getOperationNo())
                    .isNull(FnbReturnAction::getResultHash)
                    .set(FnbReturnAction::getResultHash, result)
                    .set(FnbReturnAction::getUpdatedAt, LocalDateTime.now())
                    .setSql("version=version+1"));
            if (closed == 0) return null;
            // 只动厨房这几列，审批、退款的进度不碰
            if (returns.update(null, Wrappers.<FnbReturn>lambdaUpdate()
                    .eq(FnbReturn::getEntityNo, row.getEntityNo())
                    .eq(FnbReturn::getStoreNo, row.getStoreNo())
                    .eq(FnbReturn::getReturnNo, row.getReturnNo())
                    .eq(FnbReturn::getVersion, row.getVersion())
                    .set(FnbReturn::getKitchenStatus, HANDLED)
                    .set(FnbReturn::getUpdatedBy, claim.getOperatorNo())
                    .set(FnbReturn::getUpdatedAt, LocalDateTime.now())
                    .set(FnbReturn::getVersion, row.getVersion() + 1)) != 1) throw conflict();
            return null;
        }));
        claim.setResultHash(result);
    }

    /** 厨房没做成：处理方式退回默认的留用，算好的停做数量一并清掉，这张退菜可以重新处理。 */
    private void release(FnbReturn row, FnbReturnAction claim) {
        for (var item : items.selectList(Wrappers.<FnbReturnItem>lambdaQuery()
                .eq(FnbReturnItem::getEntityNo, row.getEntityNo())
                .eq(FnbReturnItem::getReturnNo, row.getReturnNo()))) {
            disposition(row.getEntityNo(), item.getReturnItemNo(), "KEEP", claim.getOperatorNo());
        }
        returns.clearPlannedStops(row.getEntityNo(), row.getReturnNo());
        // 撤掉的认领留痕；请求键换成操作号，同一个键可以再来
        if (actions.update(null, Wrappers.<FnbReturnAction>lambdaUpdate()
                .eq(FnbReturnAction::getOperationNo, claim.getOperationNo())
                .isNull(FnbReturnAction::getResultHash)
                .set(FnbReturnAction::getAction, RELEASED)
                .set(FnbReturnAction::getRequestNo, claim.getOperationNo())
                .set(FnbReturnAction::getResultHash, FoodCommandFingerprint.hash(RELEASED, row.getReturnNo()))
                .set(FnbReturnAction::getUpdatedAt, LocalDateTime.now())
                .setSql("version=version+1")) != 1) throw conflict();
    }

    private FnbReturn head(String entity, String store, String number, boolean lock) {
        var row = returns.selectOne(Wrappers.<FnbReturn>lambdaQuery()
                .eq(FnbReturn::getEntityNo, entity)
                .eq(FnbReturn::getStoreNo, store)
                .eq(FnbReturn::getReturnNo, number)
                .last(lock ? "FOR UPDATE" : ""));
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return row;
    }

    private static <T> T sql(Supplier<T> body) {
        return DataScopeContext.executeWithoutScope(body);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}

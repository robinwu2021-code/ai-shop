package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.service.DiningOrderService;
import ai.neargo.shop.observability.MdcTasks;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 店员按「再查一次」或取消开桌时：留下来的那张单用原请求向零售补查，和恢复任务同一段（TDD-餐饮结转查询与再查 §1.3）。 */
public final class CarryRecheck {
    private static final Logger LOG = LoggerFactory.getLogger(CarryRecheck.class);
    /** Pocket 读取 20 秒就放弃，要赶在它前面回 */
    private static final Duration WAIT = Duration.ofSeconds(8);
    private static final Duration LEASE = Duration.ofMinutes(2);
    /** 刚有人开始查的不重复查；再早的已经查过了，恢复任务没查清也会把租约留满两分钟，不能等它 */
    private static final Duration JUST_STARTED = Duration.ofSeconds(10);

    private final OrderBatchMapper batches;
    private final OrderRecoveryLease lease;
    private final Supplier<DiningOrderService> orders;
    private final Clock clock;
    private final Duration wait;

    public CarryRecheck(OrderBatchMapper batches, OrderRecoveryLease lease, Supplier<DiningOrderService> orders,
            Clock clock) {
        this(batches, lease, orders, clock, WAIT);
    }

    CarryRecheck(OrderBatchMapper batches, OrderRecoveryLease lease, Supplier<DiningOrderService> orders, Clock clock,
            Duration wait) {
        this.batches = batches;
        this.lease = lease;
        this.orders = orders;
        this.clock = clock;
        this.wait = wait;
    }

    /** @return 问到了没有；已经有结果的不用问，也算问到了 */
    public boolean check(String entity, String store, String batchNo) {
        return check(entity, store, batchNo, wait);
    }

    /** @param wait 这次最多等多久 */
    public boolean check(String entity, String store, String batchNo, Duration wait) {
        var batch = DataScopeContext.executeWithoutScope(() -> batches.selectOne(
                Wrappers.<FnbOrderBatch>lambdaQuery()
                        .eq(FnbOrderBatch::getTenantNo, "MAIN")
                        .eq(FnbOrderBatch::getEntityNo, entity)
                        .eq(FnbOrderBatch::getStoreNo, store)
                        .eq(FnbOrderBatch::getBatchNo, batchNo)));
        if (batch == null || !OrderRecoveryLease.ORDER_PENDING.contains(batch.getStatus())) return true;
        var now = UtcTime.now(clock);
        var until = now.plus(LEASE);
        if (!DataScopeContext.executeWithoutScope(() -> lease.claim(batch.getId(), entity, store,
                batch.getNextRecoveryAt(), OrderRecoveryLease.ORDER_PENDING,
                until.minus(JUST_STARTED), until))) return false;
        var answer = new CompletableFuture<Void>();
        // 等不到就先回；那次查询照样做完、照样落定
        Thread.ofVirtual().name("food-carry-check").start(MdcTasks.wrap(() -> {
            try {
                String status = OriginalOrderRecovery.recover(orders.get(), entity, store, batchNo);
                if (status != null && !OrderRecoveryLease.ORDER_PENDING.contains(status))
                    DataScopeContext.executeWithoutScope(() -> lease.finish(batch.getId(), entity, store, until,
                            OrderRecoveryLease.FINISHED));
                answer.complete(null);
            } catch (Throwable failure) {
                LOG.info("[food] 批次 {} 再查一次没有结果：{}", batchNo, failure.toString());
                answer.completeExceptionally(failure);
            }
        }));
        try {
            answer.get(wait.toMillis(), TimeUnit.MILLISECONDS);
            return true;
        } catch (ExecutionException | TimeoutException unanswered) {
            return false;
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}

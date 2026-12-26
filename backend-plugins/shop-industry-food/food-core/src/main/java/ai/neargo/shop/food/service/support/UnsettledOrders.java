package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 桌上还不知道送成没有的点菜：哪些帐单有，和当场补查一次。 */
public final class UnsettledOrders {
    private static final Logger LOG = LoggerFactory.getLogger(UnsettledOrders.class);
    /** 一桌全部批次合起来最多等这么久；等不到的那次在后台照样查完 */
    private static final Duration WAIT = Duration.ofSeconds(5);

    private final OrderBatchMapper batches;
    private final CarryRecheck recheck;
    private final Duration wait;

    public UnsettledOrders(OrderBatchMapper batches, CarryRecheck recheck) {
        this(batches, recheck, WAIT);
    }

    public UnsettledOrders(OrderBatchMapper batches, CarryRecheck recheck, Duration wait) {
        this.batches = batches;
        this.recheck = recheck;
        this.wait = wait;
    }

    /** 这几张后付帐单里，哪几张有没落定的点菜 */
    public Set<String> among(String entity, String store, Collection<String> checkNos) {
        if (checkNos.isEmpty()) return Set.of();
        return pending(entity, store, checkNos).stream().map(FnbOrderBatch::getCheckNo).collect(Collectors.toSet());
    }

    /** 逐批补查。要问零售，只能在事务外调；查不到、超时都不抛，由调用方重新读状态。 */
    public void recheck(String entity, String store, String checkNo) {
        long until = System.nanoTime() + wait.toNanos();
        for (var batch : pending(entity, store, List.of(checkNo))) {
            long left = until - System.nanoTime();
            if (left <= 0) return;
            try {
                recheck.check(entity, store, batch.getBatchNo(), Duration.ofNanos(left));
            } catch (RuntimeException failure) {
                LOG.warn("[food] 批次 {} 补查没做成", batch.getBatchNo(), failure);
            }
        }
    }

    private List<FnbOrderBatch> pending(String entity, String store, Collection<String> checkNos) {
        return DataScopeContext.executeWithoutScope(() -> batches.selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                .select(FnbOrderBatch::getBatchNo, FnbOrderBatch::getCheckNo)
                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .in(FnbOrderBatch::getCheckNo, checkNos)
                .eq(FnbOrderBatch::getPayMode, "POSTPAY")
                .in(FnbOrderBatch::getStatus, OrderRecoveryLease.ORDER_PENDING)
                .orderByAsc(FnbOrderBatch::getId)));
    }
}

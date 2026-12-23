package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.function.Function;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 下单模块：在批次表所在库的事务里锁住一个批次行，再做调用方自己的事。
 *
 * <p>退菜、结帐要拿批次行当排队的锁（同一批的退菜逐个算剩余可退数量），但它们只写自己模块的表。
 * 锁放在这里、由下单表的事务管理器开事务：调用方在 {@code work} 里另开自己模块的事务去写。
 * 批次在行业库：外层只锁不写、内层只写自己的表，内层先提交、外层再放锁，排队成立。
 * 单库时两个事务管理器是同一个，内层会并进外层，就是一个事务。
 */
public final class OrderBatchLock {
    private final OrderBatchMapper batches;
    private final TransactionTemplate tx;

    /** @param orderManager 批次表所在库的事务管理器 */
    public OrderBatchLock(OrderBatchMapper batches, PlatformTransactionManager orderManager) {
        this.batches = batches;
        this.tx = new TransactionTemplate(orderManager);
        // 等到锁之后读到的要是别人刚提交的，不能是开事务时的旧快照
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /**
     * 锁住批次行后执行 {@code work}。
     *
     * @param first 锁批次之前要先拿的锁（例如预点单）：保持「先预点单、后批次」的顺序，和下单那条路一致
     */
    public <T> T hold(String entity, String store, String batchNo, Runnable first, Function<FnbOrderBatch, T> work) {
        return tx.execute(status -> {
            if (first != null) first.run();
            var row = batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                    .eq(FnbOrderBatch::getTenantNo, "MAIN")
                    .eq(FnbOrderBatch::getEntityNo, entity)
                    .eq(FnbOrderBatch::getStoreNo, store)
                    .eq(FnbOrderBatch::getBatchNo, batchNo)
                    .last("FOR UPDATE"));
            if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
            return work.apply(row);
        });
    }
}

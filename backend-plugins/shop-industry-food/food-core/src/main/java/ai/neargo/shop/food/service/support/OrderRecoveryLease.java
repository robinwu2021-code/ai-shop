package ai.neargo.shop.food.service.support;

import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 下单模块：恢复作业在批次行上记的租约（{@code next_recovery_at}）。
 *
 * <p>认领、收回各是一句带条件的更新，在批次表所在库的事务里做。原来写在恢复作业里，
 * 和结帐单、退菜单的租约放在同一个类；搬到这里后恢复作业不再直接写下单的表。
 */
public final class OrderRecoveryLease {
    /** 还没落定、要接着查的批次状态 */
    public static final List<String> ORDER_PENDING =
            List.of("PREPARED", "PLACING", "UNKNOWN", FnbReturn.CANCEL_PENDING);
    /** 查完了，不再到期 */
    public static final LocalDateTime FINISHED = LocalDateTime.of(9999, 12, 31, 23, 59, 59);

    private final OrderBatchMapper batches;
    private final TransactionTemplate tx;

    /** @param orderManager 批次表所在库的事务管理器 */
    public OrderRecoveryLease(OrderBatchMapper batches, PlatformTransactionManager orderManager) {
        this.batches = batches;
        this.tx = new TransactionTemplate(orderManager);
    }

    /** 按扫描时读到的租约做比较交换；不比版本、也不推版本。 */
    public boolean claim(long id, String entity, String store, LocalDateTime due, List<String> pending,
            LocalDateTime now, LocalDateTime lease) {
        return Boolean.TRUE.equals(tx.execute(status -> batches.update(null, Wrappers.<FnbOrderBatch>lambdaUpdate()
                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                .eq(FnbOrderBatch::getId, id)
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .isNull(due == null, FnbOrderBatch::getNextRecoveryAt)
                .eq(due != null, FnbOrderBatch::getNextRecoveryAt, due)
                .in(FnbOrderBatch::getStatus, pending)
                .and(q -> q.isNull(FnbOrderBatch::getNextRecoveryAt).or().le(FnbOrderBatch::getNextRecoveryAt, now))
                .set(FnbOrderBatch::getNextRecoveryAt, lease)) == 1));
    }

    /** 收回自己的租约，记成 {@code finished}；只是记账，不推业务版本。 */
    public boolean finish(long id, String entity, String store, LocalDateTime lease, LocalDateTime finished) {
        return Boolean.TRUE.equals(tx.execute(status -> batches.update(null, Wrappers.<FnbOrderBatch>lambdaUpdate()
                .eq(FnbOrderBatch::getId, id)
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                .eq(FnbOrderBatch::getStoreNo, store)
                .eq(FnbOrderBatch::getNextRecoveryAt, lease)
                .set(FnbOrderBatch::getNextRecoveryAt, finished)) == 1));
    }
}

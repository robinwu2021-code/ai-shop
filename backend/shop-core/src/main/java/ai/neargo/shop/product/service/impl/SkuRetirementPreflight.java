package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.product.mapper.ProductMappers.StockLockMapper;
import ai.neargo.shop.product.mapper.SkuSqlMapper;
import ai.neargo.shop.product.mapper.StoreSkuSqlMapper;
import ai.neargo.shop.product.policy.ExecutionStockRetentionGuard;
import ai.neargo.shop.product.service.MerchantGoodsService.Sku;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdStoreSku;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * SKU 退役预检：保存要去掉的 SKU，先在第一笔账务改动之前把整组原始库存根、执行保留链接、
 * 当前 SKU 行与各店库存行按固定锁序锁住并核对 —— 有在途锁定、卖过、或别家主体的行就整笔拒绝（CONFLICT）。
 *
 * <p><b>过渡依赖</b>：原始库存根与执行保留链接仍读旧的 {@code StockLockMapper} 与
 * {@code ExecutionStockRetentionGuard}（{@code prd_execution_retention} 属清理批次 C4「退役」，不在设计库）；
 * 这里只做检查、不交换实体，C4 下线保留链接时一并改到生成的 {@code StockLockMapper}。
 */
@Component
public class SkuRetirementPreflight {

    private static final String LOCKED = "LOCKED";
    private static final String ALLOCATED = "ALLOCATED";

    private final StockLockMapper originalRoots;
    private final ExecutionStockRetentionGuard retention;
    private final SkuSqlMapper skus;
    private final StoreSkuSqlMapper storeSkus;

    public SkuRetirementPreflight(StockLockMapper originalRoots, ExecutionStockRetentionGuard retention,
                                  SkuSqlMapper skus, StoreSkuSqlMapper storeSkus) {
        this.originalRoots = originalRoots;
        this.retention = retention;
        this.skus = skus;
        this.storeSkus = storeSkus;
    }

    public void check(String entity, String goodsNo, List<PrdSku> existing, List<Sku> submitted) {
        Set<String> submittedNos = submitted.stream().map(Sku::skuNo).filter(no -> no != null && !no.isBlank())
                .collect(Collectors.toSet());
        List<String> removals = existing.stream().map(PrdSku::getSkuNo).filter(no -> !submittedNos.contains(no))
                .distinct().sorted().toList();
        if (removals.isEmpty()) {
            return;
        }
        DataScopeContext.executeWithoutScope(() -> {
            var roots = originalRoots.lockSkuOriginalsCurrent(removals);
            retention.checkLocked(roots);
            if (roots.stream().anyMatch(r -> LOCKED.equals(r.getStatus()) || ALLOCATED.equals(r.getStatus()))) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            List<PrdSku> current = skus.lockGoodsSkusCurrent(goodsNo).stream()
                    .filter(r -> Integer.valueOf(0).equals(r.getDeleted())).toList();
            Set<String> actualRemoved = current.stream().map(PrdSku::getSkuNo).filter(no -> !submittedNos.contains(no))
                    .collect(Collectors.toSet());
            // 加锁后重读的「要去掉的」与加锁前不一致 = 中间有人改过，整笔重来
            if (!actualRemoved.equals(Set.copyOf(removals))) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            for (PrdSku row : current) {
                if (actualRemoved.contains(row.getSkuNo()) && (!entity.equals(row.getEntityNo())
                        || (row.getSoldCount() != null && row.getSoldCount() != 0))) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
            }
            for (String sku : removals) {
                List<PrdStoreSku> stores = storeSkus.lockSkuStoresCurrent(sku);
                if (stores.stream().anyMatch(r -> !entity.equals(r.getEntityNo())
                        || (r.getLockedQty() != null && r.getLockedQty() != 0))) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
            }
            return null;
        });
    }
}

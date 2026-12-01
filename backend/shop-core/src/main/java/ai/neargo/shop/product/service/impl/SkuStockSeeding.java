package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.store.entity.PrdStoreSku;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreSkuMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** 保存 SKU 时的库存行：新 SKU 的初始库存，以及已启用分店库存的商品给新 SKU 补齐各店行。 */
@Component
public class SkuStockSeeding {

    private static final String ENTITY_POOL = "";
    private static final String STOCK_REASON = "OTHER";

    private final StoreSkuWrites writes;
    private final StoreSkuMapper storeSkus;
    private final StockPort stockPort;
    private final GoodsSkuStock stock;

    public SkuStockSeeding(StoreSkuWrites writes, StoreSkuMapper storeSkus, StockPort stockPort, GoodsSkuStock stock) {
        this.writes = writes;
        this.storeSkus = storeSkus;
        this.stockPort = stockPort;
        this.stock = stock;
    }

    /** 初始库存只对新 SKU 有意义：建出库存行（商品所属门店，没有则主体池）再经 StockPort 设数 */
    public void seedInitial(String merchantNo, String ownerStore, Map<String, Integer> initial) {
        String pool = ownerStore == null || ownerStore.isBlank() ? ENTITY_POOL : ownerStore;
        for (var e : initial.entrySet()) {
            writes.startStoreStock(merchantNo, pool, e.getKey(), stock.homeMarket());
            stockPort.setOnHand(e.getKey(), ownerStore, e.getValue(), STOCK_REASON);
        }
    }

    /** 商品已有门店库存行 = 启用了分店库存：新 SKU 在那些门店也要有行，否则详情读到「本店 0」而写入找不到行 */
    public void ensureStoreRows(String merchantNo, Set<String> skuNos) {
        if (skuNos.isEmpty()) {
            return;
        }
        List<PrdStoreSku> rows = DataScopeContext.executeWithoutScope(() -> storeSkus.selectList(
                Wrappers.<PrdStoreSku>lambdaQuery().in(PrdStoreSku::getSkuNo, skuNos)
                        .ne(PrdStoreSku::getStoreNo, ENTITY_POOL).isNotNull(PrdStoreSku::getSellableQty)));
        Set<String> stores = rows.stream().map(PrdStoreSku::getStoreNo).collect(Collectors.toCollection(LinkedHashSet::new));
        Set<String> have = rows.stream().map(r -> r.getSkuNo() + "@" + r.getStoreNo()).collect(Collectors.toSet());
        for (String skuNo : skuNos) {
            for (String storeNo : stores) {
                if (!have.contains(skuNo + "@" + storeNo)) {
                    writes.startStoreStock(merchantNo, storeNo, skuNo, stock.homeMarket());
                }
            }
        }
    }
}

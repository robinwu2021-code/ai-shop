package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdStoreSku;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreSkuMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 一件商品的 SKU 与库存（门店交易库生成的 Mapper）。库存在 {@code prd_store_sku}：主体池（store_no=''）优先，
 * 没有池行时用商品所属门店那一行；可售 = sellable - locked，不足记 0。
 */
@Component
public class GoodsSkuStock {

    private static final String ENTITY_POOL = "";

    private final SkuMapper skus;
    private final StoreSkuMapper storeSkus;
    private final String homeMarket;

    public GoodsSkuStock(SkuMapper skus, StoreSkuMapper storeSkus,
                         @Value("${shop.merchant.default-market:CN}") String homeMarket) {
        this.skus = skus;
        this.storeSkus = storeSkus;
        this.homeMarket = homeMarket.trim().toUpperCase(java.util.Locale.ROOT);
    }

    public String homeMarket() {
        return homeMarket;
    }

    /** 本国市场的 SKU 行 */
    public List<PrdSku> homeSkus(String goodsNo) {
        return DataScopeContext.executeWithoutScope(() -> skus.selectList(Wrappers.<PrdSku>lambdaQuery()
                .eq(PrdSku::getGoodsNo, goodsNo).eq(PrdSku::getMarket, homeMarket)));
    }

    /** 一批商品全部市场的 SKU 行（商家侧回显各市场价、成本、条码、商家编码） */
    public List<PrdSku> allMarketSkus(java.util.Collection<String> goodsNos) {
        return goodsNos.isEmpty() ? List.of() : DataScopeContext.executeWithoutScope(() -> skus.selectList(
                Wrappers.<PrdSku>lambdaQuery().in(PrdSku::getGoodsNo, goodsNos)));
    }

    /** 一批商品的本国市场 SKU 行 */
    public List<PrdSku> homeSkus(java.util.Collection<String> goodsNos) {
        return goodsNos.isEmpty() ? List.of() : DataScopeContext.executeWithoutScope(() -> skus.selectList(
                Wrappers.<PrdSku>lambdaQuery().in(PrdSku::getGoodsNo, goodsNos).eq(PrdSku::getMarket, homeMarket)));
    }

    /** 一家主体全部商品的本国市场 SKU 行（缺货筛选用） */
    public List<PrdSku> homeSkusOfEntity(String entityNo) {
        return DataScopeContext.executeWithoutScope(() -> skus.selectList(
                Wrappers.<PrdSku>lambdaQuery().eq(PrdSku::getEntityNo, entityNo).eq(PrdSku::getMarket, homeMarket)));
    }

    /** SKU 号 → 默认可售量（主体池优先，其次商品所属门店） */
    public Map<String, Integer> defaultAvailable(PrdGoods g, List<PrdSku> rows) {
        return defaultAvailable(Map.of(g.getGoodsNo(), g), rows);
    }

    /**
     * 一批 SKU 的默认可售量：同主体的库存行里，主体池（store_no=''）优先，其次 SKU 所属商品的门店那一行；
     * goodsByNo 给出 SKU 所属商品的主体与门店。
     */
    public Map<String, Integer> defaultAvailable(Map<String, PrdGoods> goodsByNo, List<PrdSku> rows) {
        if (rows.isEmpty()) {
            return Map.of();
        }
        Map<String, PrdGoods> ownerBySku = new HashMap<>();
        rows.forEach(s -> ownerBySku.putIfAbsent(s.getSkuNo(), goodsByNo.get(s.getGoodsNo())));
        List<PrdStoreSku> balances = DataScopeContext.executeWithoutScope(() -> storeSkus.selectList(
                Wrappers.<PrdStoreSku>lambdaQuery().in(PrdStoreSku::getSkuNo, ownerBySku.keySet())
                        .isNotNull(PrdStoreSku::getSellableQty)
                        .orderByAsc(PrdStoreSku::getStoreNo).orderByAsc(PrdStoreSku::getId)));
        Map<String, Integer> out = new HashMap<>();
        for (PrdStoreSku b : balances) {
            PrdGoods owner = ownerBySku.get(b.getSkuNo());
            boolean mine = owner != null && java.util.Objects.equals(owner.getEntityNo(), b.getEntityNo())
                    && (ENTITY_POOL.equals(b.getStoreNo()) || java.util.Objects.equals(owner.getStoreNo(), b.getStoreNo()));
            if (mine) {
                out.putIfAbsent(b.getSkuNo(), available(b));
            }
        }
        return out;
    }

    /** 门店的门店价（有价才进表） */
    public Map<String, Long> storePrices(String storeNo, List<String> skuNos) {
        Map<String, Long> out = new LinkedHashMap<>();
        for (PrdStoreSku r : DataScopeContext.executeWithoutScope(() -> storeSkus.selectList(Wrappers.<PrdStoreSku>lambdaQuery()
                .eq(PrdStoreSku::getStoreNo, storeNo).eq(PrdStoreSku::getMarket, homeMarket).in(PrdStoreSku::getSkuNo, skuNos)))) {
            if (r.getPrice() != null) {
                out.put(r.getSkuNo(), r.getPrice());
            }
        }
        return out;
    }

    /** 按店管理库存的 SKU 的各店行（不含主体池），键 = skuNo@storeNo */
    public Map<String, PrdStoreSku> perStoreRows(List<String> skuNos) {
        Map<String, PrdStoreSku> out = new HashMap<>();
        for (PrdStoreSku r : DataScopeContext.executeWithoutScope(() -> storeSkus.selectList(Wrappers.<PrdStoreSku>lambdaQuery()
                .in(PrdStoreSku::getSkuNo, skuNos).ne(PrdStoreSku::getStoreNo, ENTITY_POOL).isNotNull(PrdStoreSku::getSellableQty)))) {
            out.putIfAbsent(r.getSkuNo() + "@" + r.getStoreNo(), r);
        }
        return out;
    }

    public static int available(PrdStoreSku row) {
        int stock = row == null || row.getSellableQty() == null ? 0 : row.getSellableQty();
        int locked = row == null || row.getLockedQty() == null ? 0 : row.getLockedQty();
        return Math.max(stock - locked, 0);
    }
}

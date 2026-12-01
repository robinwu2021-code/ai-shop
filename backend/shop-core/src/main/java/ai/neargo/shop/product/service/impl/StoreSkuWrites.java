package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.product.mapper.StoreSkuSqlMapper;
import ai.neargo.shop.store.entity.PrdStoreSku;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreSkuMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

/** 门店 SKU 行（门店价 + 店级库存同在一行）的写法，调用方负责事务与归属。 */
@Component
public class StoreSkuWrites {

    private final StoreSkuMapper rows;
    private final StoreSkuSqlMapper sql;

    public StoreSkuWrites(StoreSkuMapper rows, StoreSkuSqlMapper sql) {
        this.rows = rows;
        this.sql = sql;
    }

    /** 本国市场那一行（可能不存在） */
    public PrdStoreSku find(String storeNo, String skuNo, String market) {
        return DataScopeContext.executeWithoutScope(() -> rows.selectOne(Wrappers.<PrdStoreSku>lambdaQuery()
                .eq(PrdStoreSku::getStoreNo, storeNo).eq(PrdStoreSku::getSkuNo, skuNo).eq(PrdStoreSku::getMarket, market)));
    }

    /** SKU 是否已按店管理库存（有非主体池、带库存列的行） */
    public boolean storeManaged(String skuNo) {
        return skuNo != null && !skuNo.isBlank() && DataScopeContext.executeWithoutScope(() -> rows.selectCount(
                Wrappers.<PrdStoreSku>lambdaQuery().eq(PrdStoreSku::getSkuNo, skuNo).ne(PrdStoreSku::getStoreNo, "")
                        .isNotNull(PrdStoreSku::getSellableQty))) > 0;
    }

    /** 这家店还没有店级库存时建出来：只设过门店价的行补上库存列，没有行就插一行 0 库存 */
    public void startStoreStock(String entityNo, String storeNo, String skuNo, String market) {
        int filled = DataScopeContext.executeWithoutScope(() -> rows.update(null, Wrappers.<PrdStoreSku>lambdaUpdate()
                .set(PrdStoreSku::getSellableQty, 0)
                .setSql("locked_qty = COALESCE(locked_qty, 0), version = version + 1")
                .eq(PrdStoreSku::getStoreNo, storeNo).eq(PrdStoreSku::getSkuNo, skuNo).eq(PrdStoreSku::getMarket, market)
                .isNull(PrdStoreSku::getSellableQty)));
        if (filled > 0 || find(storeNo, skuNo, market) != null) {
            return;
        }
        PrdStoreSku row = new PrdStoreSku();
        row.setEntityNo(entityNo);
        row.setStoreNo(storeNo);
        row.setSkuNo(skuNo);
        row.setMarket(market);
        row.setSellableQty(0);
        row.setLockedQty(0);
        insertReviving(row);
    }

    /** 只改价格两列（显式 set：划线价传空要能清掉），库存列不碰 */
    public void setPrice(Long rowId, Long price, Long originPrice) {
        DataScopeContext.executeWithoutScope(() -> rows.update(null, Wrappers.<PrdStoreSku>lambdaUpdate()
                .eq(PrdStoreSku::getId, rowId).set(PrdStoreSku::getPrice, price).set(PrdStoreSku::getOriginPrice, originPrice)));
    }

    /** 新建门店 SKU 行（门店价或店级库存）；唯一键被取消过的旧行占着时把它复活 */
    public void insertReviving(PrdStoreSku row) {
        try {
            DataScopeContext.executeWithoutScope(() -> rows.insert(row));
        } catch (DuplicateKeyException conflict) {
            if (DataScopeContext.executeWithoutScope(() -> sql.restoreCancelledPrice(row)) != 1) {
                throw conflict;
            }
        }
    }
}

package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdStoreSku;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 门店 SKU 的特例写法（生成的 {@code CatalogMappers.StoreSkuMapper} 之外）：加锁读，以及
 * {@code uk_store_sku_market} 不含 deleted，取消过的门店价行逻辑删除后仍占着唯一键，
 * 再定价时只能把那一行复活 —— MyBatis-Plus 的条件更新会自动加 deleted = 0，碰不到它。
 */
public interface StoreSkuSqlMapper extends ProductTableMapper<PrdStoreSku> {

    /** 复活一条已取消、没有库存也没有锁定量的门店价行；返回 1 表示复活成功 */
    @Update("""
            UPDATE prd_store_sku
               SET deleted=0, price=#{row.price}, origin_price=#{row.originPrice}, on_sale=NULL,
                   sellable_qty=#{row.sellableQty}, locked_qty=0, version=version+1, updated_at=CURRENT_TIMESTAMP
             WHERE tenant_no='MAIN' AND entity_no=#{row.entityNo} AND store_no=#{row.storeNo}
               AND sku_no=#{row.skuNo} AND market=#{row.market} AND deleted=1
               AND sellable_qty IS NULL AND COALESCE(locked_qty, 0)=0
            """)
    int restoreCancelledPrice(@Param("row") PrdStoreSku row);

    /** 一个 SKU 的各店库存行（含逻辑删），按 id 加锁 */
    @Select("SELECT * FROM prd_store_sku WHERE tenant_no='MAIN' AND sku_no=#{skuNo} AND sellable_qty IS NOT NULL"
            + " AND deleted = 0 ORDER BY id FOR UPDATE")
    List<PrdStoreSku> lockSkuStoresCurrent(@Param("skuNo") String skuNo);
}

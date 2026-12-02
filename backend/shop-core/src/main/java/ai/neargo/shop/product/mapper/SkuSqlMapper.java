package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdStoreSku;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * SKU 的特例写法（生成的 {@code GoodsMappers.SkuMapper} 之外）：加锁读含逻辑删的行、
 * 只改目录元数据（不碰销量等计数列）、带「无占用」条件的退役。条件更新表达不了这三条。
 */
public interface SkuSqlMapper extends ProductTableMapper<PrdSku> {

    /**
     * 一批 SKU 的默认库存行：主体池（store_no 为空串）或 SKU 所属商品的门店那一行，池行排前（store_no 升序）。
     * 调用方按 (entity_no, sku_no) 取第一行即「主体池优先、其次所属门店」。
     */
    @Select("""
            <script>
            SELECT b.* FROM prd_store_sku b
            WHERE b.deleted=0 AND b.sellable_qty IS NOT NULL AND b.sku_no IN
            <foreach collection="numbers" item="no" open="(" separator="," close=")">#{no}</foreach>
            AND (b.store_no='' OR EXISTS (
                SELECT 1 FROM prd_sku s JOIN prd_goods g ON g.goods_no=s.goods_no AND g.entity_no=s.entity_no
                WHERE s.sku_no=b.sku_no AND s.entity_no=b.entity_no AND g.store_no=b.store_no
                  AND s.deleted=0 AND g.deleted=0))
            ORDER BY b.store_no,b.id
            </script>
            """)
    List<PrdStoreSku> defaultBalances(@Param("numbers") List<String> numbers);

    /** 一批 SKU 的默认可售数（可售 − 锁定），只认与 SKU 同主体的行；没有库存行的 SKU 不在结果里 */
    default java.util.Map<String, Integer> defaultAvailable(List<PrdSku> skus) {
        java.util.Map<String, String> entityOf = new java.util.HashMap<>();
        skus.forEach(s -> entityOf.putIfAbsent(s.getSkuNo(), s.getEntityNo()));
        java.util.Map<String, Integer> available = new java.util.HashMap<>();
        if (entityOf.isEmpty()) {
            return available;
        }
        for (PrdStoreSku b : defaultBalances(List.copyOf(entityOf.keySet()))) {
            if (java.util.Objects.equals(entityOf.get(b.getSkuNo()), b.getEntityNo())) {
                available.putIfAbsent(b.getSkuNo(), (b.getSellableQty() == null ? 0 : b.getSellableQty())
                        - (b.getLockedQty() == null ? 0 : b.getLockedQty()));
            }
        }
        return available;
    }

    /** 一件商品全部 SKU 行（含逻辑删），按 id 加锁：退役预检与写入用同一个锁序 */
    @Select("SELECT * FROM prd_sku WHERE tenant_no='MAIN' AND goods_no=#{goodsNo} ORDER BY id FOR UPDATE")
    List<PrdSku> lockGoodsSkusCurrent(@Param("goodsNo") String goodsNo);

    /** 显式白名单：保留销量等在跑的计数列，可空列能被有意清空 */
    @Update("""
            UPDATE prd_sku SET option_values=#{row.optionValues}, option_value_nos=#{row.optionValueNos},
                spec=#{row.spec}, price=#{row.price}, origin_price=#{row.originPrice}, cost_price=#{row.costPrice},
                nominal_gram=#{row.nominalGram}, barcode=#{row.barcode}, merchant_sku_code=#{row.merchantSkuCode},
                sale_unit=#{row.saleUnit}, version=version+1
            WHERE tenant_no='MAIN' AND id=#{row.id} AND entity_no=#{row.entityNo} AND sku_no=#{row.skuNo}
                AND goods_no=#{row.goodsNo} AND market=#{row.market} AND deleted=0 AND version=#{row.version}
                AND version < 9223372036854775807
            """)
    int updateCatalogMetadata(@Param("row") PrdSku row);

    /** 退役不能与锁库存赛跑：卖过或任一门店还有锁定量就不退 */
    @Update("""
            UPDATE prd_sku SET deleted=1, version=version+1 WHERE tenant_no='MAIN' AND id=#{id}
                AND entity_no=#{entity} AND goods_no=#{goods} AND deleted=0 AND version=#{version}
                AND COALESCE(sold_count,0)=0
                AND NOT EXISTS (SELECT 1 FROM prd_store_sku b WHERE b.entity_no=#{entity}
                    AND b.sku_no=prd_sku.sku_no AND b.deleted=0 AND b.locked_qty != 0)
                AND version < 9223372036854775807
            """)
    int retireUnencumbered(@Param("id") long id, @Param("entity") String entity, @Param("goods") String goods,
                           @Param("version") long version);
}

package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdCatalogItemSku;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 目录内售价的跨表读（目录 → 条目 → 条目 SKU）。只给 {@code SkuListPrices} 用。 */
public interface CatalogPriceSqlMapper extends ProductTableMapper<PrdCatalogItemSku> {

    record Row(String entityNo, String storeNo, String skuNo, Long price, String catalogNo, Integer priority,
               String timezone, LocalDate validFrom, LocalDate validTo) {}

    /**
     * 这些门店此刻生效的目录里，给这些 SKU 标了价的行。
     *
     * <p>每份目录只认已生效里最新的那一版，旧版标过的价不再算。限定了下单来源或履约方式的目录不在内：
     * 取价的口不知道这一单从哪来、怎么交，认了就会把外卖价卖给柜台。生效日期由调用方按目录的时区判。
     */
    @Select("""
            <script>
            SELECT c.entity_no, c.store_no, k.sku_no, k.price, c.catalog_no, c.priority, c.timezone, c.valid_from, c.valid_to
              FROM prd_store_catalog c
              JOIN prd_catalog_item i ON i.tenant_no=c.tenant_no AND i.store_no=c.store_no
                   AND i.catalog_version_no=c.catalog_version_no AND i.enabled=1 AND i.deleted=0
              JOIN prd_catalog_item_sku k ON k.tenant_no=i.tenant_no AND k.catalog_item_no=i.catalog_item_no
                   AND k.deleted=0
             WHERE c.tenant_no='MAIN' AND c.deleted=0
               AND c.stage='${@ai.neargo.shop.product.policy.StoreCatalogStages@PUBLISHED}'
               AND c.effective_at &lt;= #{at}
               AND COALESCE(c.status, '${@ai.neargo.shop.product.policy.StoreCatalogKinds@STATUS_ENABLED}')
                   ='${@ai.neargo.shop.product.policy.StoreCatalogKinds@STATUS_ENABLED}'
               AND COALESCE(c.catalog_type, '${@ai.neargo.shop.product.policy.StoreCatalogKinds@TYPE_STANDARD}')
                   ='${@ai.neargo.shop.product.policy.StoreCatalogKinds@TYPE_STANDARD}'
               AND COALESCE(c.order_sources, '') IN ('', '[]') AND COALESCE(c.fulfillments, '') IN ('', '[]')
               AND k.price IS NOT NULL
               AND c.store_no IN
               <foreach collection="stores" item="s" open="(" separator="," close=")">#{s}</foreach>
               AND k.sku_no IN
               <foreach collection="skus" item="n" open="(" separator="," close=")">#{n}</foreach>
               AND NOT EXISTS (
                   SELECT 1 FROM prd_store_catalog n
                    WHERE n.tenant_no=c.tenant_no AND n.entity_no=c.entity_no AND n.store_no=c.store_no
                      AND n.catalog_no=c.catalog_no AND n.stage=c.stage AND n.deleted=0 AND n.effective_at &lt;= #{at}
                      AND (n.effective_at &gt; c.effective_at
                           OR (n.effective_at=c.effective_at AND n.version_no &gt; c.version_no)))
            </script>
            """)
    List<Row> effective(@Param("stores") Collection<String> stores, @Param("skus") Collection<String> skus,
                        @Param("at") LocalDateTime at);
}

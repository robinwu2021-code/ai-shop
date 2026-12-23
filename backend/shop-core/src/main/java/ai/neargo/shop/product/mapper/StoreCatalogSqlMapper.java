package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdStoreCatalog;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 门店销售目录的特例写法：发布 / 结账时按版本号加锁读最新一版（ORDER BY … LIMIT 1 FOR UPDATE，条件构造器写不出锁序）。 */
public interface StoreCatalogSqlMapper extends ProductTableMapper<PrdStoreCatalog> {

    @Select("SELECT * FROM prd_store_catalog WHERE tenant_no='MAIN' "
            + "AND entity_no=#{entity} AND store_no=#{store} AND deleted=0 AND catalog_type IS NULL "
            + "ORDER BY version_no DESC LIMIT 1 FOR UPDATE")
    PrdStoreCatalog lockLatest(@Param("entity") String entity, @Param("store") String store);
}

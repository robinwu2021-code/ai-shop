package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.product.policy.StoreCatalogStages;
import ai.neargo.shop.store.entity.PrdStoreCatalog;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;

/** 餐牌草稿整组替换要真删：条目、分类沿用原编号重写，逻辑删除的旧行会占住唯一键。 */
public interface StoreMenuSqlMapper extends ProductTableMapper<PrdStoreCatalog> {
    String SCOPE = "tenant_no='MAIN' AND entity_no=#{entity} ";

    @Delete("DELETE FROM prd_catalog_item_sku WHERE " + SCOPE + "AND catalog_item_no IN (SELECT catalog_item_no "
            + "FROM prd_catalog_item WHERE " + SCOPE + "AND catalog_version_no=#{draft})")
    int deleteItemSkus(@Param("entity") String entity, @Param("draft") String draft);

    @Delete("DELETE FROM prd_catalog_item WHERE " + SCOPE + "AND catalog_version_no=#{draft}")
    int deleteItems(@Param("entity") String entity, @Param("draft") String draft);

    @Delete("DELETE FROM prd_store_category WHERE " + SCOPE + "AND catalog_no=#{menu}")
    int deleteCategories(@Param("entity") String entity, @Param("menu") String menu);

    @Delete("DELETE FROM prd_catalog_schedule WHERE " + SCOPE + "AND catalog_version_no=#{draft}")
    int deleteRules(@Param("entity") String entity, @Param("draft") String draft);

    @Delete("DELETE FROM prd_store_catalog WHERE " + SCOPE + "AND catalog_no=#{menu} AND stage='"
            + StoreCatalogStages.PREVIOUS + "'")
    int deletePrevious(@Param("entity") String entity, @Param("menu") String menu);
}

package ai.neargo.shop.merchant.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdStoreCategory;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 门店经营类目的特例写法（生成的 {@code CatalogMappers.StoreCategoryMapper} 之外）：撤类目是逻辑删除，
 * 而唯一键不含 deleted，再加回同一类目只能把那一行复活 —— MyBatis-Plus 的条件读写会自动加 deleted = 0，碰不到它。
 */
public interface StoreCategorySqlMapper extends ProductTableMapper<PrdStoreCategory> {

    /** 普通快照读先定位旧行，避免对不存在的货架先做 UPDATE 而锁住索引间隙 */
    @Select("""
            SELECT id FROM prd_store_category
             WHERE tenant_no='MAIN' AND store_no=#{storeNo} AND entity_no=#{entityNo}
               AND platform_category_no=#{categoryNo} AND (catalog_no IS NULL OR catalog_no='')
               AND deleted=1
            """)
    Long removedShelf(@Param("storeNo") String storeNo, @Param("categoryNo") String categoryNo,
                      @Param("entityNo") String entityNo);

    @Update("""
            UPDATE prd_store_category
               SET deleted = 0, enabled = 1, sort_no = #{sort}, name = #{displayName},
                   updated_at = NOW(), version = version + 1
             WHERE id = #{id} AND tenant_no='MAIN' AND store_no = #{storeNo} AND entity_no = #{entityNo}
               AND platform_category_no = #{categoryNo}
               AND (catalog_no IS NULL OR catalog_no = '') AND deleted = 1
            """)
    int revive(@Param("id") long id, @Param("storeNo") String storeNo, @Param("categoryNo") String categoryNo,
               @Param("entityNo") String entityNo, @Param("displayName") String displayName, @Param("sort") int sort);
}

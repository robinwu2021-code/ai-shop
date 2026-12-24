package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdSpecValue;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 行业目录的特例写法：草稿行整组替换要真删（逻辑删除会占住唯一键），增量同步要看见已删除的商品。 */
public interface IndustryCatalogSqlMapper extends ProductTableMapper<PrdSpecValue> {

    @Delete("DELETE FROM prd_spec_value WHERE tenant_no='MAIN' AND entity_no=#{entity} AND dim_no=#{dim} "
            + "AND scope=#{scope}")
    int deleteOptionValues(@Param("entity") String entity, @Param("dim") String dim, @Param("scope") String scope);

    @Delete("DELETE FROM prd_spec_usage WHERE tenant_no='MAIN' AND entity_no=#{entity} AND scope_type='GOODS' "
            + "AND scope_ref=#{goods} AND dim_no=#{dim} AND usage_type='OPTION'")
    int deleteOptionUsage(@Param("entity") String entity, @Param("goods") String goods, @Param("dim") String dim);

    @Delete("DELETE FROM prd_bundle_choice WHERE tenant_no='MAIN' AND entity_no=#{entity} AND group_no IN "
            + "(SELECT group_no FROM prd_bundle_group WHERE tenant_no='MAIN' AND entity_no=#{entity} "
            + "AND bundle_sku_no=#{sku})")
    int deleteBundleChoices(@Param("entity") String entity, @Param("sku") String sku);

    @Delete("DELETE FROM prd_bundle_group WHERE tenant_no='MAIN' AND entity_no=#{entity} "
            + "AND bundle_sku_no=#{sku}")
    int deleteBundleGroups(@Param("entity") String entity, @Param("sku") String sku);

    @Select("SELECT goods_no FROM prd_goods WHERE tenant_no='MAIN' AND entity_no=#{entity} "
            + "AND industry_code=#{industry} AND industry_ext IS NOT NULL "
            + "AND (#{includeDeleted} OR deleted=0) ORDER BY goods_no")
    List<String> profiledGoodsNos(@Param("entity") String entity, @Param("industry") String industry,
            @Param("includeDeleted") boolean includeDeleted);
}

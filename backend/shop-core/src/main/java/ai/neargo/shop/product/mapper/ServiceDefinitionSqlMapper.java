package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdServiceDefinition;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 服务定义的特例读法（生成的 {@code GoodsMappers.ServiceDefinitionMapper} 之外）：
 * 取当前版本号、取某一时刻每件商品生效的版本 —— 聚合查询，条件构造器表达不了。
 */
public interface ServiceDefinitionSqlMapper extends ProductTableMapper<PrdServiceDefinition> {

    @Select("SELECT COALESCE(MAX(definition_version),0) FROM prd_service_definition "
            + "WHERE tenant_no='MAIN' AND goods_no=#{goodsNo} AND deleted=0")
    int currentVersion(@Param("goodsNo") String goodsNo);

    @Select("SELECT goods_no, MAX(definition_version) AS definition_version FROM prd_service_definition "
            + "WHERE tenant_no='MAIN' AND entity_no=#{entityNo} AND store_no=#{storeNo} AND published_at <= #{at} "
            + "AND deleted=0 GROUP BY goods_no ORDER BY goods_no")
    List<PrdServiceDefinition> versionsAt(@Param("entityNo") String entityNo, @Param("storeNo") String storeNo,
                                          @Param("at") LocalDateTime at);

    /** 一个版本的全部行（商品级一行 + SKU 覆写若干行），按 sku_no 排 */
    default List<PrdServiceDefinition> rows(String goodsNo, int version) {
        return selectList(Wrappers.<PrdServiceDefinition>lambdaQuery()
                .eq(PrdServiceDefinition::getTenantNo, "MAIN")
                .eq(PrdServiceDefinition::getGoodsNo, goodsNo)
                .eq(PrdServiceDefinition::getDefinitionVersion, version)
                .orderByAsc(PrdServiceDefinition::getSkuNo));
    }

    /** SKU 精确命中优先，否则取商品级（sku_no 为空串）那一行 */
    static PrdServiceDefinition applicable(List<PrdServiceDefinition> rows, String skuNo) {
        PrdServiceDefinition base = null;
        for (PrdServiceDefinition row : rows) {
            if (skuNo != null && skuNo.equals(row.getSkuNo())) {
                return row;
            }
            if (row.getSkuNo() == null || row.getSkuNo().isEmpty()) {
                base = row;
            }
        }
        return base;
    }

    default PrdServiceDefinition current(String goodsNo, String skuNo) {
        int version = currentVersion(goodsNo);
        return version == 0 ? null : applicable(rows(goodsNo, version), skuNo);
    }
}

package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdSpecUsage;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;

/**
 * 规格用量的特例写法：整组替换时要真删（唯一键不含 deleted，逻辑删的行会挡住同一维度再加回来），
 * MyBatis-Plus 的 delete 带 @TableLogic 只会逻辑删。
 */
public interface SpecUsageSqlMapper extends ProductTableMapper<PrdSpecUsage> {

    @Delete("DELETE FROM prd_spec_usage WHERE scope_type = #{scopeType} AND scope_ref = #{scopeRef}")
    int purgeScope(@Param("scopeType") String scopeType, @Param("scopeRef") String scopeRef);

    /** 真删一个范围里某个维度的全部行（维度级与取值级） */
    @Delete("DELETE FROM prd_spec_usage WHERE scope_type = #{scopeType} AND scope_ref = #{scopeRef} AND dim_no = #{dimNo}")
    int purgeDim(@Param("scopeType") String scopeType, @Param("scopeRef") String scopeRef, @Param("dimNo") String dimNo);

    /** 真删一个范围里某个维度的取值级行，维度级行留着（保住它的创建时间与状态） */
    @Delete("DELETE FROM prd_spec_usage WHERE scope_type = #{scopeType} AND scope_ref = #{scopeRef}"
            + " AND dim_no = #{dimNo} AND value_no <> ''")
    int purgeDimValues(@Param("scopeType") String scopeType, @Param("scopeRef") String scopeRef,
                       @Param("dimNo") String dimNo);
}

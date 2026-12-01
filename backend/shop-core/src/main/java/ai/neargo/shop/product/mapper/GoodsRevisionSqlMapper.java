package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdGoodsRevision;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 商品修订的特例写法：下一个修订号要算上逻辑删掉的行（唯一键 goods_no + revision_no 不含 deleted），
 * MyBatis-Plus 的条件查询会自动加 deleted = 0，只能手写。
 */
public interface GoodsRevisionSqlMapper extends ProductTableMapper<PrdGoodsRevision> {

    @Select("SELECT COALESCE(MAX(revision_no), 0) + 1 FROM prd_goods_revision WHERE goods_no = #{goodsNo}")
    int nextRevisionNo(@Param("goodsNo") String goodsNo);
}

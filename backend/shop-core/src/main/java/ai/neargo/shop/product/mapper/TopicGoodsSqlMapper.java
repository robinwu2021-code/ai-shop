package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdTopicGoods;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;

/**
 * 专题、运营位下商品的删除（生成的 {@code TopicMappers.TopicGoodsMapper} 之外）。
 * 移出要真删：唯一键不含 deleted，软删行会挡住同一件商品再加回来。
 */
public interface TopicGoodsSqlMapper extends ProductTableMapper<PrdTopicGoods> {

    @Delete("DELETE FROM prd_topic_goods WHERE id = #{id}")
    int purge(@Param("id") Long id);

    @Delete("DELETE FROM prd_topic_goods WHERE topic_no = #{topicNo}")
    int purgeAll(@Param("topicNo") String topicNo);
}

package ai.neargo.shop.product.topic.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.product.topic.entity.PrdTopic;
import ai.neargo.shop.product.topic.entity.PrdTopicGoods;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;

/** 专题的 Mapper（表在会员营销库 n_member，收会员营销句柄；原 {@code ProductMappers} 里的两条，原样搬来）。 */
public final class TopicMappers {

    private TopicMappers() {
    }

    /**
     * 专题（第 3 批起在会员营销库，收会员营销句柄）。同一张表还放榜单、楼层、轮播、频道，
     * 专题代码一律从 {@link #topics()} 起手，只碰 TOPIC 那一类。
     */
    public interface TopicMapper extends MemberMarketingTableMapper<PrdTopic> {
        static LambdaQueryWrapper<PrdTopic> topics() {
            return Wrappers.<PrdTopic>lambdaQuery().eq(PrdTopic::getTopicType, PrdTopic.TYPE_TOPIC);
        }
    }

    /** 专题下的商品（会员营销库）。移出专题要真删：唯一键不含 deleted，软删行会挡住同一件商品再加回来 */
    public interface TopicGoodsMapper extends MemberMarketingTableMapper<PrdTopicGoods> {
        @Delete("DELETE FROM prd_topic_goods WHERE id = #{id}")
        int purge(@Param("id") Long id);
    }
}

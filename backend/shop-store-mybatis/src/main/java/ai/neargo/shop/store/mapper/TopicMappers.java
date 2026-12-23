package ai.neargo.shop.store.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdTopic;
import ai.neargo.shop.store.entity.PrdTopicGoods;

/**
 * 专题与运营位：专题、榜单、首页楼层，及其下的商品。
 *
 * <p>一表一个实体 Mapper，句柄标记 {@link ProductTableMapper}（.81 指向 n_trade_full）。
 * 由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改；跨表读另写 {@code TradeSqlMapper}。
 */
public final class TopicMappers {

    private TopicMappers() {
    }

    /** {@code prd_topic} */
    public interface TopicMapper extends ProductTableMapper<PrdTopic> {
    }

    /** {@code prd_topic_goods} */
    public interface TopicGoodsMapper extends ProductTableMapper<PrdTopicGoods> {
    }
}

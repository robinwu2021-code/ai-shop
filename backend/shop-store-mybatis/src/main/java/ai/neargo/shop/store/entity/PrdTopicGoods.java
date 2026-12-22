package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 专题下的商品：有序，按商品或按规格挑选
 *
 * <p>表 {@code prd_topic_goods}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_topic_goods")
public class PrdTopicGoods extends BaseEntity {

    /** 专题 / 运营位编号 */
    private String topicNo;

    /** 商品号 */
    private String goodsNo;

    /** 规格号，榜单按规格挑选时有值；按商品挑选时为空串（不用 NULL：唯一键里 NULL 互不相等） */
    private String skuNo;

    /** 商品所属主体 */
    private String entityNo;

    /** 专题内排序，小的在前 */
    private Integer sort;
}

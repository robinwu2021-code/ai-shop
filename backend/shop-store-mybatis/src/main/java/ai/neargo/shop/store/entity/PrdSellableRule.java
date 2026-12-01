package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 可售量规则：库存里拿多少出来卖——全部、给线下留几件、按比例；范围是整店、类目或商品
 *
 * <p>表 {@code prd_sellable_rule}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_sellable_rule")
public class PrdSellableRule extends BaseEntity {

    /** 门店 */
    private String storeNo;

    /** 范围：STORE 本店默认 / CATEGORY 类目 / GOODS 商品 */
    private String scopeType;

    /** 范围编号：STORE 时为门店号，其余为类目号或商品号 */
    private String scopeRef;

    /** 规则：ALL 全部可售 / RESERVE 给线下留 N 件 / RATIO 按 P% 可售 / CAP 封顶 M 件 / MANUAL 手动设定 / INHERIT 跟随上一级 */
    private String ruleType;

    /** 规则参数：RESERVE、CAP、MANUAL 为件数，RATIO 为百分比 */
    private Integer param;
}

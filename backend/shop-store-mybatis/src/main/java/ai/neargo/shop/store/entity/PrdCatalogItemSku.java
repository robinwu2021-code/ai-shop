package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 目录条目的 SKU：这个条目卖哪几个 SKU、在这份目录里各卖多少钱
 *
 * <p>表 {@code prd_catalog_item_sku}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_catalog_item_sku")
public class PrdCatalogItemSku extends BaseEntity {

    /** 所属经营主体 */
    private String entityNo;

    /** 所属目录条目（原 menu_item_no） */
    private String catalogItemNo;

    /** 可售 SKU */
    private String skuNo;

    /** 选取方式：EXPLICIT 明确列出 */
    private String selectionMode;

    /** 本目录里的售价（最小货币单位）；空表示用门店价或默认价 */
    private Long price;

    /** 同店同 SKU 的配方变体编号 */
    private String recipeNo;
}

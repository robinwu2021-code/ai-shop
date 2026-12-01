package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 目录条目：目录里的一个商品，带排序与展示
 *
 * <p>表 {@code prd_catalog_item}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_catalog_item")
public class PrdCatalogItem extends BaseEntity {

    /** 所属经营主体 */
    private String entityNo;

    /** 所属门店（冗余，便于按店查在售） */
    private String storeNo;

    /** 条目编号（原 menu_item_no） */
    private String catalogItemNo;

    /** 所属目录阶段（草稿、已发布或上一版） */
    private String catalogVersionNo;

    /** 所在的门店展示分类 */
    private String categoryNo;

    /** 商品编号 */
    private String goodsNo;

    /** 在本目录里的展示名；空表示用商品标题 */
    private String displayName;

    /** 分类内顺序 */
    private Integer sortNo;

    /** 本目录里卖不卖这件商品：1 在售 / 0 下架 */
    private Integer enabled;

    /** 是否被平台强制下线压下：1 是，解除时恢复并清零 */
    private Integer platformSuspended;

    /** SKU 范围：ALL 全部 SKU / EXPLICIT 只卖条目 SKU 表里列出的 */
    private String skuScope;

    /** 选配方式：INHERIT 沿用商品的选配维度 / REPLACE 用本条目指定的（空列表即不允许选配） */
    private String optionMode;

    /** REPLACE 时本条目使用的选配维度编号（JSON 数组，按顺序） */
    private String optionDimNos;
}

package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/**
 * 规格值：维度下的取值，如“微辣、中辣”；选配的加料项可指向一个 SKU
 *
 * <p>表 {@code prd_spec_value}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_spec_value")
public class PrdSpecValue extends BaseEntity {

    /** 规格值编号，SKU 快照记的就是它 */
    private String valueNo;

    /** 所属规格维度 */
    private String dimNo;

    /** 维度内唯一的取值码，对外称取值编码 */
    private String code;

    /** 展示文案，如微辣、中辣；改了不影响已建商品 */
    private String label;

    /** 展示文案多语言（JSON） */
    private String labelI18n;

    /** 归一量，如 500g、半斤、0.5kg 都记 500，用于排序与比价 */
    private BigDecimal numericValue;

    /** 归一量单位，与维度单位同口径 */
    private String numericUnit;

    /** 别名（JSON 数组），供识别、搜索与自动归一 */
    private String aliases;

    /** 选配加料项对应的可售 SKU，按它计价与扣量；纯口味为空 */
    private String skuNo;

    /** 选配时默认选择量 */
    private BigDecimal defaultQty;

    /** 选配时本取值最少选择量 */
    private BigDecimal minQty;

    /** 选配时本取值最多选择量 */
    private BigDecimal maxQty;

    /** 归属：PLATFORM 平台值 / MERCHANT 商家在维度下自加的值 */
    private String scope;

    /** 商家自加取值时的归属主体 */
    private String entityNo;

    /** 维度内顺序 */
    private Integer sort;

    /** 状态：ACTIVE 启用 / ARCHIVED 归档 / MERGED 已合并到别的值 */
    private String status;

    /** 被合并到哪个值；非空表示已退役 */
    private String mergedInto;
}

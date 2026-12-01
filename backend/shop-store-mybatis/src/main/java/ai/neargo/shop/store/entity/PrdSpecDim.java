package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/**
 * 规格维度：如“份量”“辣度”“发长”；带用途（生成 SKU / 下单选配）和可选数量上下限。平台预设的常用维度也在这里
 *
 * <p>表 {@code prd_spec_dim}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_spec_dim")
public class PrdSpecDim extends BaseEntity {

    /** 规格维度编号 */
    private String dimNo;

    /** 维度语义码，如 COLOR、WEIGHT；值编号与取值编码都以它为前缀 */
    private String code;

    /** 维度名，如颜色、份量、辣度、发长 */
    private String name;

    /** 维度名多语言（JSON），缺的语言回落中文名 */
    private String nameI18n;

    /** 取值类型：ENUM 枚举 / QUANT 数值加单位（取值须有归一量） */
    private String valueType;

    /** 数值类维度的单位，如 g、ml、cm、分钟 */
    private String unit;

    /** 用途：SALE 生成 SKU / PROP 仅作描述 / OPTION 下单选配（如口味、加料） */
    private String usageType;

    /** 选配时本维度最少总选择量 */
    private BigDecimal minQty;

    /** 选配时本维度最多总选择量 */
    private BigDecimal maxQty;

    /** 选配取值之间的互斥、依赖约束（按取值编号引用） */
    private String selectionRules;

    /** 是否通用维度：1 值的含义跨类目一致 / 0 否 */
    private Integer universal;

    /** 归属：PLATFORM 平台预设 / MERCHANT 商家自建（只对自己下发，不参与跨店聚合） */
    private String scope;

    /** 商家自建时的归属主体 */
    private String entityNo;

    /** 展示顺序 */
    private Integer sort;

    /** 状态：DRAFT 草稿 / ACTIVE 启用 / ARCHIVED 归档（历史商品仍靠它解释） */
    private String status;
}

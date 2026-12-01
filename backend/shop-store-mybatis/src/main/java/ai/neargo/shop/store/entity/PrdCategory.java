package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 平台类目：全平台统一的商品分类树，决定规格模板、资质要求、可用支付方式
 *
 * <p>表 {@code prd_category}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_category")
public class PrdCategory extends BaseEntity {

    /** 类目编号，全平台唯一 */
    private String categoryNo;

    /** 上级类目编号；一级类目为空 */
    private String parentNo;

    /** 类目层级：1 一级 / 2 二级 / 3 三级 */
    private Integer level;

    /** 类目中文名 */
    private String name;

    /** 类目英文名；缺失时按回落规则展示中文名 */
    private String nameEn;

    /** 类目图标地址 */
    private String icon;

    /** 同级类目内的展示顺序，小的在前 */
    private Integer sort;

    /** 录入模板，决定商家建品时看到哪些字段：STANDARD 标准品 / FRESH 生鲜 / SERVICE 服务 / VIRTUAL 虚拟 / VOUCHER 券 */
    private String template;

    /** 该类目的商品属性模板（JSON） */
    private String attrTemplate;

    /** 经营该类目需要的资质清单（JSON） */
    private String qualificationRequired;

    /** 经营该类目所需的经营类目编码，对应主体的经营类目；空表示无门槛 */
    private String requiredCode;

    /** 该类目禁止的支付方式（JSON 数组，取值 ONLINE 线上 / OFFLINE 线下）；空表示全部放行 */
    private String disallowedPayModes;

    /** 类目状态：ACTIVE 启用 / DISABLED 停用 */
    private String status;
}

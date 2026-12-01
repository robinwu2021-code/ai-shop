package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 规格维度的使用范围：哪个类目、哪个商家、哪个商品用哪些维度
 *
 * <p>表 {@code prd_spec_usage}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_spec_usage")
public class PrdSpecUsage extends BaseEntity {

    /** 使用方类型：CATEGORY 类目 / CATEGORY_TYPE 类目形态兜底 / MERCHANT 商家常用 / GOODS 商品选配 */
    private String scopeType;

    /** 使用方编号：类目号、类目形态、主体号或商品号（原 category_no 泛化而来） */
    private String scopeRef;

    /** 商家或商品使用时的所属主体；平台类目使用为空 */
    private String entityNo;

    /** 使用的规格维度 */
    private String dimNo;

    /** 覆盖维度上的默认用途：SALE / PROP / OPTION；空表示跟维度走 */
    private String usageType;

    /** 是否主维度：建品选完类目自动预填，每个类目至多一条 */
    private Integer isPrimary;

    /** 是否必须给出该维度（预留，本版不校验） */
    private Integer required;

    /** 使用方内的维度顺序 */
    private Integer sort;

    /** 状态：ACTIVE 启用 / DISABLED 停用 */
    private String status;

    /** 规格值编号；为空表示整个维度（并入原规格值使用范围） */
    private String valueNo;

    /** 改叫的名字 */
    private String labelOverride;

    /** 是否常用 */
    private Integer favorite;
}

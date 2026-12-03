package ai.neargo.shop.promotion.entity;

import lombok.Getter;
import lombok.Setter;

/**
 * 商家活动当前发布版本的一行范围（{@code pmt_activity_scope} 连 {@code pmt_activity} 的查询结果，不是表）。
 * {@code entityNo} 取自活动主表：范围行本身不再存主体（字段/07），按主体过滤都经主表。
 */
@Getter
@Setter
public class MerchantScopeRow {
    private Long id;
    private String tenantNo;
    private String ownerNo;
    private String entityNo;
    private String scopeDimension;
    private String scopeKind;
    private String refNo;
    private String ruleSnapshot;
    private Integer sortNo;
}

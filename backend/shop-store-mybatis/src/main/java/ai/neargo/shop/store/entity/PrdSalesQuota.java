package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 限量与估清：门店、SKU、营业日或时段、总量、已占、已售
 *
 * <p>表 {@code prd_sales_quota}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_sales_quota")
public class PrdSalesQuota extends BaseEntity {

    /** 所属经营主体 */
    private String entityNo;

    /** 限量规则编号 */
    private String restrictionNo;

    /** 门店 */
    private String storeNo;

    /** SKU */
    private String skuNo;

    /** 方式：SOLD_OUT 临时停售 / QUOTA 限量 / PREORDER_LIMIT 预订限量 */
    private String mode;

    /** 限量算哪一天的；停售为空 */
    private LocalDate businessDate;

    /** 从这一刻起生效（含），UTC */
    private LocalDateTime startsAt;

    /** 到这一刻失效（不含），UTC；空表示直到手动解除 */
    private LocalDateTime expiresAt;

    /** 限量总量 */
    private BigDecimal quotaQty;

    /** 先占住、还没算卖出的量，初值 0；零售下单直接算卖出，不用这一列 */
    private BigDecimal reservedQty;

    /** 已卖出的量，初值 0；没付款就取消的会减回来，离线补传可以让它超过总量 */
    private BigDecimal consumedQty;

    /** 只对某下单来源生效；空表示全部 */
    private String orderSource;

    /** 只对某履约方式生效；空表示全部 */
    private String fulfillment;

    /** 状态：ACTIVE 生效 / CLEARED 已解除；过期看 expires_at，不改状态 */
    private String status;

    /** 设置原因，没填为空串 */
    private String reason;

    /** 生效中 = 方式|门店|SKU|营业日|来源|履约，解除后为空；配合唯一键保证同一范围的规则至多一条在生效（生成列，只读） */
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private String activeKey;
}

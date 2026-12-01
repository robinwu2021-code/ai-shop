package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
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

    /** 方式：SOLD_OUT 估清 / QUOTA 限量 / PREORDER_LIMIT 预订限量 */
    private String mode;

    /** 额度所属营业日；非每日规则可空 */
    private LocalDate businessDate;

    /** 时段开始 */
    private LocalDateTime startsAt;

    /** 时段结束 */
    private LocalDateTime expiresAt;

    /** 限量总量 */
    private BigDecimal quotaQty;

    /** 已占（下单锁住未终结）的量，初值 0 */
    private BigDecimal reservedQty;

    /** 已售（已受理）的量，初值 0 */
    private BigDecimal consumedQty;

    /** 只对某下单来源生效；空表示全部 */
    private String orderSource;

    /** 只对某履约方式生效；空表示全部 */
    private String fulfillment;

    /** 状态：ACTIVE 生效 / CLEARED 已解除 / EXPIRED 已过期 */
    private String status;

    /** 设置原因，如食材用完 */
    private String reason;
}

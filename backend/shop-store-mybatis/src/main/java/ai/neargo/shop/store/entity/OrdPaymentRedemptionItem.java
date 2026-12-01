package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/**
 * 外部凭证核销明细：一次核销用了哪几张券
 *
 * <p>表 {@code ord_payment_redemption_item}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_payment_redemption_item")
public class OrdPaymentRedemptionItem extends BaseEntity {

    /** 核销明细编号 */
    private String itemNo;

    /** 商家主体编号 */
    private String entityNo;

    /** 所属外部凭证核销单号（ord_payment.redemption_no） */
    private String redemptionNo;

    /** 该凭证来源内容摘要，用于对账识别同一张券 */
    private String sourceHash;

    /** 外部渠道返回的该张凭证核销引用（券码脱敏、渠道核销流水） */
    private String sourceConsumptionRef;

    /** 本张凭证核销数量 */
    private BigDecimal quantity;

    /** 数量单位 */
    private String unit;

    /** 状态：REDEEMED 已核销、REVERSED 已撤销 */
    private String status;
}

package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 报价分摊：每一笔优惠、费用、改价、用券、积分抵扣落在哪一行、由谁出钱
 *
 * <p>表 {@code ord_price_quote_allocation}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_price_quote_allocation")
public class OrdPriceQuoteAllocation extends BaseEntity {

    /** 分摊记录编号 */
    private String allocationNo;

    /** 所属报价编号 */
    private String quoteNo;

    /** 落到的报价行编号；整单级分摊为空 */
    private String quoteLineNo;

    /** 分摊类型：ACTIVITY 活动优惠、COUPON 用券、POINTS 积分抵扣、MANUAL 人工改价、WAIVER 抹零免单、FEE 费用、ENTITLEMENT 卡项权益使用、STORED_VALUE 储值、FUNDING 出资补贴 */
    private String allocationKind;

    /** 所处计价阶段：PRICE 定价、DISCOUNT 优惠、FEE 费用、TENDER 支付抵扣 */
    private String stage;

    /** 同阶段内的计算顺序 */
    private Integer stepOrder;

    /** 所用权益的编号：券号、活动号、卡号、积分账户号（真源在会员营销库/账务结算库） */
    private String benefitRef;

    /** 出钱方：PLATFORM 平台、MERCHANT 商家、CUSTOMER 顾客、THIRD_PARTY 第三方 */
    private String owner;

    /** 出钱方侧的报价或协议引用 */
    private String ownerQuoteRef;

    /** 规则应用引用（同一条规则一次应用的标识） */
    private String applicationRef;

    /** 所用规则编号（费用规则、活动规则） */
    private String ruleNo;

    /** 所用规则版本 */
    private String ruleVersion;

    /** 计算基数（分） */
    private Long basisMinor;

    /** 分摊金额（分） */
    private Long amountMinor;

    /** 改价后应付比例（万分比），人工改价用 */
    private Integer payableRateBp;

    /** 覆盖数量起点 */
    private BigDecimal quantityStart;

    /** 覆盖数量终点 */
    private BigDecimal quantityEnd;

    /** 分摊算法版本 */
    private String algorithmVersion;

    /** 计算依据快照 */
    private String evidenceSnapshot;

    /** 下单后对应的支付单号 */
    private String payGroupNo;

    /** 下单后对应的商家订单号 */
    private String storeOrderNo;

    /** 币种 */
    private String currency;

    /** 积分抵扣时使用的积分数 */
    private Long points;

    /** 权益使用状态：PENDING 待确认、APPLIED 已预占、COMMITTED 已核销、RELEASED 已释放、CANCELLED 已取消、EXPIRED 已过期 */
    private String status;

    /** 顾客本人确认使用权益的授权编号 */
    private String authorizationNo;

    /** 使用权益的顾客编号 */
    private String userNo;

    /** 顾客本人确认时间 */
    private LocalDateTime authorizedAt;

    /** 核销或释放的确定时间 */
    private LocalDateTime decidedAt;

    /** 人工改价原因码 */
    private String reasonCode;

    /** 人工改价说明 */
    private String reason;

    /** 改价操作员编号 */
    private String actorNo;

    /** 超额改价的审核单号（审核在独立审核服务） */
    private String reviewNo;

    /** 审核结果：NONE 无需审核、PENDING 审核中、APPROVED 通过、REJECTED 驳回 */
    private String reviewStatus;

    /** 费用计费范围编号（如按桌、按人的服务费范围） */
    private String feeScopeNo;

    /** 预占权益或出资的过期时间 */
    private LocalDateTime expiresAt;

    /** 承担这笔优惠的主体；跨主体时清分直接取 */
    private String bearerEntityNo;

    /** 下单时的优惠名称快照：活动名、券名、等级名，活动改名不跟着变；人工优惠为空，原因在 reason */
    private String benefitName;
}

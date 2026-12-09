package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 报价：对一辆购物车或一张到店单算出的应付结果，带有效期
 *
 * <p>表 {@code ord_price_quote}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_price_quote")
public class OrdPriceQuote extends BaseEntity {

    /** 报价编号 */
    private String quoteNo;

    /** 商家主体编号 */
    private String entityNo;

    /** 门店编号 */
    private String storeNo;

    /** 报价对象的顾客编号 */
    private String subjectNo;

    /** 行业：RETAIL、FOOD、BEAUTY */
    private String industryCode;

    /** 来源系统：SELF 自有、MEITUAN 等外部渠道 */
    private String sourceSystem;

    /** 报价对象类型：CART 购物车、VISIT 到店单、SUB_ORDER 商家订单、CHANNEL_ORDER 渠道订单 */
    private String sourceType;

    /** 报价对象编号 */
    private String sourceNo;

    /** 报价时报价对象的版本号（购物车版本等） */
    private Long sourceVersion;

    /** 报价根范围编号（整单或分摊方案中的某一份） */
    private String rootScopeNo;

    /** 报价范围版本 */
    private Long scopeVersion;

    /** 下单端/渠道 */
    private String channel;

    /** 报价阶段：PREVIEW 预览、CHECKOUT 结账确认、SETTLE 结清 */
    private String quotePhase;

    /** 所用门店计价配置的版本（ord_pricing_definition） */
    private String storeRevisionNo;

    /** 所用行业计价模板的版本（ord_pricing_definition） */
    private String templateRevisionNo;

    /** 币种 */
    private String currency;

    /** 计价引擎规格版本 */
    private String engineSpecVersion;

    /** 金额结果摘要：顾客确认的价格与提交时一致的校验依据 */
    private String economicsHash;

    /** 计价输入事实快照（行、数量、会员身份等） */
    private String factsSnapshot;

    /** 计价配置快照 */
    private String configSnapshot;

    /** 优惠与抵扣方案快照 */
    private String planSnapshot;

    /** 计价结果快照 */
    private String resultSnapshot;

    /** 快照结构版本 */
    private Integer schemaVersion;

    /** 商品原价合计（分） */
    private Long goodsMinor;

    /** 改价调整（分） */
    private Long priceAdjustmentMinor;

    /** 活动优惠（分） */
    private Long activityDiscountMinor;

    /** 用券优惠（分） */
    private Long couponDiscountMinor;

    /** 人工优惠（分） */
    private Long manualDiscountMinor;

    /** 积分抵扣（分） */
    private Long pointsDiscountMinor;

    /** 抹零/免单（分） */
    private Long waiverMinor;

    /** 费用合计（分）：服务费、餐位费、包装费、运费 */
    private Long feeMinor;

    /** 不含税净额（分） */
    private Long netMinor;

    /** 税额（分） */
    private Long taxMinor;

    /** 应收合计（分） */
    private Long receivableMinor;

    /** 以权益抵对价的金额（分），如次卡、卡项权益抵扣 */
    private Long considerationOffsetMinor;

    /** 计划用储值支付的金额（分） */
    private Long storedPlannedMinor;

    /** 计划用其他方式（订金抵扣、挂账等）支付的金额（分） */
    private Long otherPlannedMinor;

    /** 扣除上述后仍待支付的金额（分） */
    private Long remainingDueMinor;

    /** 现金应收（分，按现金舍入规则） */
    private Long cashDueMinor;

    /** 顾客递交现金（分） */
    private Long cashTenderMinor;

    /** 找零（分） */
    private Long cashChangeMinor;

    /** 状态：ACTIVE 有效、CONSUMED 已用于下单、SUPERSEDED 被新报价取代、EXPIRED 已过期 */
    private String status;

    /** 报价有效期截止 */
    private LocalDateTime expiresAt;

    /** 取代本报价的新报价编号 */
    private String supersededBy;

    /** 使用本报价生成的订单号 */
    private String retainedRef;

    /** 渠道单：商家应收（分） */
    private Long merchantReceivableMinor;

    /** 渠道单：顾客实付（分） */
    private Long customerPayableMinor;

    /** 渠道原始回执的存储引用 */
    private String externalReceiptRef;

    /** 发起报价的行业：RETAIL、FOOD、BEAUTY */
    private String caller;

    /** 对应的结账操作号 */
    private String operationNo;

    /** 顾客确认编号（原柜台结账确认） */
    private String confirmationNo;

    /** 顾客确认时间 */
    private LocalDateTime confirmedAt;

    /** 确认人 */
    private String confirmedBy;

    /** 计价输入事实摘要：复核报价时与重算结果比对 */
    private String factsHash;

    /** 报价请求（来源 + 意图）摘要：复核报价时与重算结果比对 */
    private String requestHash;
}

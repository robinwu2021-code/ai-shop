package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 渠道订单：平台推来的一张单，记平台状态、接单状态与时限、导入结果与失败原因、平台侧金额、对应的商家订单号；先于商家订单存在
 *
 * <p>表 {@code chn_order}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("chn_order")
public class ChnOrder extends BaseEntity {

    /** 渠道订单编号（本地），业务唯一 */
    private String channelOrderNo;

    /** 商家经营主体编号 */
    private String entityNo;

    /** 本地门店编号 */
    private String storeNo;

    /** 来源渠道连接编号 */
    private String connectionNo;

    /** 渠道产品字典项编码（字典类型“渠道产品”），冗余便于按平台筛单 */
    private String channelProductCode;

    /** 平台门店键，推单时据此定位连接 */
    private String channelStoreKey;

    /** 平台订单号（原样） */
    private String externalOrderRef;

    /** 平台订单号归一后的键，与平台门店键共同判重 */
    private String externalOrderKey;

    /** 导入落到哪条业务线：FOOD 餐饮 / RETAIL 零售 */
    private String sourceOwner;

    /** 平台下单时间 */
    private LocalDateTime orderedAt;

    /** 平台买家编号快照 */
    private String buyerRef;

    /** 平台买家显示名快照 */
    private String buyerDisplayName;

    /** 平台侧订单状态原值（如已支付、已取消、配送中） */
    private String platformStatus;

    /** 接单状态：PENDING 待接单 / ACCEPTED 已接单 / REJECTED 已拒单 / TIMEOUT 超时未接 */
    private String acceptanceStatus;

    /** 接单时限：超过该时刻未接单即视为超时 */
    private LocalDateTime preparationValidUntil;

    /** 实际接单（或拒单）时间 */
    private LocalDateTime acceptedAt;

    /** 本地接单决定的回执编号 */
    private String acceptanceReceiptRef;

    /** 平台确认接单的回执编号 */
    private String platformAcceptanceReceiptRef;

    /** 导入结果：PENDING 待导入 / IMPORTED 已生成商家订单 / FAILED 导入失败 / CANCELLED 导入前已撤单 */
    private String importStatus;

    /** 导入或接单失败的原因码 */
    private String lastErrorCode;

    /** 失败原因说明（给商家看的文字） */
    private String failReason;

    /** 平台原单快照：商品行、选配、备注、收货信息等，导入依据 */
    private String importSnapshot;

    /** 导入时生成的购物车号 */
    private String cartNo;

    /** 对应的商家订单号，导入成功后回填 */
    private String corePayGroupNo;

    /** 对应的商家子订单号 */
    private String coreStoreOrderNo;

    /** 履约进度：PENDING 待履约 / DOING 履约中 / DELIVERED 已送达或已取货 / CANCELLED 已取消 */
    private String fulfillmentStatus;

    /** 平台侧金额币种 */
    private String currency;

    /** 平台单顾客实付合计（最小货币单位） */
    private Long platformTotalMinor;

    /** 平台承担的优惠补贴（最小货币单位） */
    private Long platformDiscountMinor;

    /** 平台抽佣与服务费（最小货币单位） */
    private Long platformFeeMinor;

    /** 商家应收（最小货币单位） */
    private Long merchantReceivableMinor;

    /** 收款方式：PLATFORM_COLLECTED 平台代收 / CASH_ON_DELIVERY 货到付款 */
    private String collectMode;

    /** 收款状态：PENDING 待收 / RESERVED 已占用额度 / COLLECTED 已收 / RELEASED 已释放 */
    private String fundingStatus;

    /** 本单占用的连接未结清额度（最小货币单位） */
    private Long reservedMinor;

    /** 平台结算凭据状态：PENDING 未取得 / RECEIVED 已取得 / MISMATCH 与本地金额不符 */
    private String financialEvidenceStatus;

    /** 撤单处理状态：NONE 无 / REQUESTED 平台撤单待处理 / DONE 已撤单 / REJECTED 撤单被拒 */
    private String cancelStatus;

    /** 撤单回执编号（平台或商家订单撤单） */
    private String cancellationReceiptRef;
}

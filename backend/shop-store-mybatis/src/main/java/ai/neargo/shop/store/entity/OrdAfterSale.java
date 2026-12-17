package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 售后单：类型（退货、仅退款、修改）、原因、状态、退款金额
 *
 * <p>表 {@code ord_after_sale}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_after_sale")
public class OrdAfterSale extends BaseEntity {

    /** 售后单号 */
    private String afterSaleNo;

    /** 所属商家订单号 */
    private String storeOrderNo;

    /** 所属支付单号 */
    private String payGroupNo;

    /** 申请顾客编号 */
    private String userNo;

    /** 商家主体编号 */
    private String entityNo;

    /** 售后类型：REFUND_ONLY 仅退款、RETURN_REFUND 退货退款、EXCHANGE 换货、AMEND 修改订单（加减项、改量）、RETURN_DISH 退菜、SHORTAGE 缺件上报 */
    private String type;

    /** 状态：APPLIED 已申请、NEGOTIATING 协商中、WAIT_RETURN 等买家寄回、RETURNING 已寄回、WAIT_RECEIPT 待商家收货确认、REFUNDING 退款中、WAIT_OFFLINE_REFUND 待商家线下退款、OFFLINE_REFUNDED 商家已线下退待买家确认、REFUNDED 已退款、REJECTED 已驳回、ARBITRATING 平台介入、CLOSED 已关闭（撤销或超时） */
    private String status;

    /** 申请原因 */
    private String reason;

    /** 凭证图片地址 JSON 数组 */
    private String images;

    /** 顾客申请退款额（分） */
    private Long refundMinor;

    /** 是否极速退款（无需商家审核）：1 是、0 否 */
    private Integer instant;

    /** 商家处理意见（驳回理由） */
    private String merchantRemark;

    /** 退货快递公司 */
    private String expressCompany;

    /** 退货快递单号 */
    private String expressNo;

    /** 责任方：PLATFORM 平台、MERCHANT 商家、PICKUP 自提点 */
    private String liability;

    /** 分账是否已回退：1 是、0 否 */
    private Integer splitReversed;

    /** 退款完成时间（毫秒时间戳） */
    private Long refundedAt;

    /** 上升平台时顾客填写的申诉理由 */
    private String disputeReason;

    /** 积分扣不回时折成现金从退款中扣除的金额（分） */
    private Long pointsOffsetMinor;

    /** 对应的退款流水号（支付库） */
    private String refundPaymentNo;

    /** 是否已回补库存：1 是、0 否 */
    private Integer stockRestored;

    /** 退款形式：CASH 原路退款、POINTS 折算积分补偿 */
    private String refundMode;

    /** 退款形式为积分时发放的积分数 */
    private Long refundPoints;

    /** 商家核定退款额（分） */
    private Long approvedMinor;

    /** 申请时履约进度快照：NOT_PREPARED 未备货、PREPARING 备货中、LABELED 已打单、SHIPPED 已发货、RECEIVED 已签收 */
    private String fulfillStage;

    /** 商家是否同意退回商品入库：1 是、0 否 */
    private Integer restockApproved;

    /** 商家收到退货时间（毫秒时间戳） */
    private Long returnReceivedAt;

    /** 售后来源：SELF 自有、MEITUAN 等外部渠道 */
    private String sourceSystem;

    /** 门店编号 */
    private String storeNo;

    /** 到店单号（退菜时） */
    private String checkNo;

    /** 原因分类：QUALITY 质量问题、SHORTAGE 短少、DAMAGE 破损、WRONG 错发、NOT_WANTED 不想要、SERVE_ERROR 上错菜 */
    private String reasonKind;

    /** 缺件上报所在自提点编号 */
    private String pickupNo;

    /** 发起或代办售后的员工编号；顾客自助为空 */
    private String actorNo;

    /** 审核单号（退菜、修改订单需审核时，审核在独立服务） */
    private String reviewNo;

    /** 厨房处理状态（退菜）：PENDING 待处理、VOIDING 撤单中、HANDLED 已处理、FAILED 失败 */
    private String kitchenStatus;

    /** 退款执行状态：NONE 无需退款、PENDING 待退、PROCESSING 退款中、SUCCEEDED 成功、FAILED 失败 */
    private String refundStatus;

    /** 币种 */
    private String currency;

    /** 原付款流水号（原路退回的依据） */
    private String originPaymentNo;

    /** 是否退还所用优惠券：1 是、0 否 */
    private Integer returnCoupon;

    /** 修改订单引起的应收变化（分），正为补收、负为退 */
    private Long receivableDeltaMinor;

    /** 修改引起的不含税净额变化（分） */
    private Long netDeltaMinor;

    /** 修改引起的税额变化（分） */
    private Long taxDeltaMinor;

    /** 换货/重做生成的新商家订单号 */
    private String replacementStoreOrderNo;

    /** 外部渠道订单号 */
    private String channelOrderNo;

    /** 外部渠道的售后单号 */
    private String externalCaseRef;

    /** 外部渠道侧售后状态 */
    private String externalState;

    /** 外部渠道连接编号 */
    private String connectionNo;

    /** 来源请求键（SHA-256）：行业发起的售后按它防重，与 source_system 一起唯一；顾客自助为空 */
    private String sourceRequestKey;

    /** 来源请求内容摘要（SHA-256）：同键重放时比对，不同即冲突 */
    private String sourceRequestHash;
}

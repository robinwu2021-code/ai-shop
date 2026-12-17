package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 支付单：一次结账付的一笔钱，记总金额、支付渠道、支付流水
 *
 * <p>表 {@code ord_pay_group}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_pay_group")
public class OrdPayGroup extends BaseEntity {

    /** 支付单号：顾客一次结账付款的业务单号，全局唯一 */
    private String payGroupNo;

    /** 下单顾客的用户编号；临客为空 */
    private String userNo;

    /** 下单时顾客所属社区编号 */
    private String communityNo;

    /** 应付总额（分）= 商品 + 运费 − 优惠；发起支付后封存，不再改价 */
    private Long payAmount;

    /** 商品金额合计（分） */
    private Long goodsAmount;

    /** 运费合计（分） */
    private Long freightAmount;

    /** 优惠合计（分） */
    private Long discountAmount;

    /** 币种，ISO 4217 代码 */
    private String currency;

    /** 合并支付单状态：WAIT_PAY 待付款、POINTS_PENDING 待积分确认、WAIT_OFFLINE_PAY 待线下付款、PAID 已付款、CANCELLED 已取消、CLOSED 已关闭（超时或关单）、WAIT_CHANNEL_PAY 外部渠道单（钱由外部平台收，不进支付状态机）；旧行可能是同义的短写 TO_PAY、TO_POINTS、TO_OFF_PAY */
    private String status;

    /** 成功付款所用渠道，如 WECHAT 微信、ALIPAY 支付宝、CASH 现金、OFFLINE 线下 */
    private String payChannel;

    /** 成功那笔付款的通道交易号快照，真源在支付库 */
    private String payTradeNo;

    /** 付款成功时间（毫秒时间戳） */
    private Long paidAt;

    /** 付款截止时间（毫秒时间戳），超过自动关单 */
    private Long payDeadlineAt;

    /** 取消或关单原因 */
    private String cancelReason;

    /** 下单端：MP_WECHAT 微信小程序、MP_ALIPAY 支付宝小程序、IOS、ANDROID、H5、POS 收银台 */
    private String payScene;

    /** 线下收款的确认人（B 端操作员编号） */
    private String offlineConfirmedBy;

    /** 线下收款的确认时间（毫秒时间戳） */
    private Long offlineConfirmedAt;

    /** 是否已接入积分抵扣/发放计算：1 是、0 否 */
    private Integer pointsIntegrated;

    /** 行业业务费合计（分），如服务费、餐位费，独立于平台佣金 */
    private Long feeMinor;

    /** 受理方式：LEGACY_FUNDED 顾客自助下单、经平台收款（默认）；MANUAL_OFFLINE 商家代客录入（美业柜台等），线下收款；STORE_SALE 门店销售单（Pocket 收银台）；CHANNEL 外部渠道导入 */
    private String admissionKind;

    /** 收款依据来源：PAY_DOMAIN 支付库回执、MERCHANT_DECLARED 商家自报线下收款 */
    private String receiptProvenance;

    /** 顾客类型：USER 平台用户（默认）、GUEST 非会员顾客（代客录入时留了联系方式）、WALK_IN 门店散客（门店销售单）、CHANNEL 外部渠道的顾客 */
    private String customerKind;

    /** 临客编号（customer_kind=GUEST 时有值） */
    private String guestNo;

    /** 顾客身份修订号：临客补登为会员等身份变化时递增 */
    private Long identityRevision;

    /** 商家主体编号（业务发生时的主体快照，不等于账号或支付商户号） */
    private String entityNo;

    /** 门店编号 */
    private String storeNo;

    /** 发起下单的行业：RETAIL 零售、FOOD 餐饮、BEAUTY 美业 */
    private String caller;

    /** 结账操作号：一次结账动作的业务编号，同一操作只生成一张支付单 */
    private String operationNo;

    /** 客户端（POS/小程序）生成的本地单号，用于对账与离线补传 */
    private String clientOrderNo;

    /** 交易来源渠道：SELF 自有、MEITUAN、ELEME、DOUYIN 等外部平台 */
    private String channel;

    /** 开票时机：ON_PAID 付款即开、MANUAL 手动开、LATER 稍后开；空表示跟门店开票设定 */
    private String invoiceTiming;

    /** 到店单号：先吃后付时本次付款结清的到店单；普通网购为空 */
    private String visitNo;

    /** 应付金额封存时间（毫秒时间戳）：收银发起支付时封存，封存后禁止改价 */
    private Long payableSealedAt;

    /** 这张门店销售单替代的原单号（OD）：原单刷卡结果不明、保留原单另开新单时由收银端带上；原单之后才付成功的那笔判为异常收款 DUPLICATE_AFTER_REORDER */
    private String replacesPayGroupNo;
}

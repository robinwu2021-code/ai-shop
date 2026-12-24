package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 订单收款记录：线上支付回执、线下记账、门店代收、外部凭证核销，用来源区分
 *
 * <p>表 {@code ord_payment}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_payment")
public class OrdPayment extends BaseEntity {

    /** 收款记录编号 */
    private String recordNo;

    /** 商家主体编号 */
    private String entityNo;

    /** 门店编号 */
    private String storeNo;

    /** 本笔收款金额（分）；冲正记录为负 */
    private Long amountMinor;

    /** 币种 */
    private String currency;

    /** 付款方式：WECHAT 微信、ALIPAY 支付宝、CARD 银行卡、CASH 现金、STORED_VALUE 储值、VOUCHER 外部凭证、ROOM_CHARGE 挂房账、TRANSFER 转账、OTHER 其他 */
    private String method;

    /** 所属支付单号；订金挂在预约单、到店单时可为空 */
    private String payGroupNo;

    /** 收款挂靠对象：ORDER 支付单、SUB_ORDER 商家订单、APPOINTMENT 预约单、VISIT 到店单、SV_RECHARGE 储值充值（预收，不属于任何订单） */
    private String bizType;

    /** 挂靠对象的编号 */
    private String bizNo;

    /** 对应商家订单号（门店代收时） */
    private String storeOrderNo;

    /** 收款来源：ONLINE 线上支付回执、OFFLINE 线下记账、STORE_COLLECT 门店代收、EXTERNAL_VOUCHER 外部凭证核销、ROOM_CHARGE 挂房账 */
    private String source;

    /** 用途：PAY 付款、DEPOSIT 订金、DEPOSIT_APPLY 订金抵扣、AR_TRANSFER 转挂账、REFUND 门店终端退款（负数金额；note 记 VOID 撤销 / REFUND 退款 / RETURN 退回异常收款） */
    private String purpose;

    /** 备注 */
    private String note;

    /** 实际收款时间 */
    private LocalDateTime receivedAt;

    /** 状态：PENDING 待付、CONFIRMED 已收、FAILED 失败、UNKNOWN 结果待查、CANCELLED 已撤销、REVERSED 已冲正 */
    private String status;

    /** 是否已被更正：1 是、0 否 */
    private Integer corrected;

    /** 本笔为更正/冲正记录时，被更正的原收款记录编号 */
    private String correctsRecordNo;

    /** 操作员编号：录入或确认本笔收款的员工 */
    private String recordedBy;

    /** 收银班次编号 */
    private String cashShiftNo;

    /** 支付库的支付单号（线上支付、门店代收时） */
    private String payOrderNo;

    /** 支付通道 */
    private String payChannel;

    /** 通道交易号快照 */
    private String tradeNo;

    /** 外部凭证所属渠道连接编号（如美团、抖音团购） */
    private String connectionNo;

    /** 外部凭证核销单号 */
    private String redemptionNo;

    /** 核销的凭证数量 */
    private BigDecimal quantity;

    /** 核销数量单位 */
    private String unit;

    /** 外部凭证撤销核销单号 */
    private String reversalNo;

    /** 外部渠道原始回执的存储引用 */
    private String externalReceiptRef;

    /** 挂房账的酒店编号 */
    private String propertyNo;

    /** 挂房账的房间/房账引用（脱敏） */
    private String roomRef;

    /** 酒店系统（PMS）返回的入账结果号 */
    private String externalRef;

    /** 对应的分摊份额编号（分开付时） */
    private String splitShareNo;

    /** 异常收款原因：DUPLICATE 重复支付、LATE 关单后到账、AMOUNT_MISMATCH 金额不符 */
    private String exceptionReason;

    /** near-pay 退款单号（purpose=REFUND 的行；与 request_key 相同，超过 32 位时只写 request_key） */
    private String refundNo;

    /** 调用方业务身份键（同一来源同一键只记一笔） */
    private String requestKey;

    /** 线下记账原请求摘要 */
    private String offlineRequestHash;

    /** 线下记账创建、更正、作废和退款留痕 */
    private String offlineHistory;

    /** near-pay 收款入口：CARD_TERMINAL 终端刷卡 / SCAN_CUSTOMER 扫顾客付款码 / SHOW_QR 显示收款码 / STATIC_QR 门店固定码 / PAY_LINK 付款链接 / ONLINE_CHECKOUT 线上结帐（门店代收行；扫码篇 AS-4，退款行沿用原收款行） */
    private String payEntry;
}

package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 门店销售单的指定终端收款尝试（一次尝试对应一张 near-pay 支付单）
 *
 * <p>表 {@code ord_terminal_payment}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_terminal_payment")
public class OrdTerminalPayment extends BaseEntity {

    /** 收款尝试号（终端 TPA…；收款码、付款链接 SOC…，ADR-071；储值付款 SVT…）；除储值付款外即发给 near-pay 的 outOrderNo */
    private String attemptNo;

    /** 商家主体编号 */
    private String entityNo;

    /** 门店编号 */
    private String storeNo;

    /** 合并支付单号；单店门店订单为空（订单改造 K3） */
    private String payGroupNo;

    /** 销售子单号；即发给 near-pay 的 bizNo */
    private String storeOrderNo;

    /** near-pay 终端号（宽度同 acq_pay_order.terminal_no）；收款码、付款链接为空（ADR-071） */
    private String terminalNo;

    /** 收款入口：TERMINAL_READER 刷卡或店员扫码 / TERMINAL_WALLET_QR 终端钱包码 / COLLECT_QR 收款码 / COLLECT_LINK 付款链接 / COLLECT_STANDEE 立牌（ADR-071）/ STORED_VALUE 储值余额（等顾客本人确认） */
    private String entry;

    /** 出示形式：QR 收款码 / LINK 付款链接 / STANDEE 立牌；终端读取型为空（ADR-071） */
    private String presentAs;

    /** near-pay 支付单号（宽度同 acq_pay_order.pay_order_no）；CREATING 时为空 */
    private String payOrderNo;

    /** 本次应收（最小货币单位） */
    private Long amountMinor;

    /** 币别 */
    private String currency;

    /** 停写（ADR-071：由 entry 取代，M6d 删列）；旧行：空 = CARD，WALLET_QR = 钱包扫码 */
    private String productCode;

    /** 状态：CREATING 建单中、PENDING 待刷卡、UNKNOWN 结果待查、CLOSING 撤回中（等 near-pay 确认关单）、EXCEPTION 已付但核对不过（待人工）、RETURNED 异常收款已整笔退回（子单已释放）、SUCCEEDED 已入账、FAILED 建单被明确拒绝、EXPIRED near-pay 确认过期未付、CANCELLED near-pay 确认已关单、REPLACED 已换码（被新的一笔取代） */
    private String status;

    /** 未决时 = 门店订单号，其余为空；配合唯一键保证一张门店订单同时只有一笔在收。异常收款（EXCEPTION）可与在收的并存，有异常时由代码在订单锁内挡住新的收款（生成列，只读） */
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private String activeKey;

    /** 发起请求的 Idempotency-Key */
    private String idemKey;

    /** 发起请求体摘要，判定同 key 不同请求 */
    private String requestSha256;

    /** near-pay 支付单过期时间 */
    private LocalDateTime expireAt;

    /** 回查确认的实收 */
    private Long paidMinor;

    /** 支付通道 */
    private String payChannel;

    /** 实际付款方式，付款成功后才有：CARD P3 刷卡、APPLE_PAY、GOOGLE_PAY、CARD_WEB 顾客在 H5 页输卡号（near-pay 按成功的产品码映射） */
    private String paymentMethod;

    /** 渠道交易号快照 */
    private String channelTradeNo;

    /** 卡组织（near-pay 提供后才有） */
    private String cardBrand;

    /** 卡号遮罩 **** last4（near-pay 提供后才有）；不存 BIN 与完整卡号 */
    private String cardMasked;

    /** 进卡方式：CHIP、CONTACTLESS、SWIPE、MANUAL */
    private String entryMode;

    /** 发卡行授权码（蓝新 Auth；near-pay 提供后才有） */
    private String authCode;

    /** 卡资料与授权码的来源：QUERY 回查 near-pay、EVENT 取自结果推送（回查尚未返回这些字段时） */
    private String cardSource;

    /** near-pay 确认付款成功的时间 */
    private LocalDateTime paidAt;

    /** 已退金额累计（终端发起的撤销 / 退款，按 REFUND_SUCCEEDED 回查后入账） */
    private Long refundedMinor;

    /** 失败或异常原因码 */
    private String failCode;

    /** 最后应用的结果事件号 */
    private String lastEventId;

    /** 发起员工编号 */
    private String operatorNo;

    /** 进入终态的时间 */
    private LocalDateTime settledAt;
}

package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/**
 * 退款义务：一次售后要退的各项——现金、券、积分、库存，各自执行、各自重试
 *
 * <p>表 {@code ord_refund_obligation}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_refund_obligation")
public class OrdRefundObligation extends BaseEntity {

    /** 退款执行编号（一次售后退款的执行批次） */
    private String executionNo;

    /** 所属售后单号 */
    private String afterSaleNo;

    /** 所属商家订单号 */
    private String storeOrderNo;

    /** 义务类型：CASH 退现金、CARD 原路退刷卡、COLLECT 原路退收款码或付款链接、COUPON 退券、POINTS 退还/扣回积分、STORED_VALUE 退储值、ENTITLEMENT 退卡项权益、STOCK 回补库存 */
    private String kind;

    /** 该项退还的来源编号：原付款流水号、券号、积分流水号、库存单号 */
    private String sourceNo;

    /** 币种（金额类义务） */
    private String currency;

    /** 应退金额（分）；积分、库存类为 0 */
    private Long amountMinor;

    /** 应退数量：积分数、券张数、库存件数 */
    private BigDecimal quantity;

    /** 执行所需参数（各类型结构不同，如券号列表、回补库存明细） */
    private String payloadJson;

    /** 状态：PENDING 待执行、PROCESSING 执行中、SUCCEEDED 成功、FAILED 失败待重试、SKIPPED 无需执行、ABANDONED 人工放弃 */
    private String state;

    /** 执行方的回执号（支付库退款号、营销库退券流水号等） */
    private String authorityProof;

    /** 执行结果明细 */
    private String resultJson;

    /** 最近一次失败的错误码 */
    private String errorCode;

    /** 已执行次数 */
    private Integer attemptCount;

    /** 最近一次执行时间（毫秒时间戳） */
    private Long lastAttemptAt;

    /** 下次重试时间（毫秒时间戳） */
    private Long nextAttemptAt;

    /** 完成时间（毫秒时间戳） */
    private Long finishedAt;

    /** 义务输入摘要（防重放） */
    private String inputHash;

    /** 原门店订单所属主体编号 */
    private String entityNo;

    /** 原门店订单所属门店编号 */
    private String storeNo;
}

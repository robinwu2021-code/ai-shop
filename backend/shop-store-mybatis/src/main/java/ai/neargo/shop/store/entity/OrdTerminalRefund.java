package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 门店销售单的终端退款尝试（一次尝试对应一张 near-pay 预建退款单）
 *
 * <p>表 {@code ord_terminal_refund}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_terminal_refund")
public class OrdTerminalRefund extends BaseEntity {

    /** 终端退款尝试号（TRA 开头）；即发给 near-pay 的 outRefundNo */
    private String refundAttemptNo;

    /** 商家主体编号 */
    private String entityNo;

    /** 门店编号 */
    private String storeNo;

    /** 合并支付单号；单店门店订单为空（订单改造 K3） */
    private String payGroupNo;

    /** 销售子单号 */
    private String storeOrderNo;

    /** 原终端收款尝试号（ord_terminal_payment.attempt_no） */
    private String paymentAttemptNo;

    /** near-pay 原支付单号 */
    private String payOrderNo;

    /** near-pay 退款单号（也是终端刷卡信封 AAD 的 requestNo）；预建成功前为空 */
    private String refundNo;

    /** 申请的方式：AUTO / VOID / REFUND，RETURN 退回异常收款（向 near-pay 以 AUTO 预建） */
    private String kindRequested;

    /** near-pay 判定的方式：VOID 撤销（不刷卡）/ REFUND 退款 */
    private String kind;

    /** 执行时是否要刷原卡 */
    private Integer needCard;

    /** 退款金额（最小货币单位） */
    private Long amountMinor;

    /** 币别 */
    private String currency;

    /** 退款原因（店员填写） */
    private String reason;

    /** 状态：PREPARING 预建中、UNKNOWN 预建结果待查、PREPARED 待终端执行、PROCESSING 执行中、SUCCEEDED 已退、FAILED 预建被拒或执行失败、EXPIRED 过期未执行 */
    private String status;

    /** 申请人员工号（mch_account_no） */
    private String operatorNo;

    /** 店长员工号（凭授权单时）；申请人自己有退款权限时为空 */
    private String approverNo;

    /** 核销的店长授权单号（mch_manager_grant.grant_no） */
    private String grantNo;

    /** 发起请求的 Idempotency-Key */
    private String idemKey;

    /** 发起请求体摘要，判定同 key 不同请求 */
    private String requestSha256;

    /** near-pay 预建单的执行时限 */
    private LocalDateTime expireAt;

    /** 失败原因码 */
    private String failCode;

    /** 进入终态的时间 */
    private LocalDateTime settledAt;
}

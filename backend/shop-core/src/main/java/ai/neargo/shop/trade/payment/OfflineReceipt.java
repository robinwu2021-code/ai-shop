package ai.neargo.shop.trade.payment;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 商家自报的一笔 App 外收款（TDD-商户App外部记账），存 {@code ord_payment}。这个类只传值，没有自己的表。
 *
 * <p>只保存当前值；每一步的前后值在 {@link OfflineReceiptEvent}。它不是支付单：不进支付台账、
 * 不进通道对账。已付门店零售单的单笔现金收款可记全额退款。
 * 更正、作废与退款时由乐观锁将对外的 {@code version} 加一。
 *
 * <p>{@code method}、{@code status} 是对外的取值；SQL 只碰 {@code storedMethod}、{@code storedStatus}，
 * 换算在这两对方法里各做一次，规则在 {@link OfflineReceiptCodes}。
 */
@Getter
@Setter
public class OfflineReceipt {
    public static final String RECORDED = "RECORDED";
    public static final String VOIDED = "VOIDED";
    public static final String REFUNDED = "REFUNDED";

    private Long id;
    private String tenantNo;
    private String recordNo;
    private String entityNo;
    private String storeNo;
    private Long amountMinor;
    private String currency;
    private String method;
    private String orderNo;

    /** 分帐收的是哪一份，收款记到份额时写上；不是分帐为空 */
    private String splitShareNo;

    /** 插件业务单号（餐饮结算单、美业工单等），只作门店内引用，供收款汇总按单号查 */
    private String bizNo;

    /** 业务类型；{@code SV_RECHARGE} 是储值充值收的钱，只能在充值单上撤销 */
    private String bizType;

    private String note;

    /** 实际收款时刻，UTC。 */
    private LocalDateTime receivedAt;

    private String status;
    private Boolean corrected;
    private String recordedBy;

    /** 首次请求体摘要，判「同键不同体」。 */
    private String requestHash;

    /** 留痕，{@link OfflineReceiptEvent} 数组的 JSON */
    private String offlineHistory;

    private Long version;

    /** 建行时间，JVM 本地时间 */
    private LocalDateTime createdAt;

    public String getStoredMethod() {
        return OfflineReceiptCodes.storedMethod(method);
    }

    public void setStoredMethod(String stored) {
        method = OfflineReceiptCodes.shownMethod(stored);
    }

    public String getStoredStatus() {
        return OfflineReceiptCodes.storedStatus(status);
    }

    public void setStoredStatus(String stored) {
        status = OfflineReceiptCodes.shownStatus(stored);
    }
}

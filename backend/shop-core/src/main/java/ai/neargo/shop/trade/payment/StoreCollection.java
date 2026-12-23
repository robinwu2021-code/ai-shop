package ai.neargo.shop.trade.payment;

import lombok.Getter;
import lombok.Setter;

/**
 * 挂在门店零售单上的收款码 / 付款链接 / 指定终端收款（TDD-统一订单与开票资料 AC7 / AC16），存 {@code ord_payment}。
 * 支付单 {@code biz_no} = 子单号，收款成功时落一行；金额是支付域确认的实收，不是端上报的。一张支付单只一行。
 * 这个类只传值，没有自己的表。
 */
@Getter
@Setter
public class StoreCollection {
    private String payOrderNo;
    private String orderNo;
    private String subOrderNo;
    private String entityNo;
    private String storeNo;
    private String currency;
    private Long paidMinor;
    private String payChannel;
    /** 付款方式（{@code PaymentMethods}，扫码篇 AS-4） */
    private String method;
    /** near-pay 收款入口 */
    private String payEntry;
    /** 指定终端收款的卡组织，读的时候从收款尝试表带出 */
    private String cardBrand;
    /** 指定终端收款的卡号遮罩 {@code **** 1234}，读的时候从收款尝试表带出 */
    private String cardMasked;
}

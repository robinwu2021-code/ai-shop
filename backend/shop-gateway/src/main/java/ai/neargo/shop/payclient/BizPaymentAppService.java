package ai.neargo.shop.payclient;

import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.pay.client.PayBizInternalApi.StoreMethods;
import ai.neargo.shop.pay.acquiring.service.MerchantPaymentQueryService.CollectStatus;
import ai.neargo.shop.pay.acquiring.service.MerchantCollectLinkQueryService.LinkPage;
import ai.neargo.shop.pay.acquiring.service.MerchantCollectLinkQueryService.LinkRow;
import ai.neargo.shop.pay.acquiring.service.MerchantPaymentQueryService.Detail;
import ai.neargo.shop.pay.acquiring.service.MerchantPaymentQueryService.Lookup;
import ai.neargo.shop.pay.acquiring.service.MerchantPaymentQueryService.PaymentPage;
import ai.neargo.shop.pay.acquiring.service.MerchantPaymentQueryService.Summary;
import ai.neargo.shop.pay.acquiring.service.PayStatementService.DailyStatement;
import ai.neargo.shop.pay.biz.PayBizFacade.PaymentQuery;
import ai.neargo.shop.pay.biz.PayBizFacade.CollectView;
import ai.neargo.shop.pay.biz.PayBizFacade.QrView;
import ai.neargo.shop.pay.biz.PayBizFacade.RefundView;
import ai.neargo.shop.pay.openapp.service.AppGrantService.GrantView;
import java.util.List;
import java.util.Set;

/**
 * 商家端 · 支付（开发计划 M5a.5）：代客收款、退款、收款日流水、静态收款码、授权第三方。
 * b-app 只调业务服务（{@code /biz/payment/**}），认商家、判权、定当前门店在这里之前完成；内嵌形态直调支付域，独立形态经
 * {@code /internal/pay/v1/biz/**}。操作人由实现取当前登录的商家账号。
 */
public interface BizPaymentAppService {

    record TerminalProfile(String sn, String terminalNo, String merchantNo, String storeNo,
                           String readerKit, String endpoint, String activationProof) {
        @Override public String toString() { return "TerminalProfile[redacted]"; }
    }

    TerminalProfile terminalProfile(String storeNo, String sn);

    List<GrantView> grants(String storeNo);

    GrantView grant(String storeNo, String appNo, Set<String> actions);

    /** 按应用号撤销（near-pay v2 不再用数字授权 id） */
    void revokeGrant(String storeNo, String appNo);

    /**
     * @param bizNo     业务单号（可空，TDD-业务单收款汇总 AC8）
     * @param presentAs QR 显示收款码 / LINK 付款链接（可空 = LINK），near-pay 只记录，收款列表的 payEntry 据此分（订单页 B2）
     */
    CollectView collect(String storeNo, Long amountMinor, String subject, Integer expireMinutes, String bizNo,
                        String presentAs);

    /**
     * 同上，带幂等键（订单改造 C9）：收款单号由门店与请求键算出，near-pay 按它幂等。{@code requestKey} 为空即上一个方法
     */
    default CollectView collect(String storeNo, Long amountMinor, String subject, Integer expireMinutes, String bizNo,
                                String presentAs, String requestKey) {
        return collect(storeNo, amountMinor, subject, expireMinutes, bizNo, presentAs);
    }

    /** 沙箱试卖门店：「＋收款」走它自己的结算，不建快捷支付单 */
    default boolean sandboxStore(String storeNo) {
        return false;
    }

    /**
     * 门店订单出码 / 付款链接（订单改造 C4）：near-pay 建 {@code STORE_ORDER} 收款单，{@code bizNo} 是门店订单号，按
     * {@code outOrderNo} 幂等。金额、单号由 {@code StoreOrderCollectionService} 校验后给出，这里不再校验。
     */
    CollectView collectStoreOrder(String storeNo, long amountMinor, String storeOrderNo, String presentAs,
                                  Integer expireMinutes, String outOrderNo, String subject);

    /**
     * 没有店员在场的门店订单付款链接（行业代顾客要，如美业 H5 预约线上付）：同 {@link #collectStoreOrder} 出 {@code LINK}，
     * 照 {@link #collectStandee} 不带操作员 —— 顾客会话、定时任务里没有店员可记。
     */
    CollectView collectStoreOrderUnattended(String storeNo, long amountMinor, String storeOrderNo, Integer expireMinutes,
                                            String outOrderNo, String subject);

    /** 立牌的码属于哪家门店（顾客扫码，没有登录） */
    PayBizInternalApi.StandeeStore standeeStore(PayBizInternalApi.StandeeRef ref);

    /** 立牌收款：顾客自己付，没有操作员；其余同 {@link #collectStoreOrder} */
    CollectView collectStandee(String storeNo, long amountMinor, String storeOrderNo, PayBizInternalApi.StandeeRef ref,
                               String outOrderNo, String subject);

    /** 本店带某个业务单号的付款链接与储值扣款原始行（TDD-业务单收款汇总） */
    ai.neargo.shop.pay.biz.PayBizFacade.BizReceipts receipts(String storeNo, String bizNo);

    /** 门店付款方式（TDD-门店付款方式-App设置）：门店能用的方式及开关、不可开原因 */
    StoreMethods storeMethods(String storeNo);

    /** 保存开启集合（全开 = 跟随商户）；expectedVersion 取读到的 version */
    StoreMethods saveStoreMethods(String storeNo, String requestNo, Long expectedVersion,
                                                                             List<String> enabledProductCodes);

    PayBizInternalApi.MethodPreferences methodPreferences(String storeNo);

    /**
     * 主体在支付侧的渠道账户（TDD-门店代码与商户渠道展示 C1）。merchantNo 为 null 表示支付侧没有已核验的支付商户，
     * 调用方回退到本地进件表（C4）。调用方须已校验主体归属与 {@code biz:finance}。
     */
    PayBizInternalApi.EntityChannelAccounts entityChannelAccounts(String entityNo);

    PayBizInternalApi.MethodPreferences saveMethodPreferences(String storeNo, String requestNo, long expectedVersion,
            String eligibilityRevision, String mode, List<PayBizInternalApi.MethodChoice> choices);

    List<QrView> qrCodes(String storeNo);

    QrView createQrCode(String storeNo, String kind, String tableRef, Long singleLimitMinor, Long dailyLimitMinor);

    /** @param voidUnpaid 同时作废这张码还没付的单（已打开的付款页立即失效） */
    void disableQrCode(String storeNo, String qrCode, boolean voidUnpaid);

    RefundView requestRefund(String storeNo, String payOrderNo, Long amountMinor, String reason, String outRefundNo);

    List<RefundView> refunds(String storeNo);

    DailyStatement statement(String storeNo, String day);

    // ---- 「收款」Tab：本店支付订单 ----

    PaymentPage paymentOrders(String storeNo, PaymentQuery query);

    Summary paymentSummary(String storeNo, String from, String to);

    Lookup paymentLookup(String storeNo, Long amountMinor, String within, String tradeNoSuffix);

    CollectStatus collectStatus(String storeNo);

    Detail paymentDetail(String storeNo, String payOrderNo);

    Detail paymentRefresh(String storeNo, String payOrderNo);

    // ---- 门店收银台：付款链接（TDD-门店收银台与付款链接 L3–L5） ----

    LinkPage paymentLinks(String storeNo, String status, String cursor, Integer size);

    CollectView reissueLink(String storeNo, String payOrderNo);

    LinkRow voidLink(String storeNo, String payOrderNo, String reason);
}

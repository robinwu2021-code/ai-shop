package ai.neargo.shop.payclient.impl;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.acquiring.service.MerchantPaymentQueryService.CollectStatus;
import ai.neargo.shop.pay.acquiring.service.MerchantCollectLinkQueryService.LinkPage;
import ai.neargo.shop.pay.acquiring.service.MerchantCollectLinkQueryService.LinkRow;
import ai.neargo.shop.pay.acquiring.service.MerchantPaymentQueryService.Detail;
import ai.neargo.shop.pay.acquiring.service.MerchantPaymentQueryService.Lookup;
import ai.neargo.shop.pay.acquiring.service.MerchantPaymentQueryService.PaymentPage;
import ai.neargo.shop.pay.acquiring.service.MerchantPaymentQueryService.Summary;
import ai.neargo.shop.pay.acquiring.service.PayStatementService.DailyStatement;
import ai.neargo.shop.pay.biz.PayBizFacade.PaymentQuery;
import ai.neargo.shop.pay.biz.PayBizFacade.BizReceipts;
import ai.neargo.shop.pay.biz.PayBizFacade.CollectView;
import ai.neargo.shop.pay.biz.PayBizFacade.QrView;
import ai.neargo.shop.pay.biz.PayBizFacade.RefundView;
import ai.neargo.shop.pay.client.PayBizInternalApi.CollectReq;
import ai.neargo.shop.pay.client.PayBizV2InternalApi;
import ai.neargo.shop.pay.client.PayBizV2InternalApi.AppGrant;
import ai.neargo.shop.pay.client.PayBizV2InternalApi.GrantCommand;
import ai.neargo.shop.pay.client.PayBizV2InternalApi.RevokeCommand;
import ai.neargo.shop.pay.client.PayBizV2InternalApi.Granted;
import ai.neargo.shop.pay.client.PayBizV2InternalApi.V2Response;
import ai.neargo.shop.pay.client.PayBizInternalApi.PaymentSearchReq;
import ai.neargo.shop.pay.client.PayBizInternalApi.QrReq;
import ai.neargo.shop.pay.client.PayBizInternalApi.RefundReq;
import ai.neargo.shop.pay.client.PayBizInternalApi.VoidLinkReq;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.pay.client.PortResult;
import ai.neargo.shop.pay.openapp.service.AppGrantService.GrantView;
import ai.neargo.shop.payclient.BizPaymentAppService;
import ai.neargo.shop.spi.platform.AuditLogPort;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;
import ai.neargo.svc.client.ServiceCalls;
import ai.neargo.shop.pay.client.P3Proof;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 独立形态：经 {@code /internal/pay/v1/biz/**} 调支付（开发计划 M5a.5）。门店由调用方给（已按商家授权校验），操作人取当前登录的
 * 商家账号，都显式传过去 —— 支付侧只记、不认人（ADR-045 G9）；业务拒绝原样还原成 {@link BizException}。
 */
@Service
public class RemoteBizPaymentAppService implements BizPaymentAppService {

    private final PayBizInternalApi pay;
    private final PayBizV2InternalApi payV2;
    private final AuditLogPort auditLogPort;
    private SandboxSkuSettlement sandboxSku;

    @Autowired(required = false)
    void setSandboxSku(SandboxSkuSettlement sandboxSku) {
        this.sandboxSku = sandboxSku;
    }

    @Autowired
    public RemoteBizPaymentAppService(PayBizInternalApi pay, PayBizV2InternalApi payV2, AuditLogPort auditLogPort) {
        this.pay = pay;
        this.payV2 = payV2;
        this.auditLogPort = auditLogPort;
    }

    private String terminalEndpoint = "";
    private String activationKey = "";

    @Autowired
    void configureTerminal(@Value("${p3.terminal.url:}") String url, @Value("${p3.activation.key:}") String key) {
        if (!url.isBlank() && !url.matches("https://[A-Za-z0-9.-]+(:[0-9]{1,5})?(/[-A-Za-z0-9_./]*)?")) {
            throw new IllegalArgumentException("Invalid p3.terminal.url");
        }
        terminalEndpoint = url;
        activationKey = key;
    }

    @Override
    public TerminalProfile terminalProfile(String storeNo, String sn) {
        if (terminalEndpoint.isBlank() || activationKey.isBlank() || activationKey.length() < 32) {
            throw BizException.of(ErrorCode.PAY_CHANNEL_UNAVAILABLE);
        }
        var binding = unwrap(() -> pay.terminalProfile(storeNo, new PayBizInternalApi.TerminalLookup(operator(), sn)));
        if (binding == null || !storeNo.equals(binding.storeNo()) || !sn.equals(binding.sn())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        auditLogPort.record("BIZ_PAY_VIEW", storeNo + "/" + sn, "刷卡机激活资料");
        return new TerminalProfile(sn, binding.terminalNo(), binding.merchantNo(), storeNo, binding.readerKit(),
                terminalEndpoint, P3Proof.issue(activationKey, binding, Instant.now().getEpochSecond()));
    }

    /** 本店授权走 v2 内部查询口（含已撤销，按 status 区分） */
    @Override
    public List<GrantView> grants(String storeNo) {
        List<GrantView> result = currentGrants(storeNo).stream().map(RemoteBizPaymentAppService::view).toList();
        auditLogPort.record("BIZ_PAY_VIEW", storeNo, "已授权的第三方");
        return result;
    }

    /** 授权（或改动作）走 v2 内部口；{@code expectedVersion} 取该应用在本店的当前版本，没授权过为 0 */
    @Override
    public GrantView grant(String storeNo, String appNo, Set<String> actions) {
        long expected = find(storeNo, appNo).map(AppGrant::version).orElse(0L);
        Granted g = unwrapV2(() -> payV2.grantApp(storeNo, appNo,
                new GrantCommand(operator(), actions, java.util.UUID.randomUUID().toString(), expected, null)));
        auditLogPort.record("BIZ_PAY_APP_GRANT", storeNo + "/" + appNo, String.valueOf(actions), true);
        return new GrantView(null, g.appNo(), null, g.actions(), g.status(), null);
    }

    /** 按 appNo 撤销；本店没有这个应用的授权报 404 */
    @Override
    public void revokeGrant(String storeNo, String appNo) {
        AppGrant current = find(storeNo, appNo).orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        unwrapV2(() -> payV2.revokeApp(storeNo, appNo,
                new RevokeCommand(operator(), java.util.UUID.randomUUID().toString(), current.version(), "商家撤销")));
        auditLogPort.record("BIZ_PAY_APP_GRANT_REVOKE", storeNo + "/" + appNo, "撤销授权", true);
    }

    private List<AppGrant> currentGrants(String storeNo) {
        List<AppGrant> rows = unwrapV2(() -> payV2.appGrants(storeNo, operator()));
        return rows == null ? List.of() : rows;
    }

    private java.util.Optional<AppGrant> find(String storeNo, String appNo) {
        return currentGrants(storeNo).stream().filter(g -> g.appNo().equals(appNo)).findFirst();
    }

    private static GrantView view(AppGrant g) {
        return new GrantView(null, g.appNo(), g.appName(), g.actions(), g.status(), g.grantedAt());
    }

    @Override
    public CollectView collect(String storeNo, Long amountMinor, String subject, Integer expireMinutes, String bizNo,
                               String presentAs) {
        return collect(storeNo, amountMinor, subject, expireMinutes, bizNo, presentAs, null);
    }

    @Override
    public CollectView collect(String storeNo, Long amountMinor, String subject, Integer expireMinutes, String bizNo,
                               String presentAs, String requestKey) {
        var sandbox = sandbox(storeNo);
        if (sandbox != null) sandbox.reserve(bizNo, amountMinor);
        String out = requestKey == null ? null : collectNo(storeNo, requestKey);
        CollectView result = unwrap(() -> pay.collect(storeNo,
                new CollectReq(operator(), amountMinor, subject, expireMinutes, bizNo, presentAs, null, out)));
        if (sandbox != null) sandbox.bind(bizNo, result.payOrderNo());
        auditLogPort.record("BIZ_PAY_COLLECT", storeNo, "代客收款 " + amountMinor);
        return result;
    }

    /** 「＋收款」收款单号（C9）：{@code BZK} + SHA-256(门店｜请求键) 前 29 位十六进制；与门店订单的 {@code SOC…} 分开 */
    static String collectNo(String storeNo, String requestKey) {
        return ai.neargo.shop.paybridge.CollectionNumbers.of(ai.neargo.shop.paybridge.CollectionNumbers.BIZ_COLLECT,
                storeNo, requestKey);
    }

    @Override
    public CollectView collectStoreOrder(String storeNo, long amountMinor, String storeOrderNo, String presentAs,
                                         Integer expireMinutes, String outOrderNo, String subject) {
        CollectView result = unwrap(() -> pay.collect(storeNo, new CollectReq(operator(), amountMinor, subject, expireMinutes,
                storeOrderNo, presentAs, "STORE_ORDER", outOrderNo)));
        auditLogPort.record("BIZ_PAY_COLLECT", storeNo, "门店订单收款 " + storeOrderNo + " " + amountMinor);
        return result;
    }

    @Override
    public CollectView collectStoreOrderUnattended(String storeNo, long amountMinor, String storeOrderNo,
                                                   Integer expireMinutes, String outOrderNo, String subject) {
        return unwrap(() -> pay.collect(storeNo, new CollectReq(null, amountMinor, subject, expireMinutes, storeOrderNo,
                ai.neargo.shop.trade.service.CollectionEntry.LINK, "STORE_ORDER", outOrderNo)));
    }

    @Override
    public PayBizInternalApi.StandeeStore standeeStore(PayBizInternalApi.StandeeRef ref) {
        return unwrap(() -> pay.standeeStore(ref));
    }

    @Override
    public CollectView collectStandee(String storeNo, long amountMinor, String storeOrderNo, PayBizInternalApi.StandeeRef ref,
                                      String outOrderNo, String subject) {
        return unwrap(() -> pay.collect(storeNo, new CollectReq(null, amountMinor, subject, null, storeOrderNo, "STANDEE",
                "STORE_ORDER", outOrderNo, ref)));
    }

    @Override
    public BizReceipts receipts(String storeNo, String bizNo) {
        BizReceipts result = unwrap(() -> pay.receipts(storeNo, operator(), bizNo));
        auditLogPort.record("BIZ_PAY_VIEW", storeNo + "/" + bizNo, "业务单收款记录");
        return result;
    }

    @Override
    public PayBizInternalApi.StoreMethods storeMethods(String storeNo) {
        PayBizInternalApi.StoreMethods result = unwrap(() -> pay.storeMethods(storeNo, operator()));
        auditLogPort.record("BIZ_PAY_VIEW", storeNo, "门店付款方式");
        return result;
    }

    @Override
    public PayBizInternalApi.StoreMethods saveStoreMethods(String storeNo, String requestNo, Long expectedVersion,
                                                           List<String> enabledProductCodes) {
        PayBizInternalApi.StoreMethods result = unwrap(() -> pay.saveStoreMethods(storeNo,
                new PayBizInternalApi.StoreMethodsReq(operator(), requestNo, expectedVersion, enabledProductCodes)));
        auditLogPort.record("BIZ_PAY_STORE_METHOD", storeNo, "门店付款方式：" + String.join(",", enabledProductCodes), true);
        return result;
    }

    private String sourceScope = "MAIN";

    @Autowired(required = false)
    void setStoreSync(ai.neargo.shop.merchant.paysync.StoreSyncProperties sync) {
        if (sync != null && sync.sourceScope() != null && !sync.sourceScope().isBlank()) this.sourceScope = sync.sourceScope();
    }

    @Override
    public PayBizInternalApi.EntityChannelAccounts entityChannelAccounts(String entityNo) {
        var result = unwrap(() -> pay.entityChannelAccounts(entityNo, sourceScope));
        auditLogPort.record("BIZ_PAY_VIEW", entityNo, "主体渠道账户");
        return result;
    }

    @Override
    public PayBizInternalApi.MethodPreferences methodPreferences(String storeNo) {
        var result = unwrap(() -> pay.methodPreferences(storeNo, operator()));
        auditLogPort.record("BIZ_PAY_VIEW", storeNo, "门店付款方式");
        return result;
    }

    @Override
    public PayBizInternalApi.MethodPreferences saveMethodPreferences(String storeNo, String requestNo, long expectedVersion,
            String eligibilityRevision, String mode, List<PayBizInternalApi.MethodChoice> choices) {
        var result = unwrap(() -> pay.saveMethodPreferences(storeNo,
                new PayBizInternalApi.MethodPreferencesReq(operator(), requestNo, expectedVersion, eligibilityRevision, mode, choices)));
        auditLogPort.record("BIZ_PAY_STORE_METHOD", storeNo, "门店付款方式", true);
        return result;
    }

    @Override
    public List<QrView> qrCodes(String storeNo) {
        List<QrView> result = unwrap(() -> pay.qrCodes(storeNo, operator()));
        auditLogPort.record("BIZ_PAY_VIEW", storeNo, "收款码");
        return result;
    }

    @Override
    public QrView createQrCode(String storeNo, String kind, String tableRef, Long singleLimitMinor, Long dailyLimitMinor) {
        QrView result = unwrap(() -> pay.createQrCode(storeNo, new QrReq(operator(), kind, tableRef, singleLimitMinor, dailyLimitMinor)));
        auditLogPort.record("BIZ_PAY_QR_CREATE", storeNo, kind + (tableRef == null ? "" : " " + tableRef));
        return result;
    }

    @Override
    public void disableQrCode(String storeNo, String qrCode, boolean voidUnpaid) {
        unwrap(() -> pay.disableQrCode(storeNo, qrCode, operator(), voidUnpaid));
        auditLogPort.record("BIZ_PAY_QR_DISABLE", storeNo + "/" + qrCode, voidUnpaid ? "停用收款码并作废未付单" : "停用收款码");
    }

    @Override
    public RefundView requestRefund(String storeNo, String payOrderNo, Long amountMinor, String reason, String outRefundNo) {
        RefundView result = unwrap(() -> pay.requestRefund(storeNo, new RefundReq(operator(), payOrderNo, amountMinor, reason, outRefundNo)));
        var sandbox = sandbox(storeNo);
        if (sandbox != null) sandbox.accept(unwrap(() -> pay.paymentDetail(storeNo, payOrderNo, operator())));
        auditLogPort.record("BIZ_PAY_REFUND", storeNo + "/" + payOrderNo, "原路退款 " + amountMinor, true);
        return result;
    }

    @Override
    public List<RefundView> refunds(String storeNo) {
        List<RefundView> result = unwrap(() -> pay.refunds(storeNo, operator()));
        auditLogPort.record("BIZ_PAY_VIEW", storeNo, "最近退款");
        return result;
    }

    @Override
    public DailyStatement statement(String storeNo, String day) {
        DailyStatement result = unwrap(() -> pay.statement(storeNo, operator(), day));
        auditLogPort.record("BIZ_PAY_VIEW", storeNo, "收款日流水 " + (day == null ? "今天" : day));
        return result;
    }

    @Override
    public PaymentPage paymentOrders(String storeNo, PaymentQuery query) {
        PaymentPage result = unwrap(() -> pay.paymentOrders(storeNo, new PaymentSearchReq(operator(), query)));
        auditLogPort.record("BIZ_PAY_VIEW", storeNo, "收款列表");
        return result;
    }

    @Override
    public Summary paymentSummary(String storeNo, String from, String to) {
        Summary result = unwrap(() -> pay.paymentSummary(storeNo, operator(), from, to));
        auditLogPort.record("BIZ_PAY_VIEW", storeNo, "收款汇总 " + from + "~" + to);
        return result;
    }

    @Override
    public Lookup paymentLookup(String storeNo, Long amountMinor, String within, String tradeNoSuffix) {
        Lookup result = unwrap(() -> pay.paymentLookup(storeNo, operator(), amountMinor, within, tradeNoSuffix));
        auditLogPort.record("BIZ_PAY_VIEW", storeNo, "收款查找");
        return result;
    }

    @Override
    public CollectStatus collectStatus(String storeNo) {
        CollectStatus result = unwrap(() -> pay.collectStatus(storeNo, operator()));
        auditLogPort.record("BIZ_PAY_VIEW", storeNo, "收款能力");
        return result;
    }

    @Override
    public Detail paymentDetail(String storeNo, String payOrderNo) {
        Detail result = unwrap(() -> pay.paymentDetail(storeNo, payOrderNo, operator()));
        var sandbox = sandbox(storeNo);
        if (sandbox != null) sandbox.accept(result);
        auditLogPort.record("BIZ_PAY_VIEW", storeNo + "/" + payOrderNo, "收款详情");
        return result;
    }

    @Override
    public Detail paymentRefresh(String storeNo, String payOrderNo) {
        Detail result = unwrap(() -> pay.paymentRefresh(storeNo, payOrderNo, operator()));
        var sandbox = sandbox(storeNo);
        if (sandbox != null) sandbox.accept(result);
        auditLogPort.record("BIZ_PAY_QUERY", storeNo + "/" + payOrderNo, "收款查单");
        return result;
    }

    @Override
    public boolean sandboxStore(String storeNo) {
        return sandbox(storeNo) != null;
    }

    private SandboxSkuSettlement sandbox(String storeNo) {
        return sandboxSku != null && sandboxSku.appliesTo(storeNo) ? sandboxSku : null;
    }

    @Override
    public LinkPage paymentLinks(String storeNo, String status, String cursor, Integer size) {
        LinkPage result = unwrap(() -> pay.paymentLinks(storeNo, operator(), status, cursor, size));
        auditLogPort.record("BIZ_PAY_VIEW", storeNo, "付款链接记录");
        return result;
    }

    @Override
    public CollectView reissueLink(String storeNo, String payOrderNo) {
        CollectView result = unwrap(() -> pay.reissueLink(storeNo, payOrderNo, operator()));
        auditLogPort.record("BIZ_PAY_COLLECT", storeNo + "/" + payOrderNo, "再次分享付款链接");
        return result;
    }

    @Override
    public LinkRow voidLink(String storeNo, String payOrderNo, String reason) {
        LinkRow result = unwrap(() -> pay.voidLink(storeNo, payOrderNo, new VoidLinkReq(operator(), reason)));
        auditLogPort.record("BIZ_PAY_VOID", storeNo + "/" + payOrderNo, "作废付款链接 " + result.status()
                + (reason == null ? "" : " " + reason));
        return result;
    }

    private static String operator() {
        return SecurityUtils.currentUserNo();
    }

    /** v2 门户回包：{@code code≠0} 是 near-pay 的业务拒绝，原文带出 */
    static <T> T unwrapV2(Supplier<V2Response<T>> call) {
        V2Response<T> r = ServiceCalls.call(ServiceName.PAY, call);
        if (r == null || !r.ok()) {
            throw new ServiceCallException(CallOutcome.REMOTE_ERROR, ServiceName.PAY, 200,
                    r == null ? "near-pay 空回包" : "near-pay 拒绝（" + r.code() + "）：" + r.message());
        }
        return r.data();
    }

    /** 支付的业务拒绝还原成同一个错误码；其他支付客户端（如门店收款就绪）共用 */
    public static <T> T unwrap(Supplier<PortResult<T>> call) {
        PortResult<T> r = ServiceCalls.call(ServiceName.PAY, call);
        if (r.errorCode() != null) {
            ErrorCode code = ErrorCode.valueOf(r.errorCode());
            ErrorCode reason = ai.neargo.shop.payclient.PayRefusals.of(code, r.args());
            // 退款拒绝原因（扫码篇 M6b）翻成具体的错误码，原因已在码里，不再带参数
            if (reason != code) throw BizException.of(reason);
            throw BizException.of(code, r.args() == null ? new Object[0] : r.args().toArray());
        }
        return r.value();
    }
}

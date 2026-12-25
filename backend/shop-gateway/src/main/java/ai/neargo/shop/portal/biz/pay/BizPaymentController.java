package ai.neargo.shop.portal.biz.pay;

import jakarta.validation.constraints.Pattern;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Min;
import jakarta.validation.Valid;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreRefundListService;
import ai.neargo.shop.trade.support.CounterOperator;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.pay.client.PayBizInternalApi.StoreMethods;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.pay.acquiring.service.MerchantCollectLinkQueryService.LinkPage;
import ai.neargo.shop.pay.acquiring.service.MerchantCollectLinkQueryService.LinkRow;
import ai.neargo.shop.pay.acquiring.service.MerchantPaymentQueryService.CollectStatus;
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
import ai.neargo.shop.paybridge.StoreOrderCollectionService;
import ai.neargo.shop.payclient.BizPaymentAppService;
import ai.neargo.shop.payclient.PaymentReadRouter;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 商家端支付（开发计划 M5a.5）：b-app 的收款、退款、流水、收款码、授权第三方只调这里 —— 商家会话 + {@code BizPerms.PAY_*}
 * （与其它商家端同一套账号体系），门店只取 {@link BizContext} 的当前门店（请求头 {@code X-Store-No}，已按授权校验过；F02），
 * 再经 {@link BizPaymentAppService} 调支付。取代直连支付的 {@code /biz/pay}（过渡一个版本后删，M5a.6）。权限码与原端点逐个对应。
 */
@Profile("api")
@RestController
public class BizPaymentController {

    private final BizPaymentAppService app;
    private final PaymentReadRouter reads;
    private final StoreOrderCollectionService collections;
    private final CounterOperator operator;

    public BizPaymentController(BizPaymentAppService app, PaymentReadRouter reads,
            StoreOrderCollectionService collections, CounterOperator operator) {
        this.collections = collections;
        this.operator = operator;
        this.app = app;
        this.reads = reads;
    }

    public record GrantReq(String appNo, Set<String> actions) {
    }

    /**
     * @param bizNo     业务单号（可空）：餐饮结算单、美业工单等，供业务单收款汇总（TDD-业务单收款汇总 AC8）
     * @param presentAs 怎么给顾客（可空）：QR 显示收款码 / LINK 付款链接；不传按 LINK。其余值 near-pay 回 400
     * @param requestKey 幂等键（可空，订单改造 C9）：8–64 位 {@code [A-Za-z0-9_.:-]}。同一个键重放回同一张收款单（换发令牌，
     *                   旧码失效），不会建出第二张；不带照旧每次新建
     */
    public record CollectReq(Long amountMinor, String subject, Integer expireMinutes, String bizNo, String presentAs,
                             String requestKey) {
        public CollectReq(Long amountMinor, String subject, Integer expireMinutes, String bizNo, String presentAs) {
            this(amountMinor, subject, expireMinutes, bizNo, presentAs, null);
        }
    }

    public record VoidLinkReq(String reason) {
    }

    /** @param enabledProductCodes 要开启的产品码（门店至少保留一种）；expectedVersion 取读到的 version */
    public record StoreMethodReq(@NotBlank @Size(max = 48) String requestNo, @NotNull @Min(0) Long expectedVersion,
                                 @NotNull @Size(min = 1, max = 64) List<@NotBlank String> enabledProductCodes) {
    }

    public record MethodChoiceReq(@NotBlank @Size(max = 32) String paymentMethodCode, @NotNull Boolean test) {}

    public record MethodPreferencesReq(@NotBlank @Size(max = 48) String requestNo, @NotNull @Min(0) Long expectedVersion,
            @NotBlank @Size(min = 64, max = 64) String eligibilityRevision, @NotBlank @Size(max = 16) String mode,
            @NotNull @Size(max = 64) List<@NotNull @Valid MethodChoiceReq> enabledMethods) {}

    public record QrReq(String kind, String tableRef, Long singleLimitMinor, Long dailyLimitMinor) {
    }

    /** @param outRefundNo 必传（扫码篇 M6b / Q5：支付服务按它幂等，原来不传时每次点击各算一笔）；同一次确认带同一个 */
    public record RefundReq(String payOrderNo, Long amountMinor, String reason,
                            @NotBlank @Size(max = 64)
                            String outRefundNo) {
    }

    // ---- 授权第三方代本店操作（F44） ----

    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_APP_GRANT + "')")
    @GetMapping("/biz/payment/app-grant")
    public List<GrantView> grants() {
        return app.grants(BizContext.requireStoreNo());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_APP_GRANT + "')")
    @PostMapping("/biz/payment/app-grant")
    public GrantView grant(@RequestBody GrantReq req) {
        return app.grant(BizContext.requireStoreNo(), req.appNo(), req.actions());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_APP_GRANT + "')")
    /** 按应用号撤销：near-pay v2 按 appNo 撤销，不再有数字授权 id */
    @DeleteMapping("/biz/payment/app-grant/{appNo}")
    public void revokeGrant(@PathVariable String appNo) {
        app.revokeGrant(BizContext.requireStoreNo(), appNo);
    }

    public record ProfileRequest(@NotBlank @Pattern(regexp = "[A-Z0-9._-]{1,64}") String sn) {}

    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_COLLECT + "')")
    @PostMapping("/biz/payment/terminal-profile")
    public BizPaymentAppService.TerminalProfile terminalProfile(@RequestBody @Valid ProfileRequest request,
                                                                HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return app.terminalProfile(BizContext.requireStoreNo(), request.sn());
    }

    // ---- 代客收款（F42）：出一张动态收款码（收银台链接，顾客扫了付） ----

    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/payment/collection")
    public StoreOrderCollectionService.Collection collect(@RequestBody CollectReq req) {
        if (req.requestKey() != null && !req.requestKey().matches("[A-Za-z0-9_.:-]{8,64}")) {
            throw ai.neargo.shop.common.BizException.of(ai.neargo.shop.common.ErrorCode.BAD_REQUEST);
        }
        return collections.collect(BizContext.requireMerchantNo(), BizContext.requireStoreNo(),
                operator.currentNo(),
                new StoreOrderCollectionService.QuickCollect(req.amountMinor(), req.subject(), req.expireMinutes(),
                        req.bizNo(), req.presentAs(), req.requestKey()));
    }

    // ---- 本店静态收款码（F45） ----

    /** 门店付款方式（TDD-门店付款方式-App设置）：只有主体属主可读写，门店取当前门店 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_STORE_METHOD + "')")
    @GetMapping("/biz/payment/store-method")
    public StoreMethods storeMethods() {
        return app.storeMethods(BizContext.requireStoreNo());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_STORE_METHOD + "')")
    @PostMapping("/biz/payment/store-method/update")
    public StoreMethods updateStoreMethods(@Valid @RequestBody StoreMethodReq req) {
        return app.saveStoreMethods(BizContext.requireStoreNo(), req.requestNo(), req.expectedVersion(), req.enabledProductCodes());
    }

    /** @deprecated 用 {@code POST /biz/payment/store-method/update}（TDD-零售接口方法合规） */
    @Deprecated
    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_STORE_METHOD + "')")
    @PutMapping("/biz/payment/store-method")
    public StoreMethods saveStoreMethods(@Valid @RequestBody StoreMethodReq req) {
        return updateStoreMethods(req);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_STORE_METHOD + "')")
    @GetMapping("/biz/payment/store-method-preference")
    public PayBizInternalApi.MethodPreferences methodPreferences() {
        return app.methodPreferences(BizContext.requireStoreNo());
    }

    /** @deprecated 用 {@code POST /biz/payment/store-method-preference/update}（TDD-零售接口方法合规） */
    @Deprecated
    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_STORE_METHOD + "')")
    @PutMapping("/biz/payment/store-method-preference")
    public PayBizInternalApi.MethodPreferences saveMethodPreferences(@Valid @RequestBody MethodPreferencesReq req) {
        return updateMethodPreferences(req);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_STORE_METHOD + "')")
    @PostMapping("/biz/payment/store-method-preference/update")
    public PayBizInternalApi.MethodPreferences updateMethodPreferences(@Valid @RequestBody MethodPreferencesReq req) {
        var choices = req.enabledMethods().stream()
                .map(choice -> new PayBizInternalApi.MethodChoice(choice.paymentMethodCode(), choice.test())).toList();
        return app.saveMethodPreferences(BizContext.requireStoreNo(), req.requestNo(), req.expectedVersion(),
                req.eligibilityRevision(), req.mode(), choices);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_QR + "')")
    @GetMapping("/biz/payment/qr-code")
    public List<QrView> qrCodes() {
        return app.qrCodes(BizContext.requireStoreNo());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_QR + "')")
    @PostMapping("/biz/payment/qr-code")
    public QrView createQrCode(@RequestBody QrReq req) {
        return app.createQrCode(BizContext.requireStoreNo(), req.kind(), req.tableRef(), req.singleLimitMinor(),
                req.dailyLimitMinor());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_QR + "')")
    @PostMapping("/biz/payment/qr-code/disabled/update")
    public void updateQrCodeDisabled(@RequestBody @Valid QrRefReq req) {
        app.disableQrCode(BizContext.requireStoreNo(), req.qrCode(), Boolean.TRUE.equals(req.voidUnpaid()));
    }

    /** @deprecated 用 {@code POST /biz/payment/qr-code/disabled/update}（TDD-零售接口方法合规） */
    @Deprecated
    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_QR + "')")
    @PutMapping("/biz/payment/qr-code/disabled")
    public void disableQrCode(@RequestBody @Valid QrRefReq req) {
        updateQrCodeDisabled(req);
    }

    /** 订单领域 N7：属于门店订单的付款只能在订单里退。各端都改用订单退款后再打开，默认关 */
    @Value("${shop.pay.order-refund-only:false}")
    private boolean orderRefundOnly;

    @Autowired(required = false)
    private StoreOrderSettlementService settlements;

    @Autowired(required = false)
    private StoreRefundListService storeRefunds;

    /**
     * 停用收款码：码号在请求体里（09-API设计 §0.6）。停用后扫不开，已打开的付款页还能付完；要立即停就带
     * {@code voidUnpaid=true}，同时作废这张码还没付的单
     */
    public record QrRefReq(@NotBlank String qrCode, Boolean voidUnpaid) {
    }

    // ---- 原路退款（F40）：与开放 API 同一条退款单流程；命中复核时状态是「待平台复核」 ----

    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/payment/refund")
    public RefundView requestRefund(@RequestBody @Valid RefundReq req) {
        if (orderRefundOnly && settlements != null && settlements.orderOfPayment(req.payOrderNo()) != null) {
            throw ai.neargo.shop.common.BizException.of(ai.neargo.shop.common.ErrorCode.STORE_ORDER_REFUND_REQUIRED);
        }
        return app.requestRefund(BizContext.requireStoreNo(), req.payOrderNo(), req.amountMinor(), req.reason(),
                req.outRefundNo());
    }

    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/payment/refund")
    public List<RefundView> refunds() {
        var recent = app.refunds(BizContext.requireStoreNo());
        if (storeRefunds == null || recent.isEmpty()) return recent;
        var sources = storeRefunds.paySources(BizContext.requireMerchantNo(),
                recent.stream().map(RefundView::payRefundNo).toList());
        return recent.stream().map(r -> {
            var source = sources.get(r.payRefundNo());
            return source == null ? r : r.from(source.storeOrderNo(), source.payOrderNo());
        }).toList();
    }

    // ---- 本店收款日流水（F43）。day 不传 = 门店市场的「今天」 ----

    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_STATEMENT + "')")
    @GetMapping("/biz/payment/statement")
    public DailyStatement statement(@RequestParam(required = false) String day) {
        return app.statement(BizContext.requireStoreNo(), day);
    }

    // ---- 「收款」Tab：本店支付订单（TDD-B端收款订单与商城接口对齐 P1）。日期是门店市场的 yyyy-MM-dd，不传 = 今天 ----

    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/payment/orders")
    public PaymentPage paymentOrders(@RequestParam(required = false) String from,
                                     @RequestParam(required = false) String to,
                                     @RequestParam(required = false) List<String> source,
                                     @RequestParam(required = false) List<String> channel,
                                     @RequestParam(required = false) List<String> status,
                                     @RequestParam(required = false) Long amountMin,
                                     @RequestParam(required = false) Long amountMax,
                                     @RequestParam(required = false) String q,
                                     @RequestParam(required = false) String cursor,
                                     @RequestParam(required = false) Integer size,
                                     @RequestParam(required = false) List<String> payEntryGroup,
                                     @RequestParam(required = false) List<String> payState,
                                     @RequestHeader(value = PaymentReadRouter.HEADER, required = false) String environment) {
        // 订单改造 Q2：按收款入口分组（CARD/LINK/ONLINE/SCAN）、付款状态维度代码筛，原样转给 near-pay
        return reads.orders(environment, new PaymentQuery(from, to, source, channel, status, amountMin, amountMax, q,
                cursor, size, payEntryGroup, payState));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.PAY_STATEMENT + "')")
    @GetMapping("/biz/payment/orders/summary")
    public Summary paymentSummary(@RequestParam(required = false) String from,
                                  @RequestParam(required = false) String to,
                                  @RequestHeader(value = PaymentReadRouter.HEADER, required = false) String environment) {
        return reads.summary(environment, from, to);
    }

    /** 顾客说「我付了」：传 tradeNoSuffix（≥6 位）按交易号找；否则按 amountMinor + within（10m / 1h / today） */
    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/payment/orders/lookup")
    public Lookup paymentLookup(@RequestParam(required = false) Long amountMinor,
                                @RequestParam(required = false) String within,
                                @RequestParam(required = false) String tradeNoSuffix,
                                @RequestHeader(value = PaymentReadRouter.HEADER, required = false) String environment) {
        return reads.lookup(environment, amountMinor, within, tradeNoSuffix);
    }

    /** 本店是否已开通收款（有生效的收款商户绑定）及已开通的渠道：「收款」Tab 据此决定给列表还是给开通入口 */
    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/payment/collect-status")
    public CollectStatus collectStatus(@RequestHeader(value = PaymentReadRouter.HEADER, required = false) String environment) {
        return reads.status(environment);
    }

    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/payment/orders/{payOrderNo}")
    public Object paymentDetail(@PathVariable String payOrderNo,
            @RequestHeader(value = PaymentReadRouter.HEADER, required = false) String environment) {
        Detail detail = reads.detail(environment, payOrderNo);
        if (BizContext.current().can(BizPerms.PAY_ORDER_VIEW)) return detail;
        return ownStatus(detail, operator::isCurrent, payOrderNo);
    }

    public record OwnStatus(String payOrderNo, String status, String currency, long paidMinor) {}

    static OwnStatus ownStatus(Detail detail, Predicate<String> mine, String no) {
        var row = detail == null ? null : detail.row();
        if (row == null || row.operatorNo() == null || !mine.test(row.operatorNo())
                || !row.payOrderNo().equals(no)) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return new OwnStatus(no, row.status(), row.currency(), row.paidMinor());
    }

    /** 待确认的单「立即查询结果」：向渠道查单补账，返回查后的详情 */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/payment/orders/{payOrderNo}/query")
    public Detail paymentRefresh(@PathVariable String payOrderNo) {
        return app.paymentRefresh(BizContext.requireStoreNo(), payOrderNo);
    }

    // ---- 门店收银台：付款链接记录、再次分享、作废（TDD-门店收银台与付款链接 L3–L5） ----

    /** 本店付款链接，按创建时间倒序；status = PENDING / PAID / EXPIRED / VOIDED，不传 = 全部 */
    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/payment/links")
    public LinkPage paymentLinks(@RequestParam(required = false) String status,
                                 @RequestParam(required = false) String cursor,
                                 @RequestParam(required = false) Integer size) {
        return app.paymentLinks(BizContext.requireStoreNo(), status, cursor, size);
    }

    /** 再次分享：同一张支付单换发新令牌，旧链接作废；只允许待付款 */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/payment/links/{payOrderNo}/reissue")
    public CollectView reissueLink(@PathVariable String payOrderNo) {
        return app.reissueLink(BizContext.requireStoreNo(), payOrderNo);
    }

    /** 作废：先查单再关单；关前查到已付返回 status=PAID（不作废，要退走退款） */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/payment/links/{payOrderNo}/void")
    public LinkRow voidLink(@PathVariable String payOrderNo, @RequestBody(required = false) VoidLinkReq req) {
        return app.voidLink(BizContext.requireStoreNo(), payOrderNo, req == null ? null : req.reason());
    }
}

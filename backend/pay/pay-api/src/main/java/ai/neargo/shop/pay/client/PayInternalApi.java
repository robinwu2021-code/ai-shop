package ai.neargo.shop.pay.client;

import ai.neargo.shop.spi.trade.PricingFundingCapabilities;
import ai.neargo.shop.spi.settle.OrdinaryPaymentPort;
import ai.neargo.shop.spi.settle.OrdinaryRefundPort;
import ai.neargo.shop.spi.settle.SettlePort;

import ai.neargo.shop.pay.entitlement.dto.LifecycleViews.ReminderPage;

import ai.neargo.shop.spi.entitlement.EntitlementCapabilityPort;
import ai.neargo.shop.spi.entitlement.EntitlementOwnerRegistryPort.OwnerRef;
import ai.neargo.shop.pay.entitlement.dto.LifecycleViews.ExpireResult;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.spi.entitlement.EntitlementSaleReservationPort.SaleView;
import ai.neargo.shop.spi.entitlement.EntitlementGrantPort;
import ai.neargo.shop.spi.entitlement.EntitlementUsePort;
import ai.neargo.shop.spi.entitlement.EntitlementUseFactsPort;
import ai.neargo.shop.pay.entitlement.dto.IssueBatchViews;

import ai.neargo.shop.pay.dto.FeeRuleVO;
import ai.neargo.shop.pay.dto.FinanceVOs.SettleInvoiceVO;
import ai.neargo.shop.pay.entitlement.dto.ManagedTemplateView;
import ai.neargo.shop.pay.entitlement.dto.CatalogViews.PublishedVersionView;
import ai.neargo.shop.pay.entitlement.dto.IssuePolicyViews.PolicyView;
import ai.neargo.shop.spi.entitlement.EntitlementCatalogPort.PublishedDefinition;
import ai.neargo.shop.pay.client.PayEntitlementRequests.ListTemplates;
import ai.neargo.shop.pay.client.PayEntitlementRequests.GetTemplate;
import ai.neargo.shop.pay.client.PayEntitlementRequests.CreateTemplate;
import ai.neargo.shop.pay.client.PayEntitlementRequests.DraftTemplate;
import ai.neargo.shop.pay.client.PayEntitlementRequests.PublishTemplate;
import ai.neargo.shop.pay.client.PayEntitlementRequests.StatusTemplate;
import ai.neargo.shop.pay.client.PayEntitlementRequests.ConfigureIssue;
import ai.neargo.shop.pay.client.PayEntitlementRequests.CatalogVersion;
import ai.neargo.shop.pay.client.PayEntitlementRequests.ValidateCatalogReference;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.PostExchange;

/**
 * 支付域独立进程（pay-svc）对外的全部内部端点，调用方是主应用。
 *
 * <p>支付域自己<b>不知道</b>它跑在哪种形态里（{@code PayHasNoControllerTest} 盯着这一条）——
 * 这里只描述这几个端点长什么样；用不用它、何时用，是主应用装配时决定的。
 *
 * <p>放在 pay-domain 而不是 shop-app：服务端（pay-svc）与客户端（shop-app）都看得见它，
 * 两边的请求体 {@link IssueReq} / {@link RejectReq} 也就只有这一份 —— 此前是服务端一份 public record、
 * 客户端一份 private record，字段名靠人对齐。
 *
 * <h2>不要给写操作加重试</h2>
 * {@code issue} / {@code reject} 只能从 PENDING 出发，重复执行第二次会失败或产生重复记录；
 * 在有幂等键之前，超时之后「成没成」只能由人去查。{@code @Retryable} 只允许加在 GET 方法上。
 */
public interface PayInternalApi {
    @PostExchange(PayInternalPaths.ORDINARY_REFUND_REQUEST)
    OrdinaryRefundPort.Receipt ordinaryRefundRequest(@RequestBody OrdinaryRefundPort.Execution request);

    @PostExchange(PayInternalPaths.ORDINARY_REFUND_QUERY)
    OrdinaryRefundPort.Receipt ordinaryRefundQuery(@RequestBody OrdinaryRefundPort.Execution request);

    @PostExchange(PayInternalPaths.ORDINARY_PAYMENT_INITIATE)
    SettlePort.PayInitResult ordinaryPaymentInitiate(@RequestBody PayOrdinaryPaymentRequests.Initiate request);

    @PostExchange(PayInternalPaths.ORDINARY_PAYMENT_OPEN)
    OrdinaryPaymentPort.Attempt ordinaryPaymentOpen(@RequestBody SettlePort.PaymentOpen request);

    @PostExchange(PayInternalPaths.ORDINARY_PAYMENT_QUERY)
    OrdinaryPaymentPort.Lookup ordinaryPaymentQuery(@RequestBody OrdinaryPaymentPort.Reference request);

    @PostExchange(PayInternalPaths.ORDINARY_PAYMENT_REFRESH)
    OrdinaryPaymentPort.Lookup ordinaryPaymentRefresh(@RequestBody OrdinaryPaymentPort.Reference request);

    @PostExchange(PayInternalPaths.ORDINARY_PAYMENT_SUCCESS)
    OrdinaryPaymentPort.Lookup ordinaryPaymentSuccess(@RequestBody OrdinaryPaymentPort.OrderReference request);

    @PostExchange(PayInternalPaths.ORDINARY_PAYMENT_CHANNEL_QUERY)
    OrdinaryPaymentPort.ChannelEvidence ordinaryPaymentChannelQuery(@RequestBody OrdinaryPaymentPort.Reference request);

    @PostExchange(PayInternalPaths.LEGACY_TEMPLATE_ARCHIVE)
    ai.neargo.shop.pay.migration.dto.LegacyCouponTemplateViews.Snapshot legacyTemplateArchive(@RequestBody PayLegacyTemplateRequests.Archive request);
    @PostExchange(PayInternalPaths.LEGACY_ISSUE_CREATE)
    ai.neargo.shop.pay.migration.dto.LegacyCouponIssueViews.View legacyIssue(@RequestBody PayLegacyIssueRequests.Issue request);
    @PostExchange(PayInternalPaths.LEGACY_ISSUE_GET)
    ai.neargo.shop.pay.migration.dto.LegacyCouponIssueViews.View legacyIssueGet(@RequestBody PayLegacyIssueRequests.Get request);
    @PostExchange(PayInternalPaths.LEGACY_ISSUE_RESUME)
    ai.neargo.shop.pay.migration.dto.LegacyCouponIssueViews.View legacyIssueResume(@RequestBody PayLegacyIssueRequests.Resume request);
    @PostExchange(PayInternalPaths.LEGACY_ISSUE_LIST)
    java.util.List<ai.neargo.shop.pay.migration.dto.LegacyCouponIssueViews.View> legacyIssueList(@RequestBody PayLegacyIssueRequests.History request);
    @PostExchange(PayInternalPaths.LEGACY_TEMPLATE_GET)
    ai.neargo.shop.pay.migration.dto.LegacyCouponTemplateViews.Snapshot legacyTemplateGet(@RequestBody PayLegacyTemplateRequests.Get request);
    @PostExchange(PayInternalPaths.LEGACY_TEMPLATE_STATUS)
    ai.neargo.shop.pay.migration.dto.LegacyCouponTemplateViews.Snapshot legacyTemplateStatus(@RequestBody PayLegacyTemplateRequests.Status request);
    @PostExchange(PayInternalPaths.LEGACY_TEMPLATE_SAVE)
    ai.neargo.shop.pay.migration.dto.LegacyCouponTemplateViews.Snapshot legacyTemplateSave(@RequestBody PayLegacyTemplateRequests.Save request);
    @PostExchange(PayInternalPaths.HISTORY_RETURN_REVERSE)
    ai.neargo.shop.spi.entitlement.LegacyCouponHistoricalReturnPort.Receipt historicalReturnReverse(@RequestBody PayHistoricalReturnRequests.Query request);
    @PostExchange(PayInternalPaths.HISTORY_RETURN_QUERY)
    ai.neargo.shop.spi.entitlement.LegacyCouponHistoricalReturnPort.Receipt historicalReturnQuery(@RequestBody PayHistoricalReturnRequests.Query request);

    /** 全部费率版本，含历史 */
    @GetExchange(PayInternalPaths.FEE_RULES)
    List<FeeRuleVO> feeRules();

    /** 某一时刻生效的费率：{@code 经营模式|流量来源 → 费率（基点）} */
    @GetExchange(PayInternalPaths.FEE_RULES_EFFECTIVE)
    Map<String, Integer> effectiveRates(@RequestParam("at") long at);

    /**
     * status / keyword 为 {@code null} 时不带这个参数（服务端按「不筛」处理）。
     *
     * @param merchantScope <b>必填</b>：调用方当前账号能看的主体（F10 · Review R10）。独立形态下 pay-svc 没有数据域拦截器，
     *                      收窄条件由主应用算好显式传入、pay-svc 强制按它过滤；缺了就拒。编码见 {@link #encodeMerchantScope}
     */
    @GetExchange(PayInternalPaths.SETTLE_INVOICES)
    PageData<SettleInvoiceVO> settleInvoices(@RequestParam(value = "status", required = false) String status,
                                             @RequestParam(value = "keyword", required = false) String keyword,
                                             @RequestParam("page") long page,
                                             @RequestParam("size") long size,
                                             @RequestParam("merchantScope") String merchantScope);

    /** 不限主体 */
    String MERCHANT_SCOPE_ALL = "*";

    /**
     * 主体范围的线上编码：{@code null} = 不限 → {@code "*"}；空集 = 一个都不能看 → 空串；否则逗号分隔。
     * 「不限」与「一个都没有」必须分得开 —— 两者都编码成空的话，越权就藏在这里。
     */
    static String encodeMerchantScope(java.util.Set<String> merchantNos) {
        return merchantNos == null ? MERCHANT_SCOPE_ALL : String.join(",", new java.util.TreeSet<>(merchantNos));
    }

    /** {@link #encodeMerchantScope} 的逆。{@code null} 返回值 = 不限 */
    static java.util.Set<String> decodeMerchantScope(String encoded) {
        if (MERCHANT_SCOPE_ALL.equals(encoded)) {
            return null;
        }
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (String no : encoded.split(",")) {
            if (!no.isBlank()) {
                out.add(no.trim());
            }
        }
        return out;
    }

    @PostExchange(PayInternalPaths.SETTLE_INVOICE_ISSUE)
    SettleInvoiceVO issue(@PathVariable("invoiceNo") String invoiceNo, @RequestBody IssueReq req);

    @PostExchange(PayInternalPaths.SETTLE_INVOICE_REJECT)
    SettleInvoiceVO reject(@PathVariable("invoiceNo") String invoiceNo, @RequestBody RejectReq req);

    record IssueReq(String serialNo, String operatorNo) {
    }

    record RejectReq(String reason, String operatorNo) {
    }
    @PostExchange(PayInternalPaths.ENT_LIST)
    PageData<ManagedTemplateView> entTemplates(@RequestBody ListTemplates request);

    @PostExchange(PayInternalPaths.ENT_GET)
    ManagedTemplateView entTemplate(@RequestBody GetTemplate request);

    @PostExchange(PayInternalPaths.ENT_CREATE)
    ManagedTemplateView entCreate(@RequestBody CreateTemplate request);

    @PostExchange(PayInternalPaths.ENT_DRAFT)
    ManagedTemplateView entDraft(@RequestBody DraftTemplate request);

    @PostExchange(PayInternalPaths.ENT_PUBLISH)
    PublishedVersionView entPublish(@RequestBody PublishTemplate request);

    @PostExchange(PayInternalPaths.ENT_STATUS)
    ManagedTemplateView entStatus(@RequestBody StatusTemplate request);

    @PostExchange(PayInternalPaths.ENT_POLICY)
    PolicyView entIssuePolicy(@RequestBody ConfigureIssue request);

    @PostExchange(PayInternalPaths.ENT_VERSION)
    PublishedDefinition entVersion(@RequestBody CatalogVersion request);

    @PostExchange(PayInternalPaths.ENT_REFERENCE)
    PublishedDefinition entReference(@RequestBody ValidateCatalogReference request);

    @PostExchange(PayInternalPaths.ENT_GRANT_PREPARE)
    EntitlementGrantPort.GrantView entGrantPrepare(@RequestBody PayEntitlementRequests.GrantPrepare request);

    @PostExchange(PayInternalPaths.ENT_GRANT_COMMIT)
    EntitlementGrantPort.GrantView entGrantCommit(@RequestBody PayEntitlementRequests.GrantCommit request);

    @PostExchange(PayInternalPaths.ENT_GRANT_ABORT)
    EntitlementGrantPort.GrantView entGrantAbort(@RequestBody PayEntitlementRequests.GrantAbort request);

    @PostExchange(PayInternalPaths.ENT_GRANT_QUERY)
    EntitlementGrantPort.GrantView entGrantQuery(@RequestBody PayEntitlementRequests.GrantQuery request);

    @PostExchange(PayInternalPaths.ENT_USE_QUOTE)
    EntitlementUsePort.QuoteView entQuote(@RequestBody PayEntitlementRequests.UseQuote request);

    @PostExchange(PayInternalPaths.ENT_USE_PREVIEW)
    EntitlementUsePort.PreviewView entPreview(@RequestBody PayEntitlementRequests.UsePreview request);

    @PostExchange(PayInternalPaths.ENT_USE_PREPARE)
    EntitlementUsePort.HoldView entUsePrepare(@RequestBody PayEntitlementRequests.UsePrepare request);

    @PostExchange(PayInternalPaths.ENT_USE_COMMIT)
    EntitlementUsePort.UseReceipt entUseCommit(@RequestBody PayEntitlementRequests.UseCommit request);

    @PostExchange(PayInternalPaths.ENT_USE_RELEASE)
    EntitlementUsePort.HoldView entUseRelease(@RequestBody PayEntitlementRequests.UseRelease request);

    @PostExchange(PayInternalPaths.ENT_USE_REVERSE)
    EntitlementUsePort.UseReceipt entReverse(@RequestBody PayEntitlementRequests.UseReverse request);

    @PostExchange(PayInternalPaths.ENT_USE_REVERSE_QUERY)
    EntitlementUsePort.ReversalView entReverseQuery(@RequestBody PayEntitlementRequests.ReverseQuery request);

    @PostExchange(PayInternalPaths.ENT_USE_QUERY)
    EntitlementUsePort.HoldView entUseQuery(@RequestBody PayEntitlementRequests.UseQuery request);

    @PostExchange(PayInternalPaths.ENT_USE_FACTS)
    EntitlementUseFactsPort.UseFact entUseFacts(@RequestBody PayEntitlementRequests.UseFacts request);

    @PostExchange(PayInternalPaths.ENT_PAYMENT_ATTEMPTS)
    PayEntitlementResponses.PaymentAttemptView entPaymentAttempts(
            @RequestBody PayEntitlementRequests.PaymentAttempts request);

    @PostExchange(PayInternalPaths.ENT_BATCH_CREATE)
    IssueBatchViews.BatchView entBatchCreate(@RequestBody PayEntitlementRequests.BatchCreate request);

    @PostExchange(PayInternalPaths.ENT_BATCH_GET)
    IssueBatchViews.BatchView entBatchGet(@RequestBody PayEntitlementRequests.BatchGet request);

    @PostExchange(PayInternalPaths.ENT_BATCH_RESUME)
    IssueBatchViews.BatchView entBatchResume(@RequestBody PayEntitlementRequests.BatchResume request);

    @PostExchange(PayInternalPaths.SALE_RESERVE)
    SaleView saleReserve(@RequestBody PaySaleRequests.Reserve request);
    @PostExchange(PayInternalPaths.SALE_RELEASE)
    SaleView saleRelease(@RequestBody PaySaleRequests.Release request);
    @PostExchange(PayInternalPaths.SALE_QUERY)
    SaleView saleQuery(@RequestBody PaySaleRequests.Query request);
    @PostExchange(PayInternalPaths.LIFECYCLE_EXPIRE)
    ExpireResult entitlementExpire(@RequestBody PayLifecycleRequests.Expire request);
    @PostExchange(PayInternalPaths.OWNER_RESOLVE)
    OwnerRef entitlementOwnerResolve(@RequestBody PayOwnerRequests.Resolve request);
    @PostExchange(PayInternalPaths.ENT_PRICING_CAPABILITIES)
    PricingFundingCapabilities.Snapshot couponPricingCapabilities(@RequestBody PayCapabilityRequests.Pricing request);
    @PostExchange(PayInternalPaths.ENT_CAPABILITIES)
    EntitlementCapabilityPort.Status entitlementCapabilities(@RequestBody PayCapabilityRequests.Status request);
    @PostExchange(PayInternalPaths.LIFECYCLE_REMINDERS)
    ReminderPage entitlementExpiringSoon(@RequestBody PayLifecycleRequests.Reminders request);
    @PostExchange(PayInternalPaths.MIGRATION_IMPORT)
    ai.neargo.shop.pay.migration.dto.MigrationImportViews.ImportView migrationImport(@RequestBody PayMigrationRequests.Import request);
    @PostExchange(PayInternalPaths.MIGRATION_IMPORT_GET)
    ai.neargo.shop.pay.migration.dto.MigrationImportViews.ImportView migrationImportGet(@RequestBody PayMigrationRequests.PlanGet request);
    @PostExchange(PayInternalPaths.MIGRATION_PLAN)
    ai.neargo.shop.pay.migration.dto.MigrationPlanViews.PlanView migrationPlan(@RequestBody PayMigrationRequests.Plan request);
    @PostExchange(PayInternalPaths.MIGRATION_PLAN_PREPARED)
    ai.neargo.shop.spi.entitlement.LegacyCouponMigrationPlan migrationPlanPrepared(@RequestBody PayMigrationRequests.PlanGet request);
    @PostExchange(PayInternalPaths.MIGRATION_PLAN_GET)
    ai.neargo.shop.pay.migration.dto.MigrationPlanViews.PlanView migrationPlanGet(@RequestBody PayMigrationRequests.PlanGet request);
    @PostExchange(PayInternalPaths.MIGRATION_PLAN_VERIFY)
    ai.neargo.shop.pay.migration.dto.MigrationPlanViews.PlanView migrationPlanVerify(@RequestBody PayMigrationRequests.PlanGet request);
    @PostExchange(PayInternalPaths.MIGRATION_STAGE)
    ai.neargo.shop.pay.migration.dto.MigrationStageViews.StageView migrationStage(@RequestBody PayMigrationRequests.Stage request);
    @PostExchange(PayInternalPaths.MIGRATION_STAGE_GET)
    ai.neargo.shop.pay.migration.dto.MigrationStageViews.StageView migrationStageGet(@RequestBody PayMigrationRequests.Get request);
    @PostExchange(PayInternalPaths.MIGRATION_STAGE_VERIFY)
    ai.neargo.shop.pay.migration.dto.MigrationStageViews.Verification migrationStageVerify(@RequestBody PayMigrationRequests.Get request);
    @PostExchange(PayInternalPaths.MIGRATION_STAGE_MANIFEST)
    ai.neargo.shop.pay.migration.dto.MigrationStageViews.ManifestStageView migrationStageManifest(@RequestBody PayMigrationRequests.Stage request);
    @PostExchange(PayInternalPaths.MIGRATION_STAGE_ASSESS)
    ai.neargo.shop.pay.migration.service.LegacyCouponMigrationNormalizer.Report migrationStageAssess(
            @RequestBody PayMigrationRequests.Get request);
    @PostExchange(PayInternalPaths.MIGRATION_ALIAS_COMPARE)
    ai.neargo.shop.pay.migration.service.LegacyCouponAliasComparator.Comparison migrationAliasCompare(@RequestBody PayMigrationRequests.AliasPair request);
    @PostExchange(PayInternalPaths.MIGRATION_ALIAS_RECOGNIZE)
    ai.neargo.shop.pay.migration.dto.MigrationAliasViews.AliasView migrationAliasRecognize(@RequestBody PayMigrationRequests.AliasRecognition request);
    @PostExchange(PayInternalPaths.MIGRATION_ALIAS_GET)
    ai.neargo.shop.pay.migration.dto.MigrationAliasViews.AliasView migrationAliasGet(@RequestBody PayMigrationRequests.AliasGet request);
    @PostExchange(PayInternalPaths.LEGACY_COUPON_SNAPSHOT)
    ai.neargo.shop.spi.entitlement.LegacyCouponUsePort.Snapshot legacyCouponSnapshot(
            @RequestBody PayLegacyCouponRequests.SnapshotRequest request);
    @PostExchange(PayInternalPaths.LEGACY_COUPON_ESTIMATE)
    ai.neargo.shop.spi.entitlement.LegacyCouponUsePort.Estimate legacyCouponEstimate(
            @RequestBody PayLegacyCouponRequests.EstimateRequest request);
    @PostExchange(PayInternalPaths.LEGACY_COUPON_QUOTE)
    ai.neargo.shop.spi.entitlement.LegacyCouponUsePort.Quote legacyCouponQuote(
            @RequestBody PayLegacyCouponRequests.PrepareRequest request);
    @PostExchange(PayInternalPaths.LEGACY_COUPON_PREPARE)
    ai.neargo.shop.spi.entitlement.LegacyCouponUsePort.Operation legacyCouponPrepare(
            @RequestBody PayLegacyCouponRequests.PrepareRequest request);
    @PostExchange(PayInternalPaths.LEGACY_COUPON_COMMIT)
    ai.neargo.shop.spi.entitlement.LegacyCouponUsePort.Operation legacyCouponCommit(
            @RequestBody PayLegacyCouponRequests.CompleteRequest request);
    @PostExchange(PayInternalPaths.LEGACY_COUPON_RELEASE)
    ai.neargo.shop.spi.entitlement.LegacyCouponUsePort.Operation legacyCouponRelease(
            @RequestBody PayLegacyCouponRequests.CompleteRequest request);
    @PostExchange(PayInternalPaths.LEGACY_COUPON_REVERSE)
    ai.neargo.shop.spi.entitlement.LegacyCouponUsePort.Operation legacyCouponReverse(
            @RequestBody PayLegacyCouponRequests.CompleteRequest request);
    @PostExchange(PayInternalPaths.LEGACY_COUPON_QUERY)
    ai.neargo.shop.spi.entitlement.LegacyCouponUsePort.Operation legacyCouponQuery(
            @RequestBody PayLegacyCouponRequests.Query request);
}

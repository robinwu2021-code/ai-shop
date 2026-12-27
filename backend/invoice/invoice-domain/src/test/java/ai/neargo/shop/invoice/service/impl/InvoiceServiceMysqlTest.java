package ai.neargo.shop.invoice.service.impl;

import ai.neargo.shop.spi.invoice.InvoicePort.RefundAdjustment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.otp.service.OtpSendService;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.invoice.service.InvoiceDeliveryService;
import ai.neargo.shop.print.api.DownloadGrant;
import ai.neargo.shop.print.api.ExportSourceType;
import ai.neargo.shop.print.api.ExportCommand;
import ai.neargo.shop.print.api.ExportSource;
import ai.neargo.shop.print.api.PdfOutputProfile;
import ai.neargo.shop.print.api.PrintOperation;
import ai.neargo.shop.print.api.PrintOperationStatus;
import ai.neargo.shop.print.api.dto.PrintExportDtos.ExportQuery;
import ai.neargo.shop.print.api.dto.PrintExportDtos.ExportView;
import ai.neargo.shop.print.api.PrintExportFacade;
import ai.neargo.shop.print.api.PrintQueryService;
import ai.neargo.shop.spi.notify.MailPort;
import ai.neargo.shop.spi.notify.SendResult;
import java.net.URI;
import ai.neargo.shop.invoice.dto.InvoiceApplicationDtos.IssueApplicationReq;
import ai.neargo.shop.invoice.dto.InvoiceApplicationDtos.ReviseApplicationReq;
import ai.neargo.shop.invoice.dto.InvoiceApplicationDtos.SubmitApplicationReq;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.ActivateCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.CreateAccountCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.CredentialsCommand;
import ai.neargo.shop.invoice.dto.InvoiceDtos.BuyerReq;
import ai.neargo.shop.invoice.service.InvoiceApplicationService;
import ai.neargo.shop.invoice.service.InvoiceChannelService;

import ai.neargo.secret.api.KeyOwner;
import ai.neargo.secret.api.SecretNamespace;
import ai.neargo.secret.api.SecretRef;
import ai.neargo.secret.api.SecretVault;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.DomainEvent;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.invoice.dto.InvoiceDtos.InvoiceChoiceReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.InvoiceQuery;
import ai.neargo.shop.invoice.dto.InvoiceDtos;
import ai.neargo.shop.invoice.dto.InvoiceDtos.InvoiceVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.SaveCarrierReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.StoreItemReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.StoreSettingsReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.StoreSettingsVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.NumberRangeReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.OpsInvoiceQuery;
import ai.neargo.shop.invoice.dto.InvoiceDtos.OpsSellerQuery;
import ai.neargo.shop.invoice.dto.InvoiceDtos.OpsSellerVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.OpsTransmissionQuery;
import ai.neargo.shop.invoice.dto.InvoiceDtos.RegimeProfileReq;
import ai.neargo.shop.invoice.entity.IvcInvoice;
import ai.neargo.shop.invoice.gateway.InvoiceGateway;
import ai.neargo.shop.invoice.gateway.InvoiceGateway.GatewayReceipt;
import ai.neargo.shop.invoice.gateway.AccountCapability;
import ai.neargo.shop.invoice.gateway.InvoiceGateways;
import ai.neargo.shop.invoice.gateway.ProviderException;
import ai.neargo.shop.invoice.gateway.ProviderProfile;
import ai.neargo.shop.invoice.gateway.QueryCapability;
import ai.neargo.shop.invoice.gateway.RevokeStatusCapability;
import ai.neargo.shop.invoice.gateway.RangeCapability;
import ai.neargo.shop.invoice.mapper.InvoiceMappers.InvoiceMapper;
import ai.neargo.shop.invoice.port.InvoicePrintSourceFactsPortImpl;
import ai.neargo.shop.invoice.regime.InvoiceRegimes;
import ai.neargo.shop.invoice.service.InvoiceBuyerService;
import ai.neargo.shop.invoice.service.InvoiceService;
import ai.neargo.shop.invoice.service.InvoiceSetupService;
import ai.neargo.shop.invoice.service.InvoiceStoreSetupService;
import ai.neargo.shop.invoice.service.InvoiceTransmissionService;
import ai.neargo.shop.invoice.regime.tw.TwEguiRegime;
import ai.neargo.shop.invoice.regime.tw.TwPeriods;
import ai.neargo.shop.print.api.BusinessPrintFactReady;
import ai.neargo.shop.print.api.GuardDecision;
import ai.neargo.shop.print.api.PrintScope;
import ai.neargo.shop.print.api.PrintSourceReference;
import ai.neargo.shop.print.api.Printability;
import ai.neargo.shop.spi.invoice.InvoicePort.Buyer;
import ai.neargo.shop.spi.invoice.InvoicePort.InvoiceReceipt;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import ai.neargo.shop.spi.invoice.InvoiceSourcePort;
import ai.neargo.shop.spi.invoice.InvoiceSourcePort.BuyerSource;
import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.DataPermissionInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * 发票域在真实 MySQL 9 上的验收（PRD-发票开立与打印 §4，TDD-发票模块 §5）：号段行锁、唯一键、CHECK、
 * 条件更新与 V1/V2 迁移都要真库才算数 —— H2 证明不了这些。
 *
 * <p>连接串沿用仓库原生库测试的环境变量 {@code COMMERCE_MYSQL_URL/USER/PASSWORD}（形如
 * {@code jdbc:mysql://127.0.0.1:3308/?…}），每次建一个随机库、跑完删掉；没配置时跳过。
 */
@SpringJUnitConfig(InvoiceServiceMysqlTest.Config.class)
// member-marketing 必须显式绑定（778f7bc4a 起的启动守卫）；本测试不用会员营销，借发票库句柄即可
@TestPropertySource(properties = {"shop.modules.invoice.datasource=service",
        "shop.modules.member-marketing.datasource=service",
        "shop.modules.notification.datasource=service",
        "shop.invoice.regimes.TW_EGUI.default-gateway=TEST",
        "shop.invoice.channel.environment=TEST", "shop.invoice.delivery.enabled=true",
        "shop.invoice.delivery.public-origin=https://invoice.example.test/shop-api-v2", "shop.mail.stub=false"})
class InvoiceServiceMysqlTest {

    /** 发票绑到另一个库：注册器在建 bean 定义时就要读到地址，所以走动态属性。 */
    @org.springframework.test.context.DynamicPropertySource
    static void serviceDatabase(org.springframework.test.context.DynamicPropertyRegistry registry) {
        registry.add("shop.datasources.service.url", Db::serviceUrl);
        registry.add("shop.datasources.service.username", () -> Db.USER);
        registry.add("shop.datasources.service.password", () -> Db.PASS);
    }

    static final Scope SCOPE = new Scope("T1", "E1", "S1", "U1");
    static final String KEY_HEX = "0123456789ABCDEF0123456789ABCDEF";

    @Autowired InvoiceService invoices;
    @Autowired InvoiceSetupService setup;
    @Autowired SecretVault secretVault;
    @Autowired InvoiceTransmissionService transmissions;
    @Autowired ai.neargo.shop.invoice.service.InvoiceTransmissionAuditService transmissionAudit;
    @Autowired InvoiceBuyerService buyers;
    @Autowired InvoiceStoreSetupService storeSetup;
    @Autowired InvoicePrintSourceFactsPortImpl printSource;
    @Autowired Sources sources;
    @Autowired FlakyGateway gateway;
    @Autowired FakeProvider provider;
    @Autowired @Qualifier("secondProvider") FakeProvider secondProvider;
    @Autowired InvoiceApplicationService invoiceApplications;
    @Autowired InvoiceDeliveryService invoiceDeliveries;
    @Autowired PrintQueryService deliveryPrintQuery;
    @Autowired PrintExportFacade deliveryExports;
    @Autowired OtpSendService deliveryOtp;
    @Autowired MailPort deliveryMail;
    @Autowired InvoiceChannelService invoiceChannels;
    @Autowired ai.neargo.shop.invoice.service.InvoiceChannelRequestService channelRequests;
    @Autowired MemoryAudit audit;
    @Autowired OutboxEventBus events;
    /** 主库：旧迁移建的表，这里只用其中留在主库的那几张。 */
    @Autowired JdbcTemplate jdbc;
    /** 发票库：设计的建表语句 + 补充脚本。 */
    @Autowired @Qualifier("svc") JdbcTemplate svc;
    @Autowired InvoiceMapper invoiceRows;
    @Autowired ai.neargo.shop.invoice.service.InvoiceOpsService ops;
    @Autowired ai.neargo.shop.invoice.mapper.InvoiceMappers.AllowanceMapper allowanceRows;
    @Autowired ai.neargo.shop.invoice.port.InvoicePortImpl port;

    String period;

    @BeforeEach
    void reset() {
        jdbc.update("DELETE FROM sys_idempotent");
        audit.entries.clear();
        for (var t : List.of("notify_delivery", "notify_message")) svc.update("DELETE FROM " + t);
        for (var t : List.of("ivc_channel_request", "ivc_transmission_attempt", "ivc_channel_account", "ivc_invoice_application_revision",
                "ivc_invoice_application", "ivc_invoice_line", "ivc_allowance", "ivc_transmission", "ivc_invoice",
                "ivc_buyer_preference", "ivc_user_carrier", "ivc_store_item", "ivc_store_setting",
                "ivc_number_range", "ivc_regime_profile")) svc.update("DELETE FROM " + t);
        sources.byNo.clear();
        sources.orders.clear();
        gateway.fail.set(false);
        gateway.overrideSend = null;
        gateway.payloads.clear();
        gateway.receipts.clear();
        secondProvider.seen.clear();
        secondProvider.sends.set(0);
        secondProvider.queryState = QueryCapability.ProviderInvoiceStatus.State.ISSUED;
        provider.seen.clear();
        provider.taxId = "12345675";
        provider.failCode = null;
        provider.sendCode = null;
        provider.sends.set(0);
        provider.uploads.clear();
        provider.blanks.clear();
        provider.trackFailCode = null;
        provider.revokeStates.clear();
        provider.revokeFails = null;
        gateway.pollFails = false;
        provider.revokeChecks.clear();
        provider.declared = FakeProvider.DEFAULT_PROFILE;
        provider.preflightReason = null;
        provider.failKind = null;
        provider.rangeQrKey = null;
        provider.queryState = QueryCapability.ProviderInvoiceStatus.State.ISSUED;
        clearInvocations(events);
        period = TwPeriods.periodOf(Instant.now());
        setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人", "TEST", KEY_HEX, null, null, null, null, null, null, null));
        setup.addRange(SCOPE, new NumberRangeReq("TW_EGUI", period, "AB", 1, 50, null));
    }

    @Test
    void documentsSelectTheFrozenInvoiceTypeAndIsolateStores() {
        var exports = mock(PrintExportFacade.class);
        var documents = new InvoiceDocumentServiceImpl(invoiceRows, exports);
        var proof = issueApplication(SCOPE, "DOC-BUSINESS");
        sources.paid("DOC-MOBILE", 100);
        var detail = invoices.issue(SCOPE, "SUB_ORDER", "DOC-MOBILE",
                new Buyer(null, null, "3J0002", "/ABC+123", null));
        sources.paid("DOC-DONATE", 100);
        var donated = invoices.issue(SCOPE, "SUB_ORDER", "DOC-DONATE", new Buyer(null, null, null, null, "8585"));
        var proofView = new ExportView("EX-PROOF", "INVOICE_PROOF", proof.invoiceNo(), "PENDING", 0, 0, null);
        when(exports.create(any(), any())).thenReturn(new PrintOperation("PO-1", "CREATE_EXPORT",
                PrintOperationStatus.SUCCEEDED, "EXPORT", "EX-PROOF", null, null, Instant.now(), Instant.now()));
        when(exports.get(org.mockito.ArgumentMatchers.eq("EX-PROOF"), any())).thenReturn(proofView);
        var detailView = new ExportView("EX-DETAIL", "INVOICE_DETAIL", detail.invoiceNo(), "READY", 69, 1, Instant.now());
        when(exports.page(any(), any())).thenReturn(PageData.of(List.of(detailView), 1, 2, 3));

        assertEquals(proofView, documents.create(SCOPE, proof.invoiceNo(), "document-key"));
        verify(exports).create(org.mockito.ArgumentMatchers.eq(new ExportCommand(new PrintScope("T1", "E1", "S1"),
                new ExportSource(ExportSourceType.INVOICE_PROOF, proof.invoiceNo(), 1), PdfOutputProfile.ORIGINAL_ROLL)),
                argThat(actor -> actor.idempotencyKey().equals("document-key") && actor.actorType().equals("MERCHANT")));
        assertEquals(List.of(detailView), documents.list(SCOPE, detail.invoiceNo(), 2, 3).records());
        verify(exports).page(org.mockito.ArgumentMatchers.eq(new ExportQuery("S1", "INVOICE_DETAIL", detail.invoiceNo(), null, 2, 3)),
                argThat(actor -> actor.dataScopes().containsAll(Set.of("SOURCE_INVOICE_READ", "biz:print:export"))));
        assertCode(ErrorCode.INVOICE_NOT_FOUND,
                () -> documents.list(new Scope("T1", "E1", "OTHER", "U1"), detail.invoiceNo(), 1, 20));
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> documents.create(SCOPE, donated.invoiceNo(), "donation-key"));
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> invoiceDeliveries.enqueue(SCOPE, donated.invoiceNo(),
                "EX-DONATE", "buyer@example.test", null, "donation-mail-key"));
    }

    @Test
    void mobileCarrierMailUsesTheDetailArtifactAndKeepsItsTypeOnResend() {
        sources.paid("MAIL-MOBILE", 100);
        var invoice = invoices.issue(SCOPE, "SUB_ORDER", "MAIL-MOBILE",
                new Buyer(null, null, "3J0002", "/ABC+123", null));
        var expiry = Instant.now().plusSeconds(3600);
        when(deliveryPrintQuery.invoiceDeliveryDocumentExpiry(org.mockito.ArgumentMatchers.eq(invoice.invoiceNo()),
                org.mockito.ArgumentMatchers.eq("EX-DETAIL"), org.mockito.ArgumentMatchers.eq(ExportSourceType.INVOICE_DETAIL),
                any())).thenReturn(expiry);
        byte[] pdf = "%PDF-1.7 detail".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        when(deliveryExports.readVerified(org.mockito.ArgumentMatchers.eq("EX-DETAIL"), any())).thenReturn(pdf);
        when(deliveryMail.sendAttachment(org.mockito.ArgumentMatchers.eq("buyer@example.test"),
                org.mockito.ArgumentMatchers.eq("NearGo 電子發票明細"), any(), any(), any(), any()))
                .thenReturn(SendResult.of("<invoice-detail@example.test>"));

        var first = invoiceDeliveries.enqueue(SCOPE, invoice.invoiceNo(), "EX-DETAIL", "buyer@example.test", null, "detail-1");
        invoiceDeliveries.dispatchDue();
        assertEquals("ACCEPTED", invoiceDeliveries.list(SCOPE, invoice.invoiceNo(), 1, 10).records().getFirst().status());
        var second = invoiceDeliveries.resend(SCOPE, invoice.invoiceNo(), first.deliveryNo(), "補寄", false, "detail-2");
        invoiceDeliveries.dispatchDue();
        assertEquals(first.deliveryNo(), second.parentDeliveryNo());
        assertEquals("ACCEPTED", invoiceDeliveries.list(SCOPE, invoice.invoiceNo(), 1, 10).records().getFirst().status());
        assertEquals(List.of("INVOICE_DETAIL_ATTACHMENT_V1", "INVOICE_DETAIL_ATTACHMENT_V1"), svc.queryForList(
                "SELECT d.template_code FROM notify_delivery d JOIN notify_message m ON m.message_no=d.message_no"
                        + " WHERE m.biz_type='INVOICE' AND m.biz_no=? ORDER BY d.id", String.class, invoice.invoiceNo()));
        assertEquals(1, svc.queryForObject("SELECT COUNT(*) FROM notify_message WHERE biz_no=?", Integer.class,
                invoice.invoiceNo()), "一张发票一条消息，重发是同一条消息的又一次投递");
        verify(deliveryMail, times(2)).sendAttachment(org.mockito.ArgumentMatchers.eq("buyer@example.test"),
                org.mockito.ArgumentMatchers.eq("NearGo 電子發票明細"),
                argThat(body -> !body.contains("https://")),
                argThat(attachment -> attachment.filename().endsWith("-detail.pdf")
                        && attachment.contentType().equals("application/pdf")
                        && java.util.Arrays.equals(pdf, attachment.bytes())), any(), any());
        assertEquals(0, svc.queryForObject(
                "SELECT COUNT(*) FROM notify_delivery d JOIN notify_message m ON m.message_no=d.message_no"
                        + " WHERE m.biz_no=? AND d.access_token_hash IS NOT NULL", Integer.class, invoice.invoiceNo()));
        verify(deliveryPrintQuery, never()).originalInvoiceProofExpiry(org.mockito.ArgumentMatchers.eq(invoice.invoiceNo()), any(), any());
    }

    /** 领取后超过 10 分钟仍在发送中的投递记为结果未知（领取时刻存在 next_attempt_at）。 */
    @Test
    void stuckSendingMailBecomesUnknownAfterTenMinutes() {
        var invoice = issueApplication(SCOPE, "MAIL-STUCK");
        when(deliveryPrintQuery.originalInvoiceProofExpiry(org.mockito.ArgumentMatchers.eq(invoice.invoiceNo()),
                org.mockito.ArgumentMatchers.eq("EX-S"), any())).thenReturn(Instant.now().plusSeconds(3600));
        var first = invoiceDeliveries.enqueue(SCOPE, invoice.invoiceNo(), "EX-S", "buyer@example.test", "首寄", "stuck-1");
        assertEquals("首寄", first.reason());
        svc.update("UPDATE notify_delivery SET status='SENDING', attempts=1, next_attempt_at=? WHERE notify_no=?",
                System.currentTimeMillis() - 11 * 60_000L, first.deliveryNo());
        invoiceDeliveries.dispatchDue();
        var row = invoiceDeliveries.list(SCOPE, invoice.invoiceNo(), 1, 10).records().getFirst();
        assertEquals("UNKNOWN", row.status());
        assertEquals("SMTP_RESULT_UNKNOWN", row.failureCode());
        assertTrue(row.startedAt() != null && row.finishedAt() != null);
    }

    @Test
    void invoiceMailKeepsVersionAndScopedLinkAndRequiresAnExplicitResend() {
        var invoice = issueApplication(SCOPE, "MAIL-A");
        var ref = invoice.invoiceNo();
        var expiry = Instant.now().plusSeconds(3600);
        when(deliveryPrintQuery.originalInvoiceProofExpiry(org.mockito.ArgumentMatchers.eq(ref),
                org.mockito.ArgumentMatchers.eq("EX-A"), any())).thenReturn(expiry);
        when(deliveryExports.download(org.mockito.ArgumentMatchers.eq("EX-A"), any()))
                .thenReturn(new DownloadGrant(URI.create("/private/print-artifacts?test=1"), expiry, "proof.pdf", "application/pdf"));
        var token = new java.util.concurrent.atomic.AtomicReference<String>();
        when(deliveryMail.send(org.mockito.ArgumentMatchers.eq("buyer@example.test"), any(), any(), any(), any()))
                .thenAnswer(call -> {
                    String body = call.getArgument(2);
                    token.set(body.substring(body.indexOf('#') + 1).split("\\s")[0]);
                    return SendResult.of("<invoice-test@example.test>");
                });
        byte[] pdf = "%PDF-1.7 proof".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        when(deliveryExports.readVerified(org.mockito.ArgumentMatchers.eq("EX-A"), any())).thenReturn(pdf);
        when(deliveryMail.sendAttachment(org.mockito.ArgumentMatchers.eq("buyer@example.test"), any(), any(), any(), any(), any()))
                .thenThrow(new MailPort.MailException("provider response unavailable"));
        var first = invoiceDeliveries.enqueue(SCOPE, ref, "EX-A", "buyer@example.test", null, "mail-a");
        assertEquals(invoices.get(SCOPE, ref).applicationRevisionNo(), first.applicationRevisionNo());
        assertEquals("PENDING", first.status());
        assertFalse(first.recipientMask().contains("buyer@example.test"));
        assertEquals(first, invoiceDeliveries.enqueue(SCOPE, ref, "EX-A", "buyer@example.test", null, "mail-a"));
        assertThrows(BizException.class, () -> invoiceDeliveries.enqueue(SCOPE, ref, "EX-A", "other@example.test", null, "mail-a"));
        svc.update("UPDATE notify_delivery SET template_code='INVOICE_PROOF_LINK_V1' WHERE notify_no=?",
                first.deliveryNo());
        invoiceDeliveries.dispatchDue();
        var result = invoiceDeliveries.list(SCOPE, ref, 1, 10).records().getFirst();
        assertEquals("ACCEPTED", result.status());
        assertEquals("<invoice-test@example.test>", result.providerMessageId());
        assertNotEquals(token.get(), svc.queryForObject("SELECT access_token_hash FROM notify_delivery WHERE notify_no=?",
                String.class, first.deliveryNo()));
        invoiceDeliveries.challenge(token.get(), "127.0.0.1");
        verify(deliveryOtp).send(argThat(command -> command.businessKey().equals(first.deliveryNo())), any());
        assertThrows(BizException.class, () -> invoiceDeliveries.download(token.get(), "000000", "127.0.0.1"));
        when(deliveryOtp.verifyAndConsume(argThat(command -> command.businessKey().equals(first.deliveryNo())
                && command.code().equals("123456")), any())).thenReturn(true);
        assertEquals("https://invoice.example.test/shop-api-v2/private/print-artifacts?test=1",
                invoiceDeliveries.download(token.get(), "123456", "127.0.0.1"));
        assertTrue(invoiceDeliveries.list(SCOPE, ref, 1, 10).records().getFirst().openedAt() != null);
        var resent = invoiceDeliveries.resend(SCOPE, ref, first.deliveryNo(), "補寄", false, "mail-b");
        assertEquals(first.deliveryNo(), resent.parentDeliveryNo());
        // 补发封一份归自己的收件地址，不共用上一条的引用（TDD-发票凭据回到密钥库 AC6）
        var refs = svc.queryForList("SELECT id, recipient_secret_ref FROM notify_delivery WHERE notify_no IN (?, ?)",
                first.deliveryNo(), resent.deliveryNo());
        assertEquals(2, refs.stream().map(r -> r.get("recipient_secret_ref")).distinct().count());
        refs.forEach(r -> assertEquals(new KeyOwner(SecretNamespace.PLATFORM, "INVOICE_DELIVERY",
                ((Number) r.get("id")).longValue()),
                ((MemoryVault) secretVault).owners.get(((Number) r.get("recipient_secret_ref")).longValue())));
        invoiceDeliveries.dispatchDue();
        assertEquals("UNKNOWN", invoiceDeliveries.list(SCOPE, ref, 1, 10).records().getFirst().status());
        verify(deliveryMail).sendAttachment(org.mockito.ArgumentMatchers.eq("buyer@example.test"),
                org.mockito.ArgumentMatchers.eq("NearGo 電子發票證明聯"), any(),
                argThat(attachment -> attachment.filename().endsWith("-proof.pdf")
                        && java.util.Arrays.equals(pdf, attachment.bytes())), any(), any());
        assertThrows(BizException.class, () ->
                invoiceDeliveries.resend(SCOPE, ref, resent.deliveryNo(), "補寄", false, "mail-c"));
        assertThrows(BizException.class, () ->
                invoiceDeliveries.list(new Scope("T1", "E1", "OTHER", "U1"), ref, 1, 10));
    }

    @Test
    void bindsTwoEntitiesAndKeepsOriginalProviderAccountAfterSwitch() {
        var secondEntity = new Scope("T1", "E2", "S2", "U2");
        var firstRange = setup.ranges(SCOPE, period).getFirst().rangeNo();
        var first = bindChannel(SCOPE, "PROV", "12345675", "OFFICE-OLD", firstRange, 0L);
        secondProvider.taxId = "53212539";
        setup.saveProfile(secondEntity, new RegimeProfileReq("TW_EGUI", "53212539", "第二家", "TEST", KEY_HEX,
                null, false, null, null, null, null, null));
        var secondRange = setup.addRange(secondEntity, new NumberRangeReq("TW_EGUI", period, "AD", 1, 50, null));
        var second = bindChannel(secondEntity, "PROV2", "53212539", "OFFICE-SECOND", secondRange.rangeNo(), 0L);

        var firstInvoice = issueApplication(SCOPE, "LINKED-A");
        var secondInvoice = issueApplication(secondEntity, "LINKED-B");
        assertEquals(first, invoices.get(SCOPE, firstInvoice.invoiceNo()).channelAccountNo());
        assertEquals(second, invoices.get(secondEntity, secondInvoice.invoiceNo()).channelAccountNo());
        assertCode(ErrorCode.INVOICE_NOT_FOUND, () -> invoices.get(secondEntity, firstInvoice.invoiceNo()));
        assertEquals(1, transmissions.transmitNow(SCOPE, firstInvoice.invoiceNo()));
        assertEquals(1, transmissions.transmitNow(secondEntity, secondInvoice.invoiceNo()));
        assertEquals("OFFICE-OLD", provider.seen.getLast().accountCode());
        assertEquals("OFFICE-SECOND", secondProvider.seen.getLast().accountCode());

        secondProvider.taxId = "12345675";
        var switchRange = setup.addRange(SCOPE, new NumberRangeReq("TW_EGUI", period, "AE", 1, 50, null));
        var replacement = bindChannel(SCOPE, "PROV2", "12345675", "OFFICE-NEW", switchRange.rangeNo(), 1L);
        var newInvoice = issueApplication(SCOPE, "LINKED-A2");
        assertEquals("AE00000001", newInvoice.fiscalNumber());
        assertEquals(replacement, invoices.get(SCOPE, newInvoice.invoiceNo()).channelAccountNo());
        assertEquals(1, transmissions.transmitNow(SCOPE, newInvoice.invoiceNo()));
        assertEquals("OFFICE-NEW", secondProvider.seen.getLast().accountCode());

        provider.seen.clear();
        secondProvider.seen.clear();
        assertEquals("CONSISTENT", transmissions.checkWithProvider(SCOPE, firstInvoice.invoiceNo()).verdict());
        assertEquals("VOIDED", invoices.voidInvoice(SCOPE, firstInvoice.invoiceNo(), "TEST VOID").status());
        assertEquals(1, transmissions.transmitNow(SCOPE, firstInvoice.invoiceNo()));
        provider.queryState = QueryCapability.ProviderInvoiceStatus.State.VOIDED;
        assertEquals("CONSISTENT", transmissions.checkWithProvider(SCOPE, firstInvoice.invoiceNo()).verdict());
        assertEquals(List.of("OFFICE-OLD", "OFFICE-OLD", "OFFICE-OLD"),
                provider.seen.stream().map(InvoiceGateway.ProviderAccount::accountCode).toList());
        var oldHistory = transmissionAudit.list(SCOPE, firstInvoice.invoiceNo());
        assertEquals(List.of("ISSUE", "PROVIDER_CHECK", "VOID", "PROVIDER_CHECK"),
                oldHistory.stream().map(a -> a.operation()).toList());
        assertTrue(oldHistory.stream().allMatch(a -> first.equals(a.channelAccountNo()) && a.finishedAt() != null));
        assertEquals("VOIDED", oldHistory.getLast().safeCode());
        assertEquals(SCOPE.actorNo(), oldHistory.getLast().actorNo());

        assertTrue(secondProvider.seen.isEmpty());
        assertEquals(2, svc.queryForObject("SELECT COUNT(*) FROM ivc_transmission WHERE ref_no=?"
                + " AND gateway_code='PROV' AND channel_account_no=?", Integer.class, firstInvoice.invoiceNo(), first));
        assertEquals("VOIDED", invoices.voidInvoice(secondEntity, secondInvoice.invoiceNo(), "TEST VOID").status());
        assertEquals(1, transmissions.transmitNow(secondEntity, secondInvoice.invoiceNo()));
        secondProvider.queryState = QueryCapability.ProviderInvoiceStatus.State.VOIDED;
        assertEquals("CONSISTENT", transmissions.checkWithProvider(secondEntity, secondInvoice.invoiceNo()).verdict());
        assertEquals("OFFICE-SECOND", secondProvider.seen.getLast().accountCode());
    }

    /**
     * 发票设置优化 S1：加账户只核验启用、不换使用中账户；换账户前检查上传积压与各店可用号段，
     * 不过回 26002 SWITCH_BLOCKED；通过后本期未用的号段改绑新账户，用过的仍归旧账户。
     */
    @Test
    void addingAnAccountOnlyVerifiesItAndSwitchingIsCheckedFirst() {
        String rangeNo = setup.ranges(SCOPE, period).getFirst().rangeNo();
        String first = bindChannel(SCOPE, "PROV", "12345675", "OFFICE-OLD", rangeNo, 0L);
        secondProvider.taxId = "12345675";
        var added = invoiceChannels.createAccount(SCOPE, new CreateAccountCommand("TW_EGUI", "PROV2", "OFFICE-NEW"));
        assertCode(ErrorCode.BAD_REQUEST, () -> invoiceChannels.submitCredentials(SCOPE, added.accountNo(),
                new CredentialsCommand("test-key", "test-secret", KEY_HEX, rangeNo, null)));
        var route = invoiceChannels.submitCredentials(SCOPE, added.accountNo(),
                new CredentialsCommand("test-key", "test-secret", KEY_HEX, null, null));
        assertEquals(first, route.activeAccountNo(), "加账户不换使用中账户");
        assertEquals(1, route.routeVersion());
        assertEquals("ACTIVE", invoiceChannels.accounts(SCOPE).stream()
                .filter(a -> a.accountNo().equals(added.accountNo())).findFirst().orElseThrow().status());

        storeSetup.saveSettings(SCOPE, new StoreSettingsReq(null, "MANUAL"));
        var receipt = issueApplication(SCOPE, "SWITCH-1");
        var check = invoiceChannels.switchCheck(SCOPE, added.accountNo());
        assertFalse(check.ok());
        assertEquals(1, check.pendingUploads(), "开出的票还没上传");
        assertEquals(List.of(new ai.neargo.shop.invoice.dto.InvoiceChannelDtos.BlockingStore("S1", "NO_USABLE_RANGE")),
                check.blockingStores(), "AB 已用过且归旧账户，新账户在 S1 没有可用号段");
        var blocked = assertThrows(ai.neargo.shop.common.BizDetailedException.class, () -> invoiceChannels.activate(SCOPE,
                new ai.neargo.shop.invoice.dto.InvoiceChannelDtos.SwitchCommand(added.accountNo(), 1L, null)));
        assertEquals(ErrorCode.INVOICE_STATE_INVALID, blocked.errorCode());
        assertEquals("SWITCH_BLOCKED", blocked.details().get("reason"));
        assertEquals(1L, blocked.details().get("pendingUploads"));
        assertEquals(first, invoiceChannels.routes(SCOPE).getFirst().activeAccountNo());

        assertEquals(1, transmissions.transmitNow(SCOPE, receipt.invoiceNo()));
        var spare = setup.addRange(SCOPE, new NumberRangeReq("TW_EGUI", period, "AC", 1, 50, null));
        assertEquals(first, spare.channelAccountNo(), "有路由时登记的号段归使用中账户（S10 回给页面）");
        assertTrue(invoiceChannels.switchCheck(SCOPE, added.accountNo()).ok());
        var moved = invoiceChannels.activate(SCOPE,
                new ai.neargo.shop.invoice.dto.InvoiceChannelDtos.SwitchCommand(added.accountNo(), 1L, null));
        assertEquals(added.accountNo(), moved.activeAccountNo());
        assertEquals(2, moved.routeVersion());
        var replay = invoiceChannels.activate(SCOPE,
                new ai.neargo.shop.invoice.dto.InvoiceChannelDtos.SwitchCommand(added.accountNo(), 1L, null));
        assertEquals(added.accountNo(), replay.activeAccountNo(), "重放");
        assertEquals(2, replay.routeVersion());
        assertEquals(added.accountNo(), svc.queryForObject("SELECT channel_account_no FROM ivc_number_range"
                + " WHERE range_no=?", String.class, spare.rangeNo()), "未用的号段改绑新账户");
        assertEquals(first, svc.queryForObject("SELECT channel_account_no FROM ivc_number_range WHERE range_no=?",
                String.class, rangeNo), "用过的号段仍归旧账户");
        assertCode(ErrorCode.CONFLICT, () -> invoiceChannels.activate(SCOPE,
                new ai.neargo.shop.invoice.dto.InvoiceChannelDtos.SwitchCommand(first, 1L, null)));   // 版本过期
        assertEquals("AC00000001", issueApplication(SCOPE, "SWITCH-2").fiscalNumber(), "换过去后开票走新账户的号段");
    }

    /** S3：使用中账户重录凭据（只核验）后放行它暂停的上传；S4：单个账户测试连线不动凭据与路由。 */
    @Test
    void reenteringCredentialsReleasesHeldUploadsAndVerificationIsReadOnly() {
        String rangeNo = setup.ranges(SCOPE, period).getFirst().rangeNo();
        String first = bindChannel(SCOPE, "PROV", "12345675", "OFFICE-OLD", rangeNo, 0L);
        var receipt = issueApplication(SCOPE, "HELD-1");
        svc.update("UPDATE ivc_transmission SET status='HELD' WHERE ref_no=?", receipt.invoiceNo());
        svc.update("UPDATE ivc_regime_profile SET provider_hold_reason='ACCOUNT_INVALID', provider_held_at=NOW()");

        var verified = invoiceChannels.verify(SCOPE, first);
        assertEquals(first, verified.accountNo());
        assertEquals("12345675", verified.taxId());
        assertEquals("HELD", svc.queryForObject("SELECT status FROM ivc_transmission WHERE ref_no=?", String.class,
                receipt.invoiceNo()), "测试连线不放行");
        assertEquals(1, svc.queryForObject("SELECT current_revision FROM ivc_channel_account WHERE account_no=?",
                Integer.class, first));

        var route = invoiceChannels.submitCredentials(SCOPE, first,
                new CredentialsCommand("test-key-2", "test-secret-2", KEY_HEX, null, null));
        assertEquals(1, route.routeVersion(), "只核验不动路由");
        assertEquals("PENDING", svc.queryForObject("SELECT status FROM ivc_transmission WHERE ref_no=?", String.class,
                receipt.invoiceNo()));
        assertNull(svc.queryForObject("SELECT provider_hold_reason FROM ivc_regime_profile", String.class));

        var pending = invoiceChannels.createAccount(SCOPE, new CreateAccountCommand("TW_EGUI", "PROV2", "OFFICE-P"));
        assertCode(ErrorCode.INVOICE_NOT_FOUND, () -> invoiceChannels.verify(SCOPE, pending.accountNo()));   // 没核验过的账户
    }

    /** S6 无载具时印或捐（存在门店设定里）；S7 生效厂商不支持零税率或捐赠时 26013。 */
    @Test
    void storeSettingsKeepTheNoBuyerChoiceAndRefuseFeaturesTheProviderLacks() {
        var saved = storeSetup.saveSettings(SCOPE, new StoreSettingsReq("ZERO_RATED", "MANUAL", "DONATE", "168"));
        assertEquals(new StoreSettingsVO("ZERO_RATED", "MANUAL", "DONATE", "168"), saved);
        assertEquals(saved, storeSetup.settings(SCOPE));
        assertCode(ErrorCode.BAD_REQUEST,
                () -> storeSetup.saveSettings(SCOPE, new StoreSettingsReq(null, "MANUAL", "DONATE", null)));
        assertEquals(new StoreSettingsVO(null, "MANUAL", "PRINT", null),
                storeSetup.saveSettings(SCOPE, new StoreSettingsReq(null, "MANUAL", "PRINT", "168")), "不捐就不存爱心码");
        assertEquals("ASK", storeSetup.saveSettings(SCOPE, new StoreSettingsReq(null, "MANUAL", "ASK", null))
                .noBuyerAction());

        String rangeNo = setup.ranges(SCOPE, period).getFirst().rangeNo();
        bindChannel(SCOPE, "PROV", "12345675", "OFFICE-OLD", rangeNo, 0L);
        provider.declared = FakeProvider.DEFAULT_PROFILE.withFeatures(java.util.EnumSet.complementOf(
                java.util.EnumSet.of(ai.neargo.shop.invoice.gateway.InvoiceFeature.ZERO_RATED,
                        ai.neargo.shop.invoice.gateway.InvoiceFeature.DONATION)));
        assertCode(ErrorCode.INVOICE_PROVIDER_UNSUPPORTED,
                () -> storeSetup.saveSettings(SCOPE, new StoreSettingsReq("ZERO_RATED", "MANUAL")));
        assertCode(ErrorCode.INVOICE_PROVIDER_UNSUPPORTED,
                () -> storeSetup.saveSettings(SCOPE, new StoreSettingsReq(null, "MANUAL", "DONATE", "168")));
        assertCode(ErrorCode.INVOICE_PROVIDER_UNSUPPORTED,
                () -> storeSetup.addItem(SCOPE, new StoreItemReq("出口品", "ZERO_RATED", 1, true)));
        assertEquals("TAXABLE", storeSetup.addItem(SCOPE, new StoreItemReq("一般品", "TAXABLE", 1, true)).taxType());
    }

    /** S10：本店可用号码只算本店专用加共用，有使用中账户时只算绑它的号段；号段带所属账户。 */
    @Test
    void profileReportsWhatThisStoreCanActuallyUse() {
        var profile = setup.profile(SCOPE).orElseThrow();
        assertEquals(50, profile.currentRemaining());
        assertEquals(50, profile.storeCurrentRemaining(), "没有路由：本店专用加共用");
        assertEquals(0, setup.profile(new Scope("T1", "E1", "S2", "U1")).orElseThrow().storeCurrentRemaining(),
                "AB 是 S1 的号段");

        String rangeNo = setup.ranges(SCOPE, period).getFirst().rangeNo();
        String first = bindChannel(SCOPE, "PROV", "12345675", "OFFICE-OLD", rangeNo, 0L);
        assertEquals(first, setup.ranges(SCOPE, period).getFirst().channelAccountNo());
        assertEquals(50, setup.profile(SCOPE).orElseThrow().storeCurrentRemaining());
        svc.update("UPDATE ivc_number_range SET channel_account_no=NULL");
        var unbound = setup.profile(SCOPE).orElseThrow();
        assertEquals(50, unbound.currentRemaining(), "主体合计不变");
        assertEquals(0, unbound.storeCurrentRemaining(), "开票取不到没绑使用中账户的号段");
    }

    /** S11、S12：发票侧给网关与支付侧的事实（本店上传积压、能否开票、主体状态）。 */
    @Test
    void storeFactsPortReportsBacklogAndWhetherTheStoreCanIssue() {
        var facts = new ai.neargo.shop.invoice.port.InvoiceStoreFactsPortImpl(svc.getDataSource(), setup,
                invoiceChannels, new InvoiceEligibilityGuard(new org.springframework.beans.factory.support
                        .StaticListableBeanFactory().getBeanProvider(ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.class),
                        false));
        assertNull(facts.issuable("T1", "E9", "S1"), "没开通电子发票：不适用");
        assertEquals(new ai.neargo.shop.spi.invoice.InvoiceStoreFactsPort.EntityInvoice(false, false),
                facts.entityStatus("T1", "E9"));
        String rangeNo = setup.ranges(SCOPE, period).getFirst().rangeNo();
        bindChannel(SCOPE, "PROV", "12345675", "OFFICE-OLD", rangeNo, 0L);
        assertEquals(Boolean.TRUE, facts.issuable("T1", "E1", "S1"));
        assertEquals(Boolean.FALSE, facts.issuable("T1", "E1", "S2"), "S2 没有号段");
        assertTrue(facts.entityStatus("T1", "E1").active());

        var receipt = issueApplication(SCOPE, "FACTS-1");
        assertEquals(1, facts.unsent("T1", "E1", "S1"));
        assertEquals(0, facts.unsent("T1", "E1", "S2"));
        assertEquals(1, transmissions.transmitNow(SCOPE, receipt.invoiceNo()));
        assertEquals(0, facts.unsent("T1", "E1", "S1"));
        svc.update("UPDATE ivc_regime_profile SET provider_hold_reason='ACCOUNT_INVALID', provider_held_at=NOW()");
        assertEquals(Boolean.FALSE, facts.issuable("T1", "E1", "S1"), "上传暂停时不算能开");
    }

    /** 直接开通（TDD-B端接口新分库10500修复 D3）：商家先建账户，再提交凭据；核验通过即启用并设为当前。 */
    private String bindChannel(Scope scope, String gatewayCode, String sellerTaxId, String office,
            String rangeNo, long routeVersion) {
        var created = invoiceChannels.createAccount(scope, new CreateAccountCommand("TW_EGUI", gatewayCode, office));
        assertEquals("PENDING", created.status());
        assertEquals(0, created.currentRevision());
        var route = invoiceChannels.submitCredentials(scope, created.accountNo(),
                new CredentialsCommand("test-key", "test-secret", KEY_HEX, rangeNo, routeVersion));
        assertEquals(routeVersion + 1, route.routeVersion());
        assertEquals(created.accountNo(), route.activeAccountNo());
        var account = invoiceChannels.accounts(scope).stream()
                .filter(a -> a.accountNo().equals(created.accountNo())).findFirst().orElseThrow();
        assertEquals(sellerTaxId, account.sellerTaxId());
        assertEquals("ACTIVE", account.status());
        return created.accountNo();
    }

    private static ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.SubmitRequestCommand ask(String key, String channel) {
        return new ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.SubmitRequestCommand(key, channel, "王店長",
                "0912345678", "已有鯨躍帳號");
    }

    /**
     * 台湾发票 P1 S14：店长申请 → 运营认领、代建账户、代录凭据 → 已开通。
     * 发票设置优化 S9：同主体同厂商只许一张未完成的单（不分门店），同主体各店都看得到、都能撤回。
     */
    @Test
    void channelRequestRunsFromStoreManagerToOpsAndCompletesWhenTheAccountGoesLive() {
        var ops = new Scope("T1", "E1", "*", "OPS1");
        var first = channelRequests.submit(SCOPE, ask("K1", "PROV"));
        assertEquals("SUBMITTED", first.status());
        assertEquals("S1", first.storeNo());
        assertEquals("TW_EGUI", first.regimeCode());
        assertEquals(first.requestNo(), channelRequests.submit(SCOPE, ask("K1", "PROV")).requestNo(), "同键重提回原单");
        assertCode(ErrorCode.CONFLICT, () -> channelRequests.submit(new Scope("T1", "E1", "S2", "U1"), ask("K1", "PROV")));
        var open = assertThrows(ai.neargo.shop.common.BizDetailedException.class,
                () -> channelRequests.submit(SCOPE, ask("K2", "PROV")));
        assertEquals("CHANNEL_REQUEST_OPEN", open.details().get("reason"));
        var s2 = new Scope("T1", "E1", "S2", "U2");
        var fromS2 = assertThrows(ai.neargo.shop.common.BizDetailedException.class,
                () -> channelRequests.submit(s2, ask("K3", "PROV")));
        assertEquals("CHANNEL_REQUEST_OPEN", fromS2.details().get("reason"), "同主体别的门店也被这张单挡住");
        assertEquals(first.requestNo(), fromS2.details().get("requestNo"));
        assertEquals(List.of(first.requestNo()), channelRequests.mine(s2).stream().map(r -> r.requestNo()).toList(),
                "同主体各店都看得到");
        assertCode(ErrorCode.INVOICE_NOT_FOUND,
                () -> channelRequests.cancel(new Scope("T1", "E2", "S9", "U9"), first.requestNo()));

        assertEquals("CANCELLED", channelRequests.cancel(s2, first.requestNo()).status(), "别的门店也能撤回（决策 Q2）");
        var second = channelRequests.submit(SCOPE, ask("K4", "PROV"));
        assertEquals("PROCESSING", channelRequests.claim(ops, second.requestNo()).status());
        assertEquals("OPS1", channelRequests.find("T1", second.requestNo()).orElseThrow().handlerNo());
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> channelRequests.cancel(SCOPE, second.requestNo()));
        assertCode(ErrorCode.INVOICE_NOT_FOUND,
                () -> channelRequests.claim(new Scope("T1", "E2", "*", "OPS1"), second.requestNo()));

        var account = invoiceChannels.createAccount(ops, new CreateAccountCommand("TW_EGUI", "PROV", "OFFICE-1"));
        assertEquals(account.accountNo(), channelRequests.attachAccount(ops, second.requestNo(), account.accountNo()).accountNo());
        var range = svc.queryForObject("SELECT range_no FROM ivc_number_range LIMIT 1", String.class);
        invoiceChannels.submitCredentials(ops, account.accountNo(),
                new CredentialsCommand("test-key", "test-secret", KEY_HEX, range, 0L));
        assertEquals(1, channelRequests.completeForAccount(ops, account.accountNo(), "PROV"));
        var done = channelRequests.find("T1", second.requestNo()).orElseThrow();
        assertEquals("DONE", done.status());
        assertEquals(account.accountNo(), done.accountNo());
        assertEquals(List.of("DONE", "CANCELLED"), channelRequests.mine(SCOPE).stream().map(r -> r.status()).toList());
        assertTrue(audit.entries.stream().anyMatch(e -> e.action().equals("INVOICE_CHANNEL_REQUEST_DONE")
                && e.target().equals("INVOICE_CHANNEL_REQUEST:" + second.requestNo())));
        assertTrue(audit.entries.stream().noneMatch(e -> String.valueOf(e.detail()).contains("test-secret")), "凭据不进审计");
    }

    @Test
    void opsQueueListsOpenRequestsFirstWithinTheStaffScopeAndRejectsWithAReason() {
        var ops = new Scope("T1", "E1", "*", "OPS1");
        var a = channelRequests.submit(SCOPE, ask("Q1", "PROV"));
        assertEquals("REJECTED", channelRequests.reject(ops, a.requestNo(), "請先完成主體審核").status());
        assertEquals("請先完成主體審核", channelRequests.find("T1", a.requestNo()).orElseThrow().rejectReason());
        var b = channelRequests.submit(new Scope("T1", "E1", "S2", "U1"), ask("Q2", "PROV"));
        assertEquals("SUBMITTED", b.status(), "驳回后同主体可以重新申请，换一家店送也行");
        var q = new ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.OpsRequestQuery(null, null, null, null);
        var listed = channelRequests.list("T1", null, q).records();
        assertEquals(List.of(b.requestNo(), a.requestNo()), listed.stream().map(r -> r.requestNo()).toList(),
                "未完成的排前面");
        assertEquals(List.of("S1"), listed.getFirst().relatedStores(), "O1：同主体同厂商其他单的送出门店");
        assertEquals(List.of("S2"), listed.getLast().relatedStores());
        assertEquals(List.of(), channelRequests.mine(SCOPE).getFirst().relatedStores(), "商家端不带");
        assertEquals(0, channelRequests.list("T1", Set.of("E2"), q).total(), "数据范围外看不到");
        assertEquals(List.of(b.requestNo()), channelRequests.list("T1", null,
                new ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.OpsRequestQuery("SUBMITTED", "E1", 1, 20))
                .records().stream().map(r -> r.requestNo()).toList());
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> channelRequests.claim(ops, a.requestNo()));
    }

    /**
     * 评审 CR-02：门店第一次申请时并发提交（不同键）只留一张未完成单，其余回 CHANNEL_REQUEST_OPEN，不死锁、不 500；
     * 同键并发全部回同一张单。唯一键在库里兜底：绕过服务直接插第二张未完成单也插不进去。
     */
    @Test
    void concurrentFirstSubmissionsLeaveExactlyOneOpenRequestAndSameKeyReplaysTheSameRequest() throws Exception {
        int n = 8;
        var outcomes = concurrently(n, i -> {
            try {
                return channelRequests.submit(SCOPE, ask("RACE-" + i, "PROV")).requestNo();
            } catch (ai.neargo.shop.common.BizDetailedException e) {
                return e.errorCode() + ":" + e.details().get("reason");
            }
        });
        assertEquals(n - 1, outcomes.stream().filter(("CONFLICT:CHANNEL_REQUEST_OPEN")::equals).count(),
                outcomes.toString());
        assertEquals(1, svc.queryForObject("SELECT COUNT(*) FROM ivc_channel_request WHERE store_no='S1'"
                + " AND status IN ('SUBMITTED','PROCESSING')", Integer.class));

        // S9：一个主体同厂商只一张未完成的单，撤掉 S1 那张后 S2 才能送
        svc.update("UPDATE ivc_channel_request SET status='CANCELLED' WHERE store_no='S1'");
        var s2 = new Scope("T1", "E1", "S2", "U1");
        var same = concurrently(n, i -> channelRequests.submit(s2, ask("SAME", "PROV")).requestNo());
        assertEquals(1, Set.copyOf(same).size(), "同键并发回同一张单");
        assertEquals(1, svc.queryForObject("SELECT COUNT(*) FROM ivc_channel_request WHERE store_no='S2'",
                Integer.class));

        assertThrows(org.springframework.dao.DuplicateKeyException.class, () -> svc.update("""
                INSERT INTO ivc_channel_request (tenant_no,request_no,entity_no,store_no,regime_code,channel_code,
                  status,request_key,created_at,updated_at) VALUES ('T1','ICQ-DIRECT','E1','S1','TW_EGUI','PROV',
                  'PROCESSING','DIRECT',NOW(),NOW())"""), "库里唯一键兜底：S2 有未完成的单，S1 也插不进（按主体）");
        svc.update("""
                INSERT INTO ivc_channel_request (tenant_no,request_no,entity_no,store_no,regime_code,channel_code,
                  status,request_key,created_at,updated_at) VALUES ('T1','ICQ-DONE','E1','S1','TW_EGUI','PROV',
                  'DONE','DONE-KEY',NOW(),NOW())""");
        assertEquals(2, svc.queryForObject("SELECT COUNT(*) FROM ivc_channel_request WHERE store_no='S1'",
                Integer.class), "已结束的单不占唯一键");
    }

    /**
     * 评审 CR-07：领号（手动、巡检自动）与开票同一开关、同一判断 —— 主体不具开立资格时不打厂商、不入号段。
     */
    @Test
    void enforcedEligibilityRefusesManualAndAutomaticRangeFetch() {
        setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人", "PROV", null, null, null,
                "OFFICE-1", "pos-user", "pos-secret", 60, true));
        var port = mock(ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.class);
        when(port.of("T1", "E1")).thenReturn(new ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.Eligibility(
                "EXEMPT_SMALL", "12345675", "示例營業人", false, "EXEMPT_SMALL"));
        var beans = new org.springframework.beans.factory.support.StaticListableBeanFactory();
        beans.addBean("port", port);
        var target = org.springframework.test.util.AopTestUtils.getTargetObject(setup);
        var original = org.springframework.test.util.ReflectionTestUtils.getField(target, "eligibility");
        org.springframework.test.util.ReflectionTestUtils.setField(target, "eligibility", new InvoiceEligibilityGuard(
                beans.getBeanProvider(ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.class), true));
        try {
            int calls = provider.seen.size();
            var e = assertThrows(ai.neargo.shop.common.BizDetailedException.class,
                    () -> setup.fetchProviderRange(SCOPE, period));
            assertEquals(ErrorCode.BAD_REQUEST, e.errorCode());
            assertEquals(java.util.Map.of("reason", "INVOICE_NOT_ELIGIBLE", "detail", "EXEMPT_SMALL"), e.details());
            assertArrayEquals(new int[] {1, 0}, setup.watchRanges(Instant.now(), Duration.ZERO),
                    "巡检不自动领号，只提醒");
            assertEquals(calls, provider.seen.size(), "不打厂商");
            assertEquals(0, svc.queryForObject("SELECT COUNT(*) FROM ivc_number_range WHERE allocation_owner='PROVIDER'",
                    Integer.class));
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(target, "eligibility", original);
        }
    }

    /** 第一步只建账户：PENDING、凭据版本 0，列表里看得到（商家要回来补凭据），开票路径不认它。 */
    @Test
    void created_account_is_pending_visible_and_not_usable_for_issue() {
        var created = invoiceChannels.createAccount(SCOPE, new CreateAccountCommand("TW_EGUI", "PROV", "OFFICE-OLD"));
        assertEquals("PENDING", created.status());
        assertEquals("12345675", created.sellerTaxId(), "卖方税号取自税制行");
        assertEquals(List.of(created.accountNo()),
                invoiceChannels.accounts(SCOPE).stream().map(a -> a.accountNo()).toList());
        assertTrue(invoiceChannels.routes(SCOPE).isEmpty(), "没提交凭据，不是当前账户");
        assertTrue(provider.seen.isEmpty(), "建账户不调厂商");
        assertEquals(created.accountNo(), invoiceChannels.createAccount(SCOPE,
                new CreateAccountCommand("TW_EGUI", "PROV", "OFFICE-OLD")).accountNo(), "同一主体、税制、厂商再建一次回原账户");
        assertCode(ErrorCode.CONFLICT, () -> invoiceChannels.createAccount(SCOPE,
                new CreateAccountCommand("TW_EGUI", "PROV", "OFFICE-OTHER")));
        assertEquals(1, svc.queryForObject("SELECT COUNT(*) FROM ivc_channel_account", Integer.class));
    }

    /** 厂商返回的税号与税制行不符：拒绝，账户保持 PENDING、不设为当前。 */
    @Test
    void credentials_with_mismatched_tax_id_leave_the_account_pending() {
        String rangeNo = svc.queryForObject("SELECT range_no FROM ivc_number_range LIMIT 1", String.class);
        var created = invoiceChannels.createAccount(SCOPE, new CreateAccountCommand("TW_EGUI", "PROV", "OFFICE-OLD"));
        provider.taxId = "53212539";
        assertCode(ErrorCode.INVOICE_PROVIDER_REJECTED, () -> invoiceChannels.submitCredentials(SCOPE,
                created.accountNo(), new CredentialsCommand("test-key", "test-secret", KEY_HEX, rangeNo, 0L)));
        assertEquals("PENDING", invoiceChannels.accounts(SCOPE).getFirst().status());
        assertTrue(invoiceChannels.routes(SCOPE).isEmpty());
        assertEquals(0, svc.queryForObject("SELECT current_revision FROM ivc_channel_account WHERE account_no=?",
                Integer.class, created.accountNo()));
    }

    /** 第二步的同一请求重放：原样回当前路由，不再调厂商、不再加版本。 */
    @Test
    void replayed_credentials_return_the_route_without_calling_the_provider_again() {
        String rangeNo = svc.queryForObject("SELECT range_no FROM ivc_number_range LIMIT 1", String.class);
        String accountNo = bindChannel(SCOPE, "PROV", "12345675", "OFFICE-OLD", rangeNo, 0L);
        int verifies = provider.seen.size();
        var replay = invoiceChannels.submitCredentials(SCOPE, accountNo,
                new CredentialsCommand("test-key", "test-secret", KEY_HEX, rangeNo, 0L));
        assertEquals(1, replay.routeVersion());
        assertEquals(accountNo, replay.activeAccountNo());
        assertEquals(verifies, provider.seen.size());
        assertEquals(1, svc.queryForObject("SELECT current_revision FROM ivc_channel_account WHERE account_no=?",
                Integer.class, accountNo));
    }

    private InvoiceReceipt issueApplication(Scope scope, String sourceNo) {
        sources.paid(sourceNo, 10500);
        var v1 = new BuyerReq("50765634", "原買方", null, null, null);
        var v2 = new BuyerReq("50765634", "創勢科技股份有限公司", null, null, null);
        var request = invoiceApplications.submit(scope,
                new SubmitApplicationReq("SUB_ORDER", sourceNo, v1), "submit-" + sourceNo);
        var changed = invoiceApplications.revise(scope, request.applicationNo(),
                new ReviseApplicationReq(1, v2, "update title"), "revise-" + sourceNo);
        assertEquals(2, changed.currentRevision());
        assertEquals(2, invoiceApplications.revisions(scope, request.applicationNo()).size());
        assertCode(ErrorCode.CONFLICT, () -> invoiceApplications.issue(scope, request.applicationNo(),
                new IssueApplicationReq(1), "stale-" + sourceNo));
        var issued = invoiceApplications.issue(scope, request.applicationNo(),
                new IssueApplicationReq(2), "issue-" + sourceNo);
        var replay = invoiceApplications.issue(scope, request.applicationNo(),
                new IssueApplicationReq(2), "issue-" + sourceNo);
        assertEquals(issued.invoiceNo(), replay.invoiceNo());
        var linked = invoices.get(scope, issued.invoiceNo());
        assertEquals(request.applicationNo(), linked.applicationNo());
        assertEquals(2, linked.applicationRevisionNo());
        assertEquals("創勢科技股份有限公司", svc.queryForObject(
                "SELECT buyer_name FROM ivc_invoice WHERE invoice_no=?", String.class, issued.invoiceNo()));
        return issued;
    }

    /** S3：发票绑到自己的库之后，开票、折让的业务行一行都不落在主库的旧表里。 */
    @Test
    void issue_does_not_touch_primary_database() {
        sources.paid("SO1", 105_000);
        var receipt = issue("SO1");
        invoices.allowance(SCOPE, receipt.invoiceNo(), 30_000, "退貨");

        assertEquals(1, count("ivc_invoice"));
        assertEquals(1, count("ivc_allowance"));
        for (var table : List.of("ivc_invoice", "ivc_invoice_line", "ivc_allowance", "ivc_transmission",
                "ivc_number_range", "ivc_regime_profile")) {
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class), "主库的 " + table);
        }
        // 「打印事实已就绪」在发票提交之后才发：证明联、交易明细、折让证明单各一条
        verify(events, times(3)).publish(any(BusinessPrintFactReady.class));
    }

    /** 发票回滚时不留下任何事件：先提交、后发事件。 */
    @Test
    void print_fact_event_is_not_published_when_issue_rolls_back() {
        sources.paid("SO1", 105_000);
        svc.update("UPDATE ivc_number_range SET status='EXHAUSTED'");
        assertCode(ErrorCode.INVOICE_NUMBER_EXHAUSTED, () -> issue("SO1"));
        verify(events, times(0)).publish(any(BusinessPrintFactReady.class));
    }

    /**
     * 申请的防重回执在基础能力库（sys_idempotent），历史在统一审计（I-S16a）。同键重放原样返回；
     * 回执丢了，同一把键的重试按业务状态回原结果，不重复开票。
     */
    @Test
    void application_replay_uses_receipts_and_falls_back_to_business_state_when_receipts_are_lost() {
        sources.paid("SO1", 10_500);
        var buyer = new BuyerReq("50765634", "創勢科技股份有限公司", null, null, null);
        var request = invoiceApplications.submit(SCOPE, new SubmitApplicationReq("SUB_ORDER", "SO1", buyer), "k-submit");
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sys_idempotent WHERE endpoint='invoice.application.SUBMIT'"
                + " AND result_json IS NOT NULL", Integer.class), "回执记在基础能力库");
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ivc_invoice_application", Integer.class),
                "申请本身不在主库");
        assertEquals(request, invoiceApplications.submit(SCOPE, new SubmitApplicationReq("SUB_ORDER", "SO1", buyer),
                "k-submit"), "同键原样回放");
        assertCode(ErrorCode.CONFLICT, () -> invoiceApplications.submit(SCOPE, new SubmitApplicationReq("SUB_ORDER",
                "SO1", new BuyerReq("12345675", "另一個買方", null, null, null)), "k-submit"));

        jdbc.update("DELETE FROM sys_idempotent");
        assertEquals(request.applicationNo(), invoiceApplications.submit(SCOPE,
                new SubmitApplicationReq("SUB_ORDER", "SO1", buyer), "k-submit").applicationNo());
        assertCode(ErrorCode.CONFLICT, () -> invoiceApplications.submit(SCOPE, new SubmitApplicationReq("SUB_ORDER",
                "SO1", new BuyerReq("12345675", "另一個買方", null, null, null)), "k-other"));

        var issued = invoiceApplications.issue(SCOPE, request.applicationNo(), new IssueApplicationReq(1), "k-issue");
        assertEquals(issued, invoiceApplications.issue(SCOPE, request.applicationNo(), new IssueApplicationReq(1),
                "k-issue"));
        jdbc.update("DELETE FROM sys_idempotent");
        assertEquals(issued.invoiceNo(), invoiceApplications.issue(SCOPE, request.applicationNo(),
                new IssueApplicationReq(1), "k-issue").invoiceNo());
        assertEquals(1, count("ivc_invoice"));
        assertEquals(SCOPE.actorNo(), svc.queryForObject(
                "SELECT operator_no FROM ivc_invoice_application WHERE application_no=?", String.class,
                request.applicationNo()));

        var history = invoiceApplications.events(SCOPE, request.applicationNo());
        assertEquals(List.of("SUBMIT", "ISSUE"), history.stream().map(e -> e.action()).toList(),
                "历史来自统一审计，回放与兜底都不重复记");
        assertEquals("ISSUED", history.getLast().toStatus());
        assertEquals(issued.invoiceNo(), history.getLast().relatedInvoiceNo());
        assertTrue(audit.entries.stream().allMatch(e -> e.target().equals("INVOICE_APPLICATION:" + request.applicationNo())));
    }

    /** 业务自己失败时释放防重占位：同一把键修好后重试能补完，不会一直「处理中」。 */
    @Test
    void application_failure_releases_the_receipt_so_the_same_key_can_retry() {
        sources.paid("SO1", 10_500);
        var request = invoiceApplications.submit(SCOPE, new SubmitApplicationReq("SUB_ORDER", "SO1", null), "k-submit");
        svc.update("UPDATE ivc_number_range SET status='EXHAUSTED'");
        assertCode(ErrorCode.INVOICE_NUMBER_EXHAUSTED, () -> invoiceApplications.issue(SCOPE, request.applicationNo(),
                new IssueApplicationReq(1), "k-issue"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM sys_idempotent WHERE endpoint='invoice.application.ISSUE'",
                Integer.class), "失败的占位已释放");
        assertEquals(List.of("SUBMIT"), invoiceApplications.events(SCOPE, request.applicationNo()).stream()
                .map(e -> e.action()).toList(), "回滚的操作不记历史");
        svc.update("UPDATE ivc_number_range SET status='ACTIVE'");
        var issued = invoiceApplications.issue(SCOPE, request.applicationNo(), new IssueApplicationReq(1), "k-issue");
        assertEquals("ISSUED", invoiceApplications.get(SCOPE, request.applicationNo()).status());
        assertEquals(issued.invoiceNo(), invoiceApplications.get(SCOPE, request.applicationNo()).issuedInvoiceNo());
    }

    /** 路由并在税制行上；开通不再碰主库的通道申请、账户历史版、路由事件（新分库的主库没有这些表）。 */
    @Test
    void channel_route_lives_on_the_regime_profile_and_nothing_is_written_to_primary() {
        String rangeNo = svc.queryForObject("SELECT range_no FROM ivc_number_range LIMIT 1", String.class);
        String accountNo = bindChannel(SCOPE, "PROV", "12345675", "OFFICE-OLD", rangeNo, 0L);

        assertEquals(accountNo, svc.queryForObject(
                "SELECT active_account_no FROM ivc_regime_profile WHERE entity_no=?", String.class, SCOPE.entityNo()));
        assertEquals("TEST", svc.queryForObject(
                "SELECT environment FROM ivc_regime_profile WHERE entity_no=?", String.class, SCOPE.entityNo()));
        assertEquals(1, svc.queryForObject("SELECT current_revision FROM ivc_channel_account WHERE account_no=?",
                Integer.class, accountNo));
        assertEquals(32, accountNo.length(), "账户号列是 32 位");
        for (var table : List.of("ivc_channel_application", "ivc_channel_application_revision",
                "ivc_channel_application_event", "ivc_channel_account_revision", "ivc_channel_route_event",
                "ivc_channel_account")) {
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class), "主库的 " + table);
        }
        assertEquals(1, invoiceChannels.routes(SCOPE).size());
    }

    @Test
    void ac1NumbersAreSequentialAndConcurrentIssuesNeverDuplicate() throws Exception {
        for (int i = 1; i <= 3; i++) sources.paid("SO" + i, 105_000);
        assertEquals("AB00000001", issue("SO1").fiscalNumber());
        assertEquals("AB00000002", issue("SO2").fiscalNumber());
        assertEquals("AB00000003", issue("SO3").fiscalNumber());
        int n = 12;
        for (int i = 0; i < n; i++) sources.paid("C" + i, 10_000);
        var numbers = concurrently(n, i -> issue("C" + i).fiscalNumber());
        assertEquals(n, new HashSet<>(numbers).size());
        var all = svc.queryForList("SELECT fiscal_number FROM ivc_invoice ORDER BY fiscal_number", String.class);
        assertEquals(n + 3, all.size());
        assertEquals("AB00000015", all.getLast(), "no gaps: 15 numbers, 15 invoices");
        assertEquals(16, svc.queryForObject("SELECT next_no FROM ivc_number_range", Integer.class));
    }

    @Test
    void ac2ExhaustedRangeRejectsWithoutCreatingAnInvoice() {
        svc.update("UPDATE ivc_number_range SET next_no=50");
        sources.paid("SO1", 1_000);
        sources.paid("SO2", 1_000);
        assertEquals("AB00000050", issue("SO1").fiscalNumber());
        assertEquals("EXHAUSTED", svc.queryForObject("SELECT status FROM ivc_number_range", String.class));
        assertCode(ErrorCode.INVOICE_NUMBER_EXHAUSTED, () -> issue("SO2"));
        assertEquals(1, count("ivc_invoice"));
    }

    @Test
    void ac3SameSourceReturnsTheOriginalInvoiceEvenUnderConcurrency() throws Exception {
        sources.paid("SO1", 105_000);
        var results = concurrently(6, i -> issue("SO1").invoiceNo());
        assertEquals(1, new HashSet<>(results).size());
        assertEquals(1, count("ivc_invoice"));
        assertEquals(2, svc.queryForObject("SELECT next_no FROM ivc_number_range", Integer.class));
        assertEquals(1, count("ivc_transmission"));
    }

    @Test
    void ac4InvalidBuyerRejectedBeforeANumberIsTaken() {
        sources.paid("SO1", 1_000);
        assertCode(ErrorCode.INVOICE_BUYER_INVALID,
                () -> invoices.issue(SCOPE, "SUB_ORDER", "SO1", new Buyer("12345678", null, null, null, null)));
        assertCode(ErrorCode.INVOICE_BUYER_INVALID,
                () -> invoices.issue(SCOPE, "SUB_ORDER", "SO1", new Buyer(null, null, "3J0002", "/ABC+123", "8585")));
        assertEquals(1, svc.queryForObject("SELECT next_no FROM ivc_number_range", Integer.class));
    }

    @Test
    void ac5AmountsAgreeWithTheSourceAndB2bSplitsTax() {
        sources.byNo.put("BAD", new InvoiceSourcePort.InvoiceSource("RETAIL", "TWD", Instant.now(), 10_000,
                List.of(line("x", 9_000)), null));
        assertCode(ErrorCode.INVOICE_SOURCE_NOT_READY, () -> issue("BAD"));
        sources.paid("SO1", 105_000);
        var r = invoices.issue(SCOPE, "SUB_ORDER", "SO1", new Buyer("22099131", "台積", null, null, null));
        var row = svc.queryForMap("SELECT sales_minor, tax_minor, total_minor, buyer_type FROM ivc_invoice"
                + " WHERE invoice_no=?", r.invoiceNo());
        assertEquals(100_000L, ((Number) row.get("sales_minor")).longValue());
        assertEquals(5_000L, ((Number) row.get("tax_minor")).longValue());
        assertEquals(105_000L, ((Number) row.get("total_minor")).longValue());
        assertEquals("B2B", row.get("buyer_type"));
        assertEquals(105_000L, svc.queryForObject(
                "SELECT SUM(amount_minor) FROM ivc_invoice_line WHERE invoice_no=?", Long.class, r.invoiceNo()));
    }

    @Test
    void ac5MixedTaxTypesArePersistedPerLineAndInTheUploadMessage() {
        sources.byNo.put("MIX", new InvoiceSourcePort.InvoiceSource("FOOD", "TWD", Instant.now(), 155_000,
                List.of(line("餐點", 105_000, InvoiceSourcePort.Line.TAXABLE),
                        line("外銷", 20_000, InvoiceSourcePort.Line.ZERO),
                        line("書籍", 30_000, InvoiceSourcePort.Line.EXEMPT)), null));
        var r = invoices.issue(SCOPE, "SUB_ORDER", "MIX", new Buyer("22099131", null, null, null, null));
        var vo = invoices.get(SCOPE, r.invoiceNo());
        assertEquals(100_000, vo.salesMinor());
        assertEquals(5_000, vo.taxMinor());
        assertEquals(20_000, vo.zeroTaxSalesMinor());
        assertEquals(30_000, vo.freeTaxSalesMinor());
        assertEquals(List.of("TAXABLE", "ZERO", "EXEMPT"),
                vo.lines().stream().map(l -> l.taxType()).toList());
        String payload = svc.queryForObject("SELECT payload FROM ivc_transmission WHERE ref_no=?", String.class,
                r.invoiceNo());
        assertTrue(payload.matches("(?s).*\"TaxType\":\\s*\"9\".*"), payload);
        assertTrue(payload.matches("(?s).*\"ZeroTaxSalesAmount\":\\s*200.*"), payload);
    }

    /**
     * 打统编（B2B）时上传报文的应税明细用未税单价 / 金额（汎宇《POS API 測試注意事項》「F0401才用未稅」：有统编 75 → 71）；
     * 免税、零税率明细不变；应税明细未税金额合计等于主档应税销售额，尾差放在最后一条应税明细。B2C 仍送含税。
     */
    @Test
    void b2bTaxableLinesAreSentUntaxedAndAddUpToTheSalesAmount() throws Exception {
        sources.byNo.put("MIX", new InvoiceSourcePort.InvoiceSource("FOOD", "TWD", Instant.now(), 15_000,
                List.of(line("咖啡", 7_500, InvoiceSourcePort.Line.TAXABLE),
                        line("書籍", 7_500, InvoiceSourcePort.Line.EXEMPT)), null));
        var mix = json(payloadOf(invoices.issue(SCOPE, "SUB_ORDER", "MIX", new Buyer("22099131", null, null, null, null))
                .invoiceNo()));
        var items = mix.path("Details").path("ProductItem");
        assertEquals("71", items.get(0).path("UnitPrice").asText(), "应税明细未税");
        assertEquals("71", items.get(0).path("Amount").asText());
        assertEquals("75", items.get(1).path("UnitPrice").asText(), "免税明细不变");
        assertEquals("75", items.get(1).path("Amount").asText());
        assertEquals(71, mix.path("Amount").path("SalesAmount").asLong());
        assertEquals(75, mix.path("Amount").path("FreeTaxSalesAmount").asLong());
        assertEquals(4, mix.path("Amount").path("TaxAmount").asLong());
        assertEquals(150, mix.path("Amount").path("TotalAmount").asLong());

        // 逐行四舍五入合计 99，主档 100：尾差进最后一条应税明细；数量 2 时单价 = 未税金额 / 数量
        sources.byNo.put("ROUND", new InvoiceSourcePort.InvoiceSource("FOOD", "TWD", Instant.now(), 10_500,
                List.of(line("甲", 3_300, InvoiceSourcePort.Line.TAXABLE), line("乙", 3_300, InvoiceSourcePort.Line.TAXABLE),
                        new InvoiceSourcePort.Line("丙", "丙", BigDecimal.valueOf(2), null, 1_950, 3_900,
                                InvoiceSourcePort.Line.TAXABLE)), null));
        var round = json(payloadOf(invoices.issue(SCOPE, "SUB_ORDER", "ROUND",
                new Buyer("22099131", null, null, null, null)).invoiceNo()));
        var r = round.path("Details").path("ProductItem");
        assertEquals(List.of("31", "31", "38"), List.of(r.get(0).path("Amount").asText(), r.get(1).path("Amount").asText(),
                r.get(2).path("Amount").asText()));
        assertEquals("19", r.get(2).path("UnitPrice").asText(), "38 / 2");
        assertEquals(100, round.path("Amount").path("SalesAmount").asLong());
        assertEquals(5, round.path("Amount").path("TaxAmount").asLong());

        sources.byNo.put("B2C", new InvoiceSourcePort.InvoiceSource("FOOD", "TWD", Instant.now(), 7_500,
                List.of(line("咖啡", 7_500, InvoiceSourcePort.Line.TAXABLE)), null));
        var b2c = json(payloadOf(issue("B2C").invoiceNo())).path("Details").path("ProductItem").get(0);
        assertEquals("75", b2c.path("UnitPrice").asText(), "B2C 仍送含税");
        assertEquals("75", b2c.path("Amount").asText());
    }

    private String payloadOf(String invoiceNo) {
        return svc.queryForObject("SELECT payload FROM ivc_transmission WHERE message_type='ISSUE' AND ref_no=?",
                String.class, invoiceNo);
    }

    private static tools.jackson.databind.JsonNode json(String text) {
        return JsonMapper.builder().build().readTree(text);
    }

    @Test
    void ac6ProofSnapshotCarriesCodesAndPrintCenterIsWoken() {
        sources.paid("SO1", 105_000);
        var r = issue("SO1");
        assertTrue(r.printMark());
        var ref = InvoicePrintSourceFactsPortImpl.ref(row(r.invoiceNo()));
        var fact = printSource.snapshot(ref);
        assertEquals(Printability.READY, fact.printability());
        String json = fact.immutablePayload().canonicalJson();
        assertTrue(json.contains("\"barcode\":\"" + period + r.fiscalNumber() + r.randomCode() + "\""));
        assertTrue(json.contains("\"qrLeft\":\"" + r.fiscalNumber()));
        assertTrue(json.contains("\"periodLabel\":\"" + TwPeriods.label(period) + "\""));
        verify(events, times(2)).publish(any(BusinessPrintFactReady.class));
        assertEquals(GuardDecision.ALLOW_HISTORICAL_RECEIPT, printSource.executionGuard(ref).decision());
    }

    @Test
    void ac7CarrierOrDonationMeansNoProof() {
        sources.paid("SO1", 1_000);
        var r = invoices.issue(SCOPE, "SUB_ORDER", "SO1", new Buyer(null, null, "3J0002", "/ABC+123", null));
        assertFalse(r.printMark());
        // 不出证明联，只唤醒交易明细（顾客手上的收据）
        verify(events, times(1)).publish(any(BusinessPrintFactReady.class));
        verify(events).publish(argThat((DomainEvent e) -> e instanceof BusinessPrintFactReady ready
                && InvoicePrintSourceFactsPortImpl.DETAIL_SCENE.equals(ready.factRef().scene())));
        var fact = printSource.snapshot(InvoicePrintSourceFactsPortImpl.ref(row(r.invoiceNo())));
        assertEquals(Printability.BLOCKED, fact.printability());
        assertEquals("invoice.proofNotPrintable", fact.blockCode());
    }

    @Test
    void ac9VoidInPeriodFreesTheSourceForANewNumber() {
        sources.paid("SO1", 1_000);
        var first = issue("SO1");
        var voided = invoices.voidInvoice(SCOPE, first.invoiceNo(), "開錯統編");
        assertEquals("VOIDED", voided.status());
        assertEquals(1, svc.queryForObject(
                "SELECT COUNT(*) FROM ivc_transmission WHERE message_type='VOID' AND ref_no=?", Integer.class,
                first.invoiceNo()));
        var ref = InvoicePrintSourceFactsPortImpl.ref(row(first.invoiceNo()));
        assertEquals(GuardDecision.CANCEL_UNSUBMITTED_EXECUTION, printSource.executionGuard(ref).decision());
        var second = issue("SO1");
        assertNotEquals(first.fiscalNumber(), second.fiscalNumber());
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> invoices.voidInvoice(SCOPE, first.invoiceNo(), "again"));
    }

    // ------------------------------------------------------------------ P3 刷卡 T-10：退款后的发票处理

    @Test
    void refundFullInPeriodVoidsTheInvoiceOnceByRefundNo() {
        sources.paid("SO-RV", 1_000);
        var r = issue("SO-RV");
        assertTrue(port.refundAdjustment(SCOPE, "SUB_ORDER", "SO-RV", "RV1", 1_000).isEmpty(), "开了票、还没处理：待处理");
        var done = port.adjustForRefund(SCOPE, "SUB_ORDER", "SO-RV", "RV1", 1_000, 1_000, true);
        assertEquals(new RefundAdjustment(RefundAdjustment.VOIDED, r.invoiceNo(), null), done);
        assertEquals(done, port.adjustForRefund(SCOPE, "SUB_ORDER", "SO-RV", "RV1", 1_000, 1_000, true), "重复事件");
        assertEquals(done, port.refundAdjustment(SCOPE, "SUB_ORDER", "SO-RV", "RV1", 1_000).orElseThrow());
        assertEquals("VOIDED|刷卡退款 RV1", svc.queryForObject(
                "SELECT CONCAT(status,'|',void_reason) FROM ivc_invoice WHERE invoice_no=?", String.class, r.invoiceNo()));
        assertEquals(1, svc.queryForObject(
                "SELECT COUNT(*) FROM ivc_transmission WHERE message_type='VOID' AND ref_no=?", Integer.class,
                r.invoiceNo()));
        assertEquals(0, count("ivc_allowance"));
    }

    @Test
    void refundFullAcrossPeriodsIsAnAllowanceInsteadOfAVoid() {
        sources.paid("SO-RP", 1_000);
        var r = issue("SO-RP");
        svc.update("UPDATE ivc_invoice SET period_code='11410' WHERE invoice_no=?", r.invoiceNo());
        var done = port.adjustForRefund(SCOPE, "SUB_ORDER", "SO-RP", "RP1", 1_000, 1_000, true);
        assertEquals(RefundAdjustment.ALLOWANCE, done.action());
        assertEquals("ISSUED", row(r.invoiceNo()).getStatus());
        assertEquals("1000|刷卡退款 RP1|" + done.allowanceNo(), svc.queryForObject(
                "SELECT CONCAT(amount_minor,'|',reason,'|',allowance_no) FROM ivc_allowance", String.class));
    }

    @Test
    void partialRefundsAreAllowancesNotDoubledOnRepeatAndTheLastFullOneCannotVoidAnymore() {
        sources.paid("SO-RA", 105_000);
        var r = issue("SO-RA");
        var first = port.adjustForRefund(SCOPE, "SUB_ORDER", "SO-RA", "RA1", 30_000, 30_000, false);
        assertEquals(RefundAdjustment.ALLOWANCE, first.action());
        assertEquals(first, port.adjustForRefund(SCOPE, "SUB_ORDER", "SO-RA", "RA1", 30_000, 30_000, false), "重复事件");
        assertEquals(1, count("ivc_allowance"));
        var second = port.adjustForRefund(SCOPE, "SUB_ORDER", "SO-RA", "RA2", 20_000, 50_000, false);
        assertNotEquals(first.allowanceNo(), second.allowanceNo());
        // 退完但已有折让：作废不了，剩余也开折让
        var last = port.adjustForRefund(SCOPE, "SUB_ORDER", "SO-RA", "RA3", 55_000, 105_000, true);
        assertEquals(RefundAdjustment.ALLOWANCE, last.action());
        assertEquals(105_000L, row(r.invoiceNo()).getAllowedMinor());
        assertCode(ErrorCode.INVOICE_ALLOWANCE_EXCEEDED,
                () -> port.adjustForRefund(SCOPE, "SUB_ORDER", "SO-RA", "RA4", 1_000, 106_000, false));
        assertTrue(port.refundAdjustment(SCOPE, "SUB_ORDER", "SO-RA", "RA4", 106_000).isEmpty(), "超额的那笔仍待人工");
    }

    /** X57：先退 200 再按净收 300 开票，那笔退款晚到的、重投的事件都不再折让；之后再退的照常折让，退完也只折剩下的 */
    @Test
    void refundsAlreadyTakenOffTheInvoiceAreNotTakenOffAgain() {
        sources.paid("SO-RB", 50_000);
        sources.refundBeforeIssue("SO-RB", 20_000);
        var r = issue("SO-RB");
        assertEquals(30_000, r.totalMinor());
        assertEquals(RefundAdjustment.none(), port.refundAdjustment(SCOPE, "SUB_ORDER", "SO-RB", "RB1", 20_000)
                .orElseThrow());
        assertEquals(RefundAdjustment.none(),
                port.adjustForRefund(SCOPE, "SUB_ORDER", "SO-RB", "RB1", 20_000, 20_000, false));
        assertEquals(0, count("ivc_allowance"));

        assertTrue(port.refundAdjustment(SCOPE, "SUB_ORDER", "SO-RB", "RB2", 30_000).isEmpty(), "开票之后退的：待处理");
        assertEquals(RefundAdjustment.ALLOWANCE,
                port.adjustForRefund(SCOPE, "SUB_ORDER", "SO-RB", "RB2", 10_000, 30_000, false).action());
        assertEquals(RefundAdjustment.none(),
                port.adjustForRefund(SCOPE, "SUB_ORDER", "SO-RB", "RB1", 20_000, 20_000, false), "事件乱序");
        assertEquals(RefundAdjustment.ALLOWANCE,
                port.adjustForRefund(SCOPE, "SUB_ORDER", "SO-RB", "RB3", 20_000, 50_000, true).action());
        assertEquals(30_000L, row(r.invoiceNo()).getAllowedMinor());

        // 开票后一次退完剩下的：还没折让过，作废
        sources.paid("SO-RC", 50_000);
        sources.refundBeforeIssue("SO-RC", 20_000);
        issue("SO-RC");
        assertEquals(RefundAdjustment.VOIDED,
                port.adjustForRefund(SCOPE, "SUB_ORDER", "SO-RC", "RC2", 30_000, 50_000, true).action());
    }

    @Test
    void refundOfAnUninvoicedSourceHasNothingToAdjust() {
        assertEquals(RefundAdjustment.none(), port.refundAdjustment(SCOPE, "SUB_ORDER", "SO-RN", "RN1", 1_000)
                .orElseThrow());
        assertEquals(RefundAdjustment.none(),
                port.adjustForRefund(SCOPE, "SUB_ORDER", "SO-RN", "RN1", 1_000, 1_000, true));
    }

    @Test
    void ac10PreviousPeriodCannotBeVoided() {
        sources.paid("SO1", 1_000);
        var r = issue("SO1");
        svc.update("UPDATE ivc_invoice SET period_code='11410' WHERE invoice_no=?", r.invoiceNo());
        assertCode(ErrorCode.INVOICE_VOID_PERIOD_CLOSED, () -> invoices.voidInvoice(SCOPE, r.invoiceNo(), "x"));
    }

    @Test
    void ac11AllowancesNeverExceedTheInvoice() {
        sources.paid("SO1", 105_000);
        var r = issue("SO1");
        var after = invoices.allowance(SCOPE, r.invoiceNo(), 30_000, "退一杯");
        assertEquals(30_000, after.allowedMinor());
        assertEquals(1_400, after.allowances().getFirst().taxMinor(), "300 元含稅中的稅額 = 300 − round(285.71)");
        assertCode(ErrorCode.INVOICE_ALLOWANCE_EXCEEDED, () -> invoices.allowance(SCOPE, r.invoiceNo(), 80_000, "x"));
        assertEquals(1, count("ivc_allowance"));
        assertEquals(r.fiscalNumber() + "01", svc.queryForObject(
                "SELECT fiscal_allowance_number FROM ivc_allowance", String.class), "对外折让单号 = 发票号码 + 序号");
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> invoices.voidInvoice(SCOPE, r.invoiceNo(), "x"));
    }

    @Test
    void ac28ProviderAccountIsSealedVerifiedAndAllocatesRanges() {
        var profile = setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人", "PROV", null,
                null, null, "OFFICE-1", "pos-user", "pos-secret", null, null));
        assertEquals("OFFICE-1", profile.providerAccountCode());
        assertTrue(profile.providerCredentialConfigured());
        var row = svc.queryForMap("SELECT * FROM ivc_regime_profile WHERE entity_no='E1'");
        // 账号密码封进密钥库，业务行只存引用、没有明文列（TDD-发票凭据回到密钥库 AC1 / 版本 B）
        assertFalse(row.containsKey("provider_user") || row.containsKey("provider_password")
                || row.containsKey("qr_aes_key"));
        long accountRef = ((Number) row.get("provider_secret_ref")).longValue();
        assertEquals(new KeyOwner(SecretNamespace.PLATFORM, "INVOICE_PROVIDER", ((Number) row.get("id")).longValue()),
                ((MemoryVault) secretVault).owners.get(accountRef));
        svc.update("UPDATE ivc_regime_profile SET qr_key_ref=NULL");
        assertFalse(setup.profile(SCOPE).orElseThrow().qrKeyConfigured());

        var office = setup.verifyProvider(SCOPE);
        assertTrue(office.qrKeyStored(), "服务商回的 QR 金钥封进密钥库");
        assertTrue(setup.profile(SCOPE).orElseThrow().qrKeyConfigured());
        var keyed = svc.queryForMap("SELECT qr_key_ref FROM ivc_regime_profile WHERE entity_no='E1'");
        assertTrue(((MemoryVault) secretVault).owners.containsKey(((Number) keyed.get("qr_key_ref")).longValue()));
        assertEquals(new InvoiceGateway.ProviderAccount("OFFICE-1", "pos-user", "pos-secret"), provider.seen.getFirst());

        var range = setup.fetchProviderRange(SCOPE, period);
        assertEquals("PROVIDER", range.allocationOwner());
        assertEquals(12_345_600, range.startNo());
        assertEquals(range.rangeNo(), setup.fetchProviderRange(SCOPE, period).rangeNo(), "同一段取回两次只入库一次");
        assertEquals(1, svc.queryForObject(
                "SELECT COUNT(*) FROM ivc_number_range WHERE allocation_owner='PROVIDER' AND apply_id='APPLY-1'",
                Integer.class));

        sources.paid("SO1", 1_000);
        var r = issue("SO1");
        provider.seen.clear();
        assertEquals(1, transmissions.transmitDue(10).done());
        assertEquals("pos-secret", provider.seen.getFirst().secret(), "上传时现解账号");
        assertEquals("P-" + r.invoiceNo(), svc.queryForObject(
                "SELECT gateway_ref FROM ivc_transmission WHERE ref_no=?", String.class, r.invoiceNo()));
    }

    /** AC43：发票打印模拟取本张票的打印件 —— 应印的证明联、交易明细、未作废的折让证明单；作废的票不出；别店的票查不到。 */
    @Test
    void ac43PrintFactsListTheDocumentsThisInvoiceCanPrint() {
        sources.paid("SO1", 105_000);
        var r = issue("SO1");
        var facts = invoices.printFacts(SCOPE, r.invoiceNo());
        assertEquals(List.of("INVOICE_PROOF", "INVOICE_DETAIL"), facts.stream().map(f -> f.scene()).toList());
        var proof = facts.getFirst().factRef();
        assertEquals("INVOICE", proof.sourceType());
        assertEquals(r.invoiceNo(), proof.factNo());
        assertEquals(row(r.invoiceNo()).getProofSnapshotHash(), proof.snapshotHash(), "引用的就是冻结的那份内容");

        var allowed = invoices.allowance(SCOPE, r.invoiceNo(), 10_000, "退一杯");
        var allowanceNo = allowed.allowances().getFirst().allowanceNo();
        var withAllowance = invoices.printFacts(SCOPE, r.invoiceNo());
        assertEquals("INVOICE_ALLOWANCE", withAllowance.getLast().scene());
        assertEquals(allowanceNo, withAllowance.getLast().docNo());
        assertEquals("INVOICE_ALLOWANCE", withAllowance.getLast().factRef().sourceType());

        sources.paid("SO2", 1_000);
        var voided = issue("SO2");
        invoices.voidInvoice(SCOPE, voided.invoiceNo(), "開錯");
        assertEquals(List.of(), invoices.printFacts(SCOPE, voided.invoiceNo()), "作废的票不出证明联与明细");
        assertCode(ErrorCode.INVOICE_NOT_FOUND,
                () -> invoices.printFacts(new Scope("T1", "E1", "S2", "U1"), r.invoiceNo()));
    }

    /**
     * §24 AC-P7：POS 收款来源（PAY_ORDER / OFFLINE_RECORD）走同一条通用链路 —— 同来源二次开票回原票、
     * 来源键带类型（同号不同类型是两张票）、作废后可重开、打印事实照出。
     */
    @Test
    void acP7PosSourcesIssueOnceVoidAndPrintLikeSubOrder() {
        sources.paid("POS1", 12_300);
        var record = invoices.issue(SCOPE, "OFFLINE_RECORD", "POS1", Buyer.consumer());
        assertEquals(12_300L, row(record.invoiceNo()).getTotalMinor());
        assertEquals(record.invoiceNo(), invoices.issue(SCOPE, "OFFLINE_RECORD", "POS1", Buyer.consumer()).invoiceNo());
        var payment = invoices.issue(SCOPE, "PAY_ORDER", "POS1", Buyer.consumer());
        assertNotEquals(record.invoiceNo(), payment.invoiceNo(), "来源键是 类型:单号");
        assertEquals(payment.invoiceNo(), invoices.issue(SCOPE, "PAY_ORDER", "POS1", Buyer.consumer()).invoiceNo());
        assertEquals(2, count("ivc_invoice"));
        assertEquals("OFFLINE_RECORD:POS1", row(record.invoiceNo()).getActiveSourceKey());
        assertEquals(List.of("INVOICE_PROOF", "INVOICE_DETAIL"),
                invoices.printFacts(SCOPE, payment.invoiceNo()).stream().map(f -> f.scene()).toList());

        invoices.voidInvoice(SCOPE, payment.invoiceNo(), "開錯");
        var again = invoices.issue(SCOPE, "PAY_ORDER", "POS1", Buyer.consumer());
        assertNotEquals(payment.fiscalNumber(), again.fiscalNumber());
        assertCode(ErrorCode.INVOICE_SOURCE_NOT_READY,
                () -> invoices.issue(SCOPE, "OFFLINE_RECORD", "NOPE", Buyer.consumer()));
    }

    /** AC40（数据域，§18.7）：运营会话只看自己商家范围内的主体；空范围一个都看不到；不限则全部可见。 */
    @Test
    void ac40OpsViewsAreNarrowedToTheStaffMerchantScope() {
        var e2 = new Scope("T1", "E2", "S9", "U1");
        setup.saveProfile(e2, new RegimeProfileReq("TW_EGUI", "53212539", "第二家", "TEST", null, null, null,
                null, null, null, null, null));
        sources.paid("SO1", 1_000);
        var r = issue("SO1");   // E1 的一张票与一条上传任务
        var sellerQ = new OpsSellerQuery(null, null, null, null, null);
        var taskQ = new OpsTransmissionQuery(null, null, null, null, null);
        var invoiceQ = new OpsInvoiceQuery(null, null, null, null, null, null, null);

        assertEquals(List.of("E1", "E2"), ops.sellers("T1", null, sellerQ).records().stream()
                .map(OpsSellerVO::entityNo).toList(), "不限 = 全部");
        assertEquals(List.of("E2"), ops.sellers("T1", Set.of("E2"), sellerQ).records().stream()
                .map(OpsSellerVO::entityNo).toList());
        assertEquals(0, ops.transmissions("T1", Set.of("E2"), taskQ).total(), "E1 的任务对 E2 范围不可见");
        assertEquals(0, invoices.listForOps("T1", Set.of("E2"), invoiceQ).total());
        assertEquals(1, ops.transmissions("T1", Set.of("E1"), taskQ).total());
        assertEquals(r.invoiceNo(), invoices.listForOps("T1", Set.of("E1"), invoiceQ).records().getFirst().invoiceNo());
        assertEquals(0, ops.sellers("T1", Set.of(), sellerQ).total(), "只配了社区 / 自提点维度 = 一个都看不到");
        assertEquals(0, ops.transmissions("T1", Set.of(), taskQ).total());
        assertEquals(0, invoices.listForOps("T1", Set.of(), invoiceQ).total());
    }

    /**
     * AC42：系统默认市场与供应商；商家可在该市场支持的供应商里自选（迁移过来的商户）；改回跟随默认；
     * 开出的票冻结在当时那家，之后切换不改走别家，查单也去当时那家查。
     */
    @Test
    void ac42DefaultMarketAndProviderWithMerchantChoiceFrozenAtIssue() {
        var options = setup.providerOptions(null);
        assertEquals("TW_EGUI", options.regimeCode(), "不传市场 = 系统默认市场");
        assertEquals("TEST", options.defaultGatewayCode());
        assertEquals(List.of("TEST", "PROV", "PROV2"), options.options().stream().map(o -> o.code()).toList(), "默认的排第一");
        var prov = options.options().get(1);
        assertTrue(prov.requiresAccount() && prov.verifiable() && prov.rangeProvided() && prov.queryable());
        assertTrue(options.options().getFirst().isDefault() && !options.options().getFirst().requiresAccount());

        var followed = setup.saveProfile(SCOPE, new RegimeProfileReq(null, "12345675", "示例營業人", null, null, null,
                null, null, null, null, null, null));
        assertEquals("TW_EGUI", followed.regimeCode());
        assertEquals("TEST", followed.gatewayCode());
        assertEquals("DEFAULT", followed.gatewaySource());
        assertEquals(null, svc.queryForObject("SELECT gateway_code FROM ivc_regime_profile", String.class),
                "跟随默认存空值：默认一换，它就跟着换");
        assertCode(ErrorCode.INVOICE_GATEWAY_UNSUPPORTED, () -> setup.saveProfile(SCOPE, new RegimeProfileReq(
                "TW_EGUI", "12345675", "示例營業人", "NOPE", null, null, null, null, null, null, null, null)));

        useProvider();
        assertEquals("MERCHANT", setup.profile(SCOPE).orElseThrow().gatewaySource());
        sources.paid("SO1", 1_000);
        var first = issue("SO1");
        setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人", "", null, null, null,
                "OFFICE-1", null, null, null, null));
        assertEquals("DEFAULT", setup.profile(SCOPE).orElseThrow().gatewaySource(), "空串 = 改回跟随默认");
        sources.paid("SO2", 1_000);
        var second = issue("SO2");
        assertEquals("PROV", svc.queryForObject("SELECT gateway_code FROM ivc_transmission WHERE ref_no=?",
                String.class, first.invoiceNo()), "开出的票冻结在当时的供应商");
        assertEquals("TEST", svc.queryForObject("SELECT gateway_code FROM ivc_transmission WHERE ref_no=?",
                String.class, second.invoiceNo()));
        provider.seen.clear();
        transmissions.checkWithProvider(SCOPE, first.invoiceNo());
        assertEquals(1, provider.seen.size(), "查单去当时那家查，哪怕主体已换到不能查单的默认供应商");
    }

    @Test
    void ac40OpsSeesEverySellerWithBacklogAndRangesAndFiltersByProblem() {
        var e2 = new Scope("T1", "E2", "S9", "U9");
        setup.saveProfile(e2, new RegimeProfileReq("TW_EGUI", "53212539", "第二家", "PROV", null, null, null,
                "OFFICE-2", "u", "p", null, null));
        sources.paid("SO1", 105_000);
        var r = issue("SO1");
        invoices.allowance(SCOPE, r.invoiceNo(), 30_000, "退一杯");
        svc.update("UPDATE ivc_transmission SET report_deadline_at = UTC_TIMESTAMP(3) - INTERVAL 1 MINUTE"
                + " WHERE message_type = 'ISSUE'");

        var all = ops.sellers("T1", null, new OpsSellerQuery(null, null, null, null, null)).records();
        assertEquals(List.of("E1", "E2"), all.stream().map(OpsSellerVO::entityNo).toList());
        var e1 = all.getFirst();
        assertEquals(2, e1.pending(), "开立 + 折让两条未送达");
        assertEquals(1, e1.overdue());
        assertEquals(50, e1.currentRemaining() + 1, "AB 1–50 已用掉 1 张");
        assertEquals(0, all.get(1).currentRemaining());

        assertEquals(List.of("E1"), entities(new OpsSellerQuery(null, "OVERDUE", null, null, null)));
        assertEquals(List.of("E1", "E2"), entities(new OpsSellerQuery(null, "LOW_RANGE", null, null, null)),
                "E1 剩 49 < 50，E2 没号段");
        assertEquals(List.of("E2"), entities(new OpsSellerQuery("PROV", null, null, null, null)));
        assertEquals(List.of("E2"), entities(new OpsSellerQuery(null, null, "53212539", null, null)));
        svc.update("UPDATE ivc_regime_profile SET provider_held_at = UTC_TIMESTAMP(3), provider_hold_reason = 'x'"
                + " WHERE entity_no = 'E2'");
        assertEquals(List.of("E2"), entities(new OpsSellerQuery(null, "HELD", null, null, null)));
        assertEquals(1, ops.sellers("T1", null, new OpsSellerQuery(null, null, null, 2, 1)).records().size(), "分页");

        var late = ops.transmissions("T1", null, new OpsTransmissionQuery(null, null, true, null, null)).records();
        assertEquals(1, late.size());
        assertEquals(r.fiscalNumber(), late.getFirst().fiscalNumber());
        assertTrue(late.getFirst().overdue());
        var allowanceTask = ops.transmissions("T1", null, new OpsTransmissionQuery("E1", null, null, null, null)).records()
                .stream().filter(t -> "ALLOWANCE".equals(t.messageType())).findFirst().orElseThrow();
        assertEquals(r.invoiceNo(), allowanceTask.invoiceNo(), "折让任务对回原发票");

        assertEquals(1, invoices.listForOps("T1", null, new OpsInvoiceQuery(null, null, r.fiscalNumber(), null, null, null,
                null)).total());
        assertEquals(new Scope("T1", "E1", "S1", "OPS1"), invoices.scopeOf("T1", r.invoiceNo(), "OPS1"));
        assertCode(ErrorCode.INVOICE_NOT_FOUND, () -> invoices.scopeOf("T1", "NOPE", "OPS1"));

        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sys_function_point"
                + " WHERE point_code = 'OPS_FINANCE__E_INVOICES' AND href = '/e-invoices'", Integer.class));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_point"
                + " WHERE point_code = 'OPS_FINANCE__E_INVOICES'", Integer.class), "超管与财务");
    }

    private List<String> entities(OpsSellerQuery q) {
        return ops.sellers("T1", null, q).records().stream().map(OpsSellerVO::entityNo).toList();
    }

    @Test
    void ac39ProviderCheckReconcilesDeliveredUploadsAndFlagsMismatches() {
        sources.paid("SO1", 1_000);
        var r = issue("SO1");
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> transmissions.checkWithProvider(SCOPE, r.invoiceNo()));

        useProvider();
        sources.paid("SO2", 1_000);
        var r2 = issue("SO2");
        provider.sendCode = "S1";   // 上传回「失败」→ 待人工；实际上鲸跃已收到
        transmissions.transmitDue(10);
        assertEquals("REVIEW", invoices.get(SCOPE, r2.invoiceNo()).uploadStatus());

        var check = transmissions.checkWithProvider(SCOPE, r2.invoiceNo());
        assertEquals(List.of("ISSUE"), check.reconciled(), "鲸跃已有这张票：补记已送达");
        assertEquals("CONSISTENT", check.verdict());
        assertEquals("SENT", invoices.get(SCOPE, r2.invoiceNo()).uploadStatus());
        assertEquals(List.of(), transmissions.checkWithProvider(SCOPE, r2.invoiceNo()).reconciled(), "已送达不重复补记");

        provider.queryState = QueryCapability.ProviderInvoiceStatus.State.NOT_FOUND;
        assertEquals("MISMATCH", transmissions.checkWithProvider(SCOPE, r2.invoiceNo()).verdict(),
                "本地已送达、鲸跃查无此票：告警");

        invoices.voidInvoice(SCOPE, r2.invoiceNo(), "開錯");
        provider.queryState = QueryCapability.ProviderInvoiceStatus.State.ISSUED;
        assertEquals("PENDING_UPLOAD", transmissions.checkWithProvider(SCOPE, r2.invoiceNo()).verdict(),
                "作废还没送达：差异只是待补传");
        provider.queryState = QueryCapability.ProviderInvoiceStatus.State.VOIDED;
        var voided = transmissions.checkWithProvider(SCOPE, r2.invoiceNo());
        assertEquals(List.of("VOID"), voided.reconciled());
        assertEquals("CONSISTENT", voided.verdict());

        provider.failCode = "invalid";
        var e = assertThrows(BizException.class, () -> transmissions.checkWithProvider(SCOPE, r2.invoiceNo()));
        assertEquals(ErrorCode.INVOICE_PROVIDER_REJECTED, e.errorCode());
        assertCode(ErrorCode.INVOICE_NOT_FOUND, () -> transmissions.checkWithProvider(SCOPE, "NOPE"));
    }

    @Test
    void ac38ManualRangesWarnOnceWhenLowOnceWhenEmptyAndOnceForAMissingNextPeriod() {
        setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人", "TEST", null, null, null,
                null, null, null, 60, null));
        var view = setup.profile(SCOPE).orElseThrow();
        assertEquals(50, view.currentRemaining());
        assertEquals(60, view.rangeLowWater());
        var now = Instant.now();
        assertArrayEquals(new int[] {1, 0}, setup.watchRanges(now, Duration.ZERO), "50 < 60：提醒");
        assertArrayEquals(new int[] {0, 0}, setup.watchRanges(now, Duration.ZERO), "同期同级只提醒一次");

        svc.update("UPDATE ivc_number_range SET next_no = end_no + 1, status = 'EXHAUSTED'");
        assertArrayEquals(new int[] {1, 0}, setup.watchRanges(now, Duration.ZERO), "用尽再提醒一次");
        assertArrayEquals(new int[] {0, 0}, setup.watchRanges(now, Duration.ZERO));

        setup.addRange(SCOPE, new NumberRangeReq("TW_EGUI", period, "AB", 51, 200, null));
        assertArrayEquals(new int[] {0, 0}, setup.watchRanges(now, Duration.ZERO));
        assertEquals(null, svc.queryForObject("SELECT range_alert_key FROM ivc_store_setting WHERE store_no = 'S1'",
                String.class), "补足后清掉，下次跌破重新提醒");

        var end = TwPeriods.periodEnd(period);
        assertArrayEquals(new int[] {0, 0}, setup.watchRanges(end.minus(Duration.ofDays(6)), Duration.ofDays(5)),
                "离期末还远：不查下期");
        assertArrayEquals(new int[] {1, 0}, setup.watchRanges(end.minus(Duration.ofHours(1)), Duration.ofDays(5)),
                "期末前下期没号段：提醒");
        assertArrayEquals(new int[] {0, 0}, setup.watchRanges(end.minus(Duration.ofMinutes(30)), Duration.ofDays(5)));
    }

    @Test
    void ac38AutoFetchAsksTheProviderOnceAndNeverWhileTheAccountIsHeld() {
        setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人", "PROV", null, null, null,
                "OFFICE-1", "pos-user", "pos-secret", 60, true));
        var now = Instant.now();
        assertArrayEquals(new int[] {0, 1}, setup.watchRanges(now, Duration.ZERO), "余量不足先自动领号，领到即不提醒");
        assertEquals(100, setup.profile(SCOPE).orElseThrow().currentRemaining());
        assertEquals(List.of("S1"), svc.queryForList("SELECT store_no FROM ivc_number_range"
                + " WHERE allocation_owner = 'PROVIDER'", String.class), "自动领号领给缺号的那家店");

        var end = TwPeriods.periodEnd(period);
        assertArrayEquals(new int[] {0, 1}, setup.watchRanges(end.minus(Duration.ofHours(1)), Duration.ofDays(5)),
                "期末前自动领下期");
        assertEquals(1, svc.queryForObject("SELECT COUNT(*) FROM ivc_number_range WHERE period_code = ?"
                + " AND allocation_owner = 'PROVIDER'", Integer.class, TwPeriods.periodOf(end)), "下期号段已入库");

        int calls = provider.seen.size();
        svc.update("UPDATE ivc_number_range SET next_no = end_no + 1, status = 'EXHAUSTED' WHERE period_code = ?",
                period);
        svc.update("UPDATE ivc_regime_profile SET provider_held_at = UTC_TIMESTAMP(3)");
        svc.update("UPDATE ivc_store_setting SET range_alert_key = NULL");
        assertArrayEquals(new int[] {1, 0}, setup.watchRanges(now, Duration.ZERO), "账号暂停中：只提醒");
        assertEquals(calls, provider.seen.size(), "暂停中不打服务商");

        svc.update("UPDATE ivc_regime_profile SET provider_held_at = NULL");
        svc.update("UPDATE ivc_store_setting SET range_alert_key = NULL");
        provider.failCode = "exist";
        assertArrayEquals(new int[] {1, 0}, setup.watchRanges(now, Duration.ZERO), "领号失败转提醒");
        assertEquals(calls + 1, provider.seen.size());
        setup.watchRanges(now, Duration.ZERO);
        assertEquals(calls + 1, provider.seen.size(), "同期同级失败过就不再重复领号");
    }

    @Test
    void rangeWatchCountsEachStoreOnItsOwnAndSkipsStoresTheEntityNoLongerOwns() {
        setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人", "TEST", null, null, null,
                null, null, null, 60, null));
        setup.addRange(SCOPE, new NumberRangeReq("TW_EGUI", period, "AB", 101, 300, "S2"));
        // OTHER 只有开票设定、没有专用号段；GONE 已不归这个主体
        svc.update("INSERT INTO ivc_store_setting (tenant_no, entity_no, store_no, invoice_timing) VALUES"
                + " ('T1', 'E1', 'OTHER', 'ON_PAID'), ('T1', 'E1', 'GONE', 'MANUAL')");
        svc.update("INSERT INTO ivc_number_range (range_no, tenant_no, entity_no, store_no, regime_code, period_code,"
                + " track, start_no, end_no, next_no, status, allocation_owner) VALUES ('RG-GONE', 'T1', 'E1', 'GONE',"
                + " 'TW_EGUI', ?, 'AB', 401, 410, 411, 'EXHAUSTED', 'MANUAL')", period);
        var now = Instant.now();

        assertArrayEquals(new int[] {2, 0}, setup.watchRanges(now, Duration.ZERO),
                "S1 剩 50 < 60 提醒；S2 剩 200 不提醒；OTHER 一个号都没有；GONE 不查");
        assertEquals(period + ":LOW", alertKey("S1"));
        assertEquals(period + ":EMPTY", alertKey("OTHER"));
        assertEquals(null, alertKey("GONE"));
        assertEquals("ON_PAID", svc.queryForObject("SELECT invoice_timing FROM ivc_store_setting"
                + " WHERE store_no = 'OTHER'", String.class), "记告警键不动门店原有设定");
        assertEquals("MANUAL", svc.queryForObject("SELECT invoice_timing FROM ivc_store_setting"
                + " WHERE store_no = 'S1'", String.class), "S1 原来没有设定行：补一行手动开");
        assertEquals(null, svc.queryForObject("SELECT range_alert_key FROM ivc_regime_profile", String.class),
                "有门店时不再记在主体上");
        assertArrayEquals(new int[] {0, 0}, setup.watchRanges(now, Duration.ZERO), "各店同期同级只提醒一次");

        svc.update("UPDATE ivc_number_range SET next_no = end_no + 1, status = 'EXHAUSTED' WHERE store_no = 'S2'");
        assertArrayEquals(new int[] {1, 0}, setup.watchRanges(now, Duration.ZERO), "S2 用尽：只提醒 S2");
        assertEquals(period + ":EMPTY", alertKey("S2"));

        var end = TwPeriods.periodEnd(period);
        assertArrayEquals(new int[] {3, 0}, setup.watchRanges(end.minus(Duration.ofHours(1)), Duration.ofDays(5)),
                "期末前三家店都没有下期号段，各提醒一次");
        assertEquals(TwPeriods.periodOf(end), svc.queryForObject("SELECT next_range_alert_key FROM ivc_store_setting"
                + " WHERE store_no = 'S2'", String.class));
    }

    @Test
    void rangeWatchFallsBackToTheEntityWhileTheStoreAlertColumnsAreMissing() {
        setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人", "TEST", null, null, null,
                null, null, null, 60, null));
        svc.execute("ALTER TABLE ivc_store_setting DROP COLUMN range_alert_key, DROP COLUMN next_range_alert_key");
        try {
            assertArrayEquals(new int[] {1, 0}, setup.watchRanges(Instant.now(), Duration.ZERO), "DDL 未执行：按主体提醒");
            assertEquals(period + ":LOW", svc.queryForObject("SELECT range_alert_key FROM ivc_regime_profile",
                    String.class));
        } finally {
            svc.execute("ALTER TABLE ivc_store_setting ADD COLUMN range_alert_key varchar(64) DEFAULT NULL,"
                    + " ADD COLUMN next_range_alert_key varchar(64) DEFAULT NULL");
        }
    }

    private String alertKey(String store) {
        var keys = svc.queryForList("SELECT range_alert_key FROM ivc_store_setting WHERE store_no = ?", String.class,
                store);
        return keys.isEmpty() ? null : keys.get(0);
    }

    @Test
    void ac40SyncUploadSendsOnlyThisInvoiceInOrderAndOnce() {
        sources.paid("SO1", 1_000);
        sources.paid("SO2", 2_000);
        var r1 = issue("SO1");
        issue("SO2");

        assertEquals(1, transmissions.transmitNow(SCOPE, r1.invoiceNo()), "只送这张票的开立");
        assertEquals(1, transmissions.backlog(SCOPE).pending(), "别的票不受影响，留给定时任务");
        assertEquals(0, transmissions.transmitNow(SCOPE, r1.invoiceNo()), "已送达的不再送");

        invoices.voidInvoice(SCOPE, r1.invoiceNo(), "開錯");
        assertEquals(1, transmissions.transmitNow(SCOPE, r1.invoiceNo()), "作废当场送出");
        assertEquals(0, svc.queryForObject("SELECT COUNT(*) FROM ivc_transmission WHERE ref_no=? AND status<>'SENT'",
                Integer.class, r1.invoiceNo()));

        assertEquals(1, transmissions.transmitDue(10).done(), "定时任务只剩另一张");
    }

    @Test
    void ac37DeadlinesWarnOnceEscalateOnceAndBacklogIsPerStore() {
        sources.paid("SO1", 1_000);
        var r = issue("SO1");
        assertEquals(48, hoursToDeadline(r.invoiceNo()), "B2C 48 小时");
        assertTrue(invoices.get(SCOPE, r.invoiceNo()).uploadDeadlineAt() != null);
        assertArrayEquals(new int[] {0, 0}, transmissions.checkDeadlines(100));

        svc.update("UPDATE ivc_transmission SET report_warn_at = UTC_TIMESTAMP(3) - INTERVAL 1 MINUTE");
        assertArrayEquals(new int[] {1, 0}, transmissions.checkDeadlines(100));
        assertArrayEquals(new int[] {0, 0}, transmissions.checkDeadlines(100), "同一级只报一次");
        var soon = transmissions.backlog(SCOPE);
        assertEquals(1, soon.pending());
        assertEquals(1, soon.dueSoon());

        svc.update("UPDATE ivc_transmission SET report_deadline_at = UTC_TIMESTAMP(3) - INTERVAL 1 MINUTE");
        assertArrayEquals(new int[] {0, 1}, transmissions.checkDeadlines(100));
        assertArrayEquals(new int[] {0, 0}, transmissions.checkDeadlines(100));
        var late = transmissions.backlog(SCOPE);
        assertEquals(1, late.overdue());
        assertEquals(0, late.dueSoon());
        assertTrue(late.oldestDeadlineAt() != null);
        assertEquals(0, transmissions.backlog(new Scope("T1", "E1", "S2", "U1")).pending(), "积压按门店");

        assertEquals(1, transmissions.transmitDue(10).done());
        var clear = transmissions.backlog(SCOPE);
        assertEquals(0, clear.pending() + clear.overdue() + clear.dueSoon(), "送达后退出积压");
    }

    @Test
    void ac37BusinessBuyersGetSevenDaysAndJumpingStraightToOverdueReportsOnlyOnce() {
        sources.paid("SO1", 1_000);
        var b2b = invoices.issue(SCOPE, "SUB_ORDER", "SO1", new Buyer("12345675", "示例買方", null, null, null));
        assertEquals(168, hoursToDeadline(b2b.invoiceNo()), "B2B 7 日");
        svc.update("UPDATE ivc_transmission SET report_warn_at = UTC_TIMESTAMP(3) - INTERVAL 2 DAY,"
                + " report_deadline_at = UTC_TIMESTAMP(3) - INTERVAL 1 DAY");
        assertArrayEquals(new int[] {0, 1}, transmissions.checkDeadlines(100), "直接跨过两级只报逾期");
    }

    private long hoursToDeadline(String invoiceNo) {
        // 新库的 created_at 只到秒（会四舍五入），按秒差取整到小时
        return svc.queryForObject("SELECT ROUND(TIMESTAMPDIFF(SECOND, created_at, report_deadline_at) / 3600) FROM ivc_transmission"
                + " WHERE ref_no=?", Long.class, invoiceNo);
    }

    @Test
    void ac36AllowanceVoidReleasesTheAmountStopsPrintingAndQueuesG0501() {
        sources.paid("SO1", 105_000);
        var r = issue("SO1");
        var withAllowance = invoices.allowance(SCOPE, r.invoiceNo(), 30_000, "退一杯");
        String allowanceNo = withAllowance.allowances().getFirst().allowanceNo();
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> invoices.voidInvoice(SCOPE, r.invoiceNo(), "x"));

        var after = invoices.voidAllowance(SCOPE, r.invoiceNo(), allowanceNo, "開錯");
        assertEquals(0, after.allowedMinor(), "累计折让回退");
        assertEquals("VOIDED", after.allowances().getFirst().status());
        assertEquals("開錯", after.allowances().getFirst().voidReason());
        String payload = svc.queryForObject("SELECT payload FROM ivc_transmission WHERE message_type='ALLOWANCE_VOID'"
                + " AND ref_no=?", String.class, allowanceNo);
        var g0501 = JsonMapper.builder().build().readTree(payload);
        assertEquals("G0501", g0501.path("mig").asText());
        assertEquals(r.fiscalNumber() + "01", g0501.path("CancelAllowanceNumber").asText());
        assertEquals("開錯", g0501.path("CancelReason").asText());

        var inv = invoiceRows.selectOne(new QueryWrapper<IvcInvoice>().eq("invoice_no", r.invoiceNo()));
        var a = allowanceRows.selectOne(new QueryWrapper<ai.neargo.shop.invoice.entity.IvcAllowance>()
                .eq("allowance_no", allowanceNo));
        assertEquals(GuardDecision.CANCEL_UNSUBMITTED_EXECUTION,
                printSource.executionGuard(InvoicePrintSourceFactsPortImpl.ref(inv, a)).decision(), "作废的折让单不再出纸");

        assertCode(ErrorCode.INVOICE_STATE_INVALID,
                () -> invoices.voidAllowance(SCOPE, r.invoiceNo(), allowanceNo, "again"));
        assertEquals("VOIDED", invoices.voidInvoice(SCOPE, r.invoiceNo(), "整张作废").status(),
                "折让都作废后发票本身可以作废");
    }

    @Test
    void ac36PreviousPeriodAllowanceCannotBeVoided() {
        sources.paid("SO1", 105_000);
        var r = issue("SO1");
        String allowanceNo = invoices.allowance(SCOPE, r.invoiceNo(), 30_000, "退一杯").allowances().getFirst()
                .allowanceNo();
        svc.update("UPDATE ivc_allowance SET created_at = DATE_SUB(created_at, INTERVAL 70 DAY)");
        assertCode(ErrorCode.INVOICE_VOID_PERIOD_CLOSED,
                () -> invoices.voidAllowance(SCOPE, r.invoiceNo(), allowanceNo, "x"));
        assertCode(ErrorCode.INVOICE_NOT_FOUND, () -> invoices.voidAllowance(SCOPE, r.invoiceNo(), "NOPE", "x"));
    }

    @Test
    void ac35AccountProblemHoldsTheEntityUntilVerified() {
        useProvider();
        sources.paid("SO1", 1_000);
        sources.paid("SO2", 1_000);
        var first = issue("SO1");
        issue("SO2");
        provider.sendCode = "invalid";
        assertEquals(0, transmissions.transmitDue(10).done());
        assertEquals(1, provider.sends.get(), "第一张认证失败后，同主体的第二张不再打到服务商");
        assertEquals(2, countStatus("HELD"));
        assertEquals("prov invalid", svc.queryForObject(
                "SELECT provider_hold_reason FROM ivc_regime_profile WHERE entity_no='E1'", String.class));
        assertEquals("HELD", invoices.get(SCOPE, first.invoiceNo()).uploadStatus());

        sources.paid("SO3", 1_000);
        issue("SO3");
        assertEquals(0, transmissions.transmitDue(10).done());
        assertEquals(1, provider.sends.get(), "暂停期间新开的票也直接转 HELD");
        assertEquals(3, countStatus("HELD"));
        assertTrue(setup.profile(SCOPE).orElseThrow().providerHoldReason() != null, "B 端能看到暂停原因");

        provider.sendCode = null;
        setup.verifyProvider(SCOPE);
        assertEquals(null, setup.profile(SCOPE).orElseThrow().providerHoldReason(), "核验通过即解除暂停");
        assertEquals(3, transmissions.transmitDue(10).done(), "积压的 3 张一次补发");
    }

    @Test
    void ac35RejectedUploadWaitsForManualRetryAndSystemErrorsBackOff() {
        useProvider();
        sources.paid("SO1", 1_000);
        var r = issue("SO1");
        provider.sendCode = "M1";
        transmissions.transmitDue(10);
        assertEquals("REVIEW", invoices.get(SCOPE, r.invoiceNo()).uploadStatus());
        transmissions.transmitDue(10);
        assertEquals(1, provider.sends.get(), "被拒的报文不自动重发");

        provider.sendCode = null;
        assertCode(ErrorCode.INVOICE_NOT_FOUND,
                () -> transmissions.retry(new Scope("T1", "E1", "S2", "U1"), r.invoiceNo()));   // 不是本店的票
        assertEquals(1, transmissions.retry(SCOPE, r.invoiceNo()));
        assertEquals(1, transmissions.transmitDue(10).done());
        assertEquals("SENT", invoices.get(SCOPE, r.invoiceNo()).uploadStatus());
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> transmissions.retry(SCOPE, r.invoiceNo()));

        sources.paid("SO2", 1_000);
        var r2 = issue("SO2");
        provider.sendCode = "error";
        transmissions.transmitDue(10);
        var row = svc.queryForMap("SELECT status, next_attempt_at > UTC_TIMESTAMP(3) AS later FROM ivc_transmission"
                + " WHERE ref_no=?", r2.invoiceNo());
        assertEquals("FAILED", row.get("status"), "服务商系统错误仍按退避重试");
        assertEquals(1L, ((Number) row.get("later")).longValue());
        assertEquals(null, setup.profile(SCOPE).orElseThrow().providerHoldReason(), "可重试错误不暂停主体");
    }

    /** P2-AC1/AC2：字轨查询（配号方式 + 已下载字轨）、上传下期字轨与区间校验。 */
    @Test
    void p2ProviderTracksQueryAndUploadValidateBeforeCallingTheProvider() {
        useProvider();
        var tracks = setup.providerTracks(SCOPE, null);
        assertEquals(period, tracks.periodCode(), "不传期别取当期");
        assertEquals("MANUAL", tracks.allocationMode());
        assertEquals(List.of(new ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderTrackVO("07", "AB", 0, 99)), tracks.tracks());

        String next = TwPeriods.periodOf(TwPeriods.periodEnd(period));
        var ok = setup.uploadProviderTracks(SCOPE, trackReq(next, 10_000_050, 10_050_099));
        assertEquals(1001, ok.books(), "10000050–10050099 共 50050 号");
        var sent = provider.uploads.getFirst();
        assertEquals(next, sent.periodCode());
        assertEquals("12345675", sent.sellerTaxId(), "分配统编 = 卖方统编");
        assertEquals(10_000_050, sent.ranges().getFirst().startNo());

        provider.uploads.clear();
        assertCode(ErrorCode.INVOICE_RANGE_INVALID, () -> setup.uploadProviderTracks(SCOPE, trackReq(period, 0, 49)));
        assertCode(ErrorCode.INVOICE_RANGE_INVALID, () -> setup.uploadProviderTracks(SCOPE, trackReq(next, 1, 50)));
        assertCode(ErrorCode.INVOICE_RANGE_INVALID, () -> setup.uploadProviderTracks(SCOPE, trackReq(next, 0, 48)));
        assertCode(ErrorCode.INVOICE_RANGE_INVALID,
                () -> setup.uploadProviderTracks(SCOPE, trackReq(next, 0, 50 * 10_000 - 1)));   // 超过 9999 本
        assertTrue(provider.uploads.isEmpty(), "不合规不打服务商");

        provider.trackFailCode = "失敗：字軌區間不存在";
        var e = assertThrows(BizException.class, () -> setup.uploadProviderTracks(SCOPE, trackReq(next, 0, 49)));
        assertEquals(ErrorCode.INVOICE_PROVIDER_REJECTED, e.errorCode());
        assertEquals(List.of("失敗：字軌區間不存在"), List.of(e.args()));
    }

    /** P2-AC3：上一期未用号码按字轨合并上报一次；失败记原因，下轮重试。 */
    @Test
    void p2BlankRangesAreReportedOncePerRangeAndRetriedOnFailure() {
        useProvider();
        svc.update("UPDATE ivc_number_range SET next_no=21");      // AB 1–50 用掉 1–20
        var after = TwPeriods.periodEnd(period).plus(Duration.ofHours(1));   // 下一期开始后：上一期 = period

        provider.trackFailCode = "S030";
        assertEquals(0, setup.reportBlankRanges(after));
        assertEquals("S030", svc.queryForObject("SELECT blank_report_error FROM ivc_number_range", String.class),
                "失败记原因");
        assertEquals(null, svc.queryForObject("SELECT blank_reported_at FROM ivc_number_range", Object.class));

        provider.trackFailCode = null;
        assertEquals(1, setup.reportBlankRanges(after));
        var report = provider.blanks.getFirst();
        assertEquals(period, report.periodCode());
        assertEquals("AB", report.track());
        assertEquals("07", report.invoiceType());
        assertEquals("12345675", report.sellerTaxId());
        assertEquals(List.of(new ai.neargo.shop.invoice.gateway.TrackCapability.TrackRange("07", "AB", 21, 50)),
                report.ranges(), "只报未用的 21–50");
        assertEquals(null, svc.queryForObject("SELECT blank_report_error FROM ivc_number_range", String.class));

        assertEquals(0, setup.reportBlankRanges(after), "同一段不重复上报");
        assertEquals(0, setup.reportBlankRanges(Instant.now()), "当期还没结束：上一期没有号段");
        assertEquals(1, provider.blanks.size());
    }

    /** P2-AC4/AC5：供应商没有字轨能力时接口拒绝、巡检跳过；可选列表带 trackManageable。 */
    @Test
    void p2ProvidersWithoutTrackCapabilityAreRejectedAndSkipped() {
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> setup.providerTracks(SCOPE, null));
        assertEquals(0, setup.reportBlankRanges(TwPeriods.periodEnd(period).plus(Duration.ofHours(1))));
        var options = setup.providerOptions("TW_EGUI").options();
        assertTrue(options.stream().anyMatch(o -> o.code().equals("PROV") && o.trackManageable()));
        assertTrue(options.stream().anyMatch(o -> o.code().equals("TEST") && !o.trackManageable()));
    }

    private static ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderTrackUploadReq trackReq(String periodCode, int start,
            int end) {
        return new ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderTrackUploadReq(periodCode, "07", "AB",
                List.of(new ai.neargo.shop.invoice.dto.InvoiceDtos.TrackSpanReq(start, end)));
    }

    // ---- 注销与同号重开（TDD-发票-注销与同号重开） ----

    static final Duration TEN_MIN = Duration.ofMinutes(10), DAY = Duration.ofHours(24), FIVE_DAYS = Duration.ofDays(5);

    /** 传不成、查不到注销进度、取不到回执都报失败；服务商还在处理的不算 */
    @Test
    void transmissionJobReportsWhatItCouldNotDeliverOrQuery() {
        var job = new ai.neargo.shop.invoice.job.InvoiceTransmissionJob(transmissions,
                mock(ai.neargo.shop.job.JobSupport.class));
        org.springframework.test.util.ReflectionTestUtils.setField(job, "limit", 10);
        org.springframework.test.util.ReflectionTestUtils.setField(job, "receiptLookbackHours", 72);
        org.springframework.test.util.ReflectionTestUtils.setField(job, "revokePendingAlertHours", 24);
        useProvider();
        var first = issuedAndSent("SO1");
        var second = issuedAndSent("SO2");
        invoices.revoke(SCOPE, first, "x");
        invoices.revoke(SCOPE, second, "x");
        provider.sendCode = "error";
        assertJob(job, ai.neargo.job.api.JobStatus.FAILED, "2 条没传成");

        provider.sendCode = null;
        svc.update("UPDATE ivc_transmission SET next_attempt_at=UTC_TIMESTAMP(3) - INTERVAL 1 SECOND WHERE status='FAILED'");
        assertJob(job, ai.neargo.job.api.JobStatus.SUCCESS, "sent=2");

        // 查第一张时出错：第二张照查、照样注销完成，回执照取
        backdateRevoking();
        provider.revokeFails = new IllegalStateException("down");
        provider.revokeStates.add(RevokeStatusCapability.RevokeState.DONE);
        gateway.pollFails = true;
        assertJob(job, ai.neargo.job.api.JobStatus.FAILED, "1 张注销没查成，1 个通道的回执没取到");
        assertEquals(1, svc.queryForObject("SELECT COUNT(*) FROM ivc_invoice WHERE status='REVOKED'", Integer.class));

        gateway.pollFails = false;
        backdateRevoking();
        assertJob(job, ai.neargo.job.api.JobStatus.SUCCESS, "revoked=0");
    }

    private void assertJob(ai.neargo.shop.invoice.job.InvoiceTransmissionJob job, ai.neargo.job.api.JobStatus status,
            String detail) {
        var result = job.run(null);
        assertEquals(status, result.status(), result.detail());
        assertTrue(result.detail().contains(detail), result.detail());
    }

    private void backdateRevoking() {
        svc.update("UPDATE ivc_invoice SET updated_at = DATE_SUB(updated_at, INTERVAL 1 HOUR) WHERE status='REVOKING'");
    }

    /** 每次查进度前把注销中的发票 updated_at 拨回，模拟「距上次检查已超过间隔」。 */
    private int[] checkRevocationsNow() {
        backdateRevoking();
        // 本夹具只验证注销状态。期末提醒由下方固定期末时间的用例独立验证。
        return transmissions.checkRevocations(Instant.now(), TEN_MIN, DAY, Duration.ZERO);
    }

    private String issuedAndSent(String sourceNo) {
        sources.paid(sourceNo, 1_000);
        var no = issue(sourceNo).invoiceNo();
        transmissions.transmitDue(10);
        return no;
    }

    /** AC1 / AC2 / AC5：前置校验、注销中冻结作废折让打印、REVOKE 任务入队。 */
    @Test
    void revokeChecksPreconditionsFreezesTheInvoiceAndQueuesF0701() {
        useProvider();
        sources.paid("SO1", 1_000);
        var no = issue("SO1").invoiceNo();
        assertFalse(invoices.get(SCOPE, no).revocable(), "开立还没送达");
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> invoices.revoke(SCOPE, no, "買方填錯"));
        transmissions.transmitDue(10);
        assertTrue(invoices.get(SCOPE, no).revocable());

        var v = invoices.revoke(SCOPE, no, "買方填錯");
        assertEquals("REVOKING", v.status());
        assertEquals("買方填錯", v.revocation().reason());
        assertFalse(v.revocable());
        var payload = svc.queryForObject("SELECT payload FROM ivc_transmission WHERE message_type='REVOKE' AND ref_no=?",
                String.class, no);
        assertTrue(payload.contains("F0701") && payload.contains("買方填錯"), payload);   // JSON 列会重排空白

        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> invoices.revoke(SCOPE, no, "again"));
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> invoices.voidInvoice(SCOPE, no, "x"));
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> invoices.allowance(SCOPE, no, 100, "x"));
        assertTrue(invoices.printFacts(SCOPE, no).isEmpty(), "注销中不出证明联与明细");

        var withAllowance = issuedAndSent("SO2");
        invoices.allowance(SCOPE, withAllowance, 100, "退一份");
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> invoices.revoke(SCOPE, withAllowance, "x"));
    }

    /** AC2：开票时的供应商不支持注销（TEST 桩）时拒绝。 */
    @Test
    void revokeIsRejectedWhenTheFrozenGatewayCannotRevoke() {
        sources.paid("SO1", 1_000);
        var no = issue("SO1").invoiceNo();
        transmissions.transmitDue(10);
        assertFalse(invoices.get(SCOPE, no).revocable());
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> invoices.revoke(SCOPE, no, "x"));
    }

    /** AC3 / AC4：进度 PENDING → DONE 释放号码；同号重开生成新票并互相关联；不能重开两次；不取新号。 */
    @Test
    void revokedInvoiceIsReissuedUnderTheSameNumber() {
        useProvider();
        var no = issuedAndSent("SO1");
        var fiscal = invoices.get(SCOPE, no).fiscalNumber();
        int nextBefore = svc.queryForObject("SELECT next_no FROM ivc_number_range", Integer.class);
        invoices.revoke(SCOPE, no, "買方填錯");
        assertArrayEquals(new int[] {0, 0, 0, 0}, checkRevocationsNow(), "注销报文还没送达：不查");
        transmissions.transmitDue(10);

        assertArrayEquals(new int[] {0, 0, 0, 0}, checkRevocationsNow(), "PENDING：不动");
        provider.revokeStates.add(RevokeStatusCapability.RevokeState.DONE);
        assertArrayEquals(new int[] {1, 0, 0, 0}, checkRevocationsNow());
        assertEquals(fiscal + "@" + TwPeriods.local(Instant.now()).toLocalDate(), provider.revokeChecks.getLast());
        assertEquals("REVOKED", invoices.get(SCOPE, no).status());
        assertEquals(null, svc.queryForObject("SELECT active_fiscal_key FROM ivc_invoice WHERE invoice_no=?", String.class, no));

        var fresh = invoices.reissue(SCOPE, no, new Buyer("53212539", "示例買方股份有限公司", null, null, null));
        assertEquals(fiscal, fresh.fiscalNumber(), "同号重开");
        assertNotEquals(no, fresh.invoiceNo());
        assertEquals("ISSUED", fresh.status());
        assertEquals("B2B", fresh.buyerType());
        assertEquals(no, fresh.revocation().revisedFromInvoiceNo());
        assertEquals(fresh.invoiceNo(), invoices.get(SCOPE, no).revocation().revisedToInvoiceNo());
        assertEquals(1, svc.queryForObject("SELECT COUNT(*) FROM ivc_transmission WHERE message_type='ISSUE' AND ref_no=?",
                Integer.class, fresh.invoiceNo()));
        assertEquals(2, svc.queryForObject("SELECT COUNT(*) FROM ivc_invoice WHERE fiscal_number=?", Integer.class, fiscal));
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> invoices.reissue(SCOPE, no, null));
        assertEquals(nextBefore, svc.queryForObject("SELECT next_no FROM ivc_number_range", Integer.class),
                "重开不取新号");
    }

    /** AC3：服务商注销失败回到已开立并可再次注销（复用同一条 REVOKE 任务）；上传被拒同样回到已开立。 */
    @Test
    void failedRevocationReturnsToIssuedAndCanBeRevokedAgain() {
        useProvider();
        var no = issuedAndSent("SO1");
        invoices.revoke(SCOPE, no, "第一次");
        transmissions.transmitDue(10);
        provider.revokeStates.add(RevokeStatusCapability.RevokeState.FAILED);
        assertArrayEquals(new int[] {0, 1, 0, 0}, checkRevocationsNow());
        var back = invoices.get(SCOPE, no);
        assertEquals("ISSUED", back.status());
        assertEquals("provider revoke failed", back.revocation().revokeError());
        assertTrue(back.revocable());

        invoices.revoke(SCOPE, no, "第二次");
        assertEquals(1, svc.queryForObject("SELECT COUNT(*) FROM ivc_transmission WHERE message_type='REVOKE'", Integer.class));
        assertEquals("PENDING", svc.queryForObject("SELECT status FROM ivc_transmission WHERE message_type='REVOKE'", String.class));
        provider.sendCode = "S040";
        transmissions.transmitDue(10);
        var rejected = invoices.get(SCOPE, no);
        assertEquals("ISSUED", rejected.status(), "注销上传被拒：回到已开立");
        assertTrue(rejected.revocation().revokeError().contains("S040"), rejected.revocation().revokeError());
    }

    /** AC7：注销中超时、期末未重开各提醒一次；期末已注销未重开的号码进空白上报；AC4：跨期不能重开。 */
    @Test
    void revocationAlertsCrossPeriodReissueAndBlankReport() {
        useProvider();
        var no = issuedAndSent("SO1");
        var fiscal = invoices.get(SCOPE, no).fiscalNumber();
        invoices.revoke(SCOPE, no, "x");
        transmissions.transmitDue(10);
        var end = TwPeriods.periodEnd(period);
        var requested = end.minus(Duration.ofDays(14));
        var requestedUtc = LocalDateTime.ofInstant(requested, ZoneOffset.UTC);
        // updated_at 同时是轮询时钟。显式固定它，避免夹具修改触发数据库的 ON UPDATE 时间。
        svc.update("UPDATE ivc_invoice SET revoke_requested_at=?, updated_at=? WHERE invoice_no=?", requestedUtc, requestedUtc, no);
        var overdue = requested.plus(DAY).plusSeconds(1);
        assertArrayEquals(new int[] {0, 0, 1, 0}, transmissions.checkRevocations(overdue, TEN_MIN, DAY, FIVE_DAYS),
                "注销中超过 24 小时");
        assertArrayEquals(new int[] {0, 0, 0, 0}, transmissions.checkRevocations(overdue.plus(TEN_MIN), TEN_MIN, DAY, FIVE_DAYS),
                "只提醒一次");

        provider.revokeStates.add(RevokeStatusCapability.RevokeState.DONE);
        assertArrayEquals(new int[] {1, 0, 0, 0}, transmissions.checkRevocations(overdue.plus(TEN_MIN.multipliedBy(2)), TEN_MIN,
                DAY, FIVE_DAYS));
        assertArrayEquals(new int[] {0, 0, 1, 0}, transmissions.checkRevocations(end.minus(Duration.ofDays(1)), TEN_MIN, DAY,
                FIVE_DAYS), "期末前未重开提醒");
        assertArrayEquals(new int[] {0, 0, 0, 0}, transmissions.checkRevocations(end.minus(Duration.ofHours(1)), TEN_MIN, DAY,
                FIVE_DAYS));

        assertEquals(1, setup.reportBlankRanges(end.plus(Duration.ofHours(1))));
        var spans = provider.blanks.getFirst().ranges();
        int n = Integer.parseInt(fiscal.substring(2));
        assertTrue(spans.contains(new ai.neargo.shop.invoice.gateway.TrackCapability.TrackRange("07", "AB", n, n)),
                "已注销未重开的号码作空白上报：" + spans);
        assertEquals(0, setup.reportBlankRanges(end.plus(Duration.ofHours(1))), "只报一次");

        svc.update("UPDATE ivc_invoice SET period_code='11002' WHERE invoice_no=?", no);
        assertCode(ErrorCode.INVOICE_VOID_PERIOD_CLOSED, () -> invoices.reissue(SCOPE, no, null));
    }

    // ---- 供应商能力定义完善（TDD-发票-供应商能力定义完善） ----

    /** D2：预检不通过时整笔回滚 —— 不落发票、不占号、不入上传任务。 */
    @Test
    void capPreflightRejectionRollsBackWithoutUsingANumber() {
        useProvider();
        sources.paid("SO1", 1_000);
        provider.preflightReason = "zero-rated invoices are not supported";
        var e = assertThrows(BizException.class, () -> issue("SO1"));
        assertEquals(ErrorCode.INVOICE_PROVIDER_UNSUPPORTED, e.errorCode());
        assertEquals(List.of("PROV", "zero-rated invoices are not supported"), List.of(e.args()));
        assertEquals(0, svc.queryForObject("SELECT COUNT(*) FROM ivc_invoice", Integer.class));
        assertEquals(0, svc.queryForObject("SELECT COUNT(*) FROM ivc_transmission", Integer.class));
        assertEquals(1, svc.queryForObject("SELECT next_no FROM ivc_number_range", Integer.class), "号码没占用");
        provider.preflightReason = null;
        assertEquals("AB00000001", issue("SO1").fiscalNumber(), "放行后同一号码照常开出");
    }

    /** D4：账号类失败暂停该主体（与上传同一机制），核验通过即解除；其它分类不暂停。 */
    @Test
    void capAccountFailuresHoldTheEntityOthersDoNot() {
        useProvider();
        provider.failCode = "busy";
        provider.failKind = ProviderException.Kind.UNAVAILABLE;
        assertCode(ErrorCode.INVOICE_PROVIDER_REJECTED, () -> setup.fetchProviderRange(SCOPE, null));
        assertEquals(null, setup.profile(SCOPE).orElseThrow().providerHoldReason(), "不可达不暂停");

        provider.failCode = "invalid";
        provider.failKind = ProviderException.Kind.ACCOUNT;
        assertCode(ErrorCode.INVOICE_PROVIDER_REJECTED, () -> setup.fetchProviderRange(SCOPE, null));
        assertEquals("invalid", setup.profile(SCOPE).orElseThrow().providerHoldReason(), "账号问题：暂停");

        provider.failCode = null;
        provider.failKind = null;
        setup.verifyProvider(SCOPE);
        assertEquals(null, setup.profile(SCOPE).orElseThrow().providerHoldReason(), "核验通过解除");
    }

    /** D6：期别窗口外直接拒绝、不打服务商；D5：领号回传的 QR 金钥只在声明 RANGE 时存。 */
    @Test
    void capRangeWindowAndRangeQrKeyFollowTheDeclaration() {
        useProvider();
        provider.declared = FakeProvider.DEFAULT_PROFILE.withRangeWindows(
                java.util.Set.of(ai.neargo.shop.invoice.gateway.RangeWindow.CURRENT,
                        ai.neargo.shop.invoice.gateway.RangeWindow.NEXT));
        var e = assertThrows(BizException.class, () -> setup.fetchProviderRange(SCOPE, "11002"));
        assertEquals(ErrorCode.INVOICE_PROVIDER_UNSUPPORTED, e.errorCode());
        assertTrue(provider.seen.isEmpty(), "窗口外不打服务商");

        svc.update("UPDATE ivc_regime_profile SET qr_key_ref=NULL");
        provider.rangeQrKey = KEY_HEX;
        setup.fetchProviderRange(SCOPE, period);
        assertFalse(setup.profile(SCOPE).orElseThrow().qrKeyConfigured(), "默认商家手填：领号回传的不当金钥");
        provider.declared = provider.declared.withQrKeySource(ai.neargo.shop.invoice.gateway.QrKeySource.RANGE);
        setup.fetchProviderRange(SCOPE, period);
        assertTrue(setup.profile(SCOPE).orElseThrow().qrKeyConfigured(), "声明 RANGE：存进 secret");
    }

    /** D3：代号由卖方统编带出（不必填、填了别的值拒绝）；有格式要求的校验格式。 */
    @Test
    void capCredentialDeclarationDerivesAndValidatesTheAccountCode() {
        provider.declared = FakeProvider.DEFAULT_PROFILE.withCredentials(List.of(
                new ai.neargo.shop.invoice.gateway.CredentialField(
                        ai.neargo.shop.invoice.gateway.CredentialField.Slot.ACCOUNT_CODE, "sellerId", false, null,
                        ai.neargo.shop.invoice.gateway.CredentialField.Derived.SELLER_TAX_ID)));
        var saved = setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人", "PROV", null, null,
                null, null, "pos", "possn", null, null));
        assertEquals("12345675", saved.providerAccountCode(), "不填也由统编带出");
        assertCode(ErrorCode.INVOICE_PROVIDER_ACCOUNT_INVALID, () -> setup.saveProfile(SCOPE, new RegimeProfileReq(
                "TW_EGUI", "12345675", "示例營業人", "PROV", null, null, null, "99999999", null, null, null, null)));

        provider.declared = FakeProvider.DEFAULT_PROFILE.withCredentials(List.of(
                new ai.neargo.shop.invoice.gateway.CredentialField(
                        ai.neargo.shop.invoice.gateway.CredentialField.Slot.ACCOUNT_CODE, "officeId", false,
                        "[A-Z]+-\\d+", ai.neargo.shop.invoice.gateway.CredentialField.Derived.NONE)));
        assertEquals("OFFICE-1", setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人", "PROV",
                null, null, null, "OFFICE-1", null, null, null, null)).providerAccountCode());
        assertCode(ErrorCode.INVOICE_PROVIDER_ACCOUNT_INVALID, () -> setup.saveProfile(SCOPE, new RegimeProfileReq(
                "TW_EGUI", "12345675", "示例營業人", "PROV", null, null, null, "office", null, null, null, null)));
    }

    /** D1：可选供应商带能力集合与声明；布尔字段由能力推导。 */
    @Test
    void capProviderOptionsExposeCapabilitiesAndDeclarations() {
        var options = setup.providerOptions("TW_EGUI").options();
        var prov = options.stream().filter(o -> o.code().equals("PROV")).findFirst().orElseThrow();
        assertEquals(List.of("VERIFY_ACCOUNT", "ALLOCATE_RANGE", "QUERY_STATUS", "MANAGE_TRACKS", "REPORT_BLANK", "REVOKE"),
                prov.capabilities());
        assertTrue(prov.verifiable() && prov.rangeProvided() && prov.queryable() && prov.trackManageable());
        assertEquals(List.of("ACCOUNT_CODE", "KEY_ID", "SECRET"), prov.credentials().stream().map(c -> c.slot()).toList());
        assertEquals("MERCHANT", prov.qrKeySource());
        assertEquals(List.of("ANY"), prov.rangeWindows());
        var test = options.stream().filter(o -> o.code().equals("TEST")).findFirst().orElseThrow();
        assertEquals(List.of(), test.capabilities());
    }

    private void useProvider() {
        setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人", "PROV", null, null, null,
                "OFFICE-1", "pos-user", "pos-secret", null, null));
    }

    private int countStatus(String status) {
        return svc.queryForObject("SELECT COUNT(*) FROM ivc_transmission WHERE status=?", Integer.class, status);
    }

    @Test
    void ac28ProviderRejectionsSurfaceTheProviderCode() {
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> setup.verifyProvider(SCOPE));
        setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人", "PROV", null, null, null,
                "OFFICE-1", null, null, null, null));
        var noAccount = assertThrows(BizException.class, () -> setup.fetchProviderRange(SCOPE, null));
        assertEquals(ErrorCode.INVOICE_PROVIDER_REJECTED, noAccount.errorCode());
        setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人", "PROV", null, null, null,
                "OFFICE-1", "u", "p", null, null));
        provider.taxId = "87654321";
        assertCode(ErrorCode.INVOICE_PROVIDER_REJECTED, () -> setup.verifyProvider(SCOPE));
        provider.failCode = "invalid";
        var e = assertThrows(BizException.class, () -> setup.fetchProviderRange(SCOPE, null));
        assertEquals(ErrorCode.INVOICE_PROVIDER_REJECTED, e.errorCode());
        assertEquals(List.of("invalid"), List.of(e.args()));
    }

    @Test
    void ac12TransmissionSendsAndRetriesTheSamePayload() {
        sources.paid("SO1", 1_000);
        var r = issue("SO1");
        gateway.fail.set(true);
        assertEquals(0, transmissions.transmitDue(10).done());
        var failed = svc.queryForMap("SELECT status, attempts, next_attempt_at > UTC_TIMESTAMP(3) AS later,"
                + " last_error FROM ivc_transmission WHERE ref_no=?", r.invoiceNo());
        assertEquals("FAILED", failed.get("status"));
        assertEquals(1, ((Number) failed.get("attempts")).intValue());
        assertEquals(1L, ((Number) failed.get("later")).longValue());
        gateway.fail.set(false);
        svc.update("UPDATE ivc_transmission SET next_attempt_at=UTC_TIMESTAMP(3) - INTERVAL 1 SECOND");
        assertEquals(1, transmissions.transmitDue(10).done());
        assertEquals("SENT", invoices.get(SCOPE, r.invoiceNo()).uploadStatus());
        assertEquals(1, gateway.payloads.size(), "same payload, sent once successfully");
        assertTrue(gateway.payloads.getFirst().matches("(?s).*\"mig\":\\s*\"F0401\".*"), gateway.payloads.getFirst());
    }

    @Test
    void staleNetworkClaimIsAuditedAndItsLateResponseCannotReplaceNewerResult() throws Exception {
        sources.paid("STALE", 1_000);
        var invoice = issue("STALE");
        var firstNetworkCall = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        gateway.overrideSend = request -> {
            if (calls.incrementAndGet() != 1) return GatewayReceipt.accepted("G-NEW");
            firstNetworkCall.countDown();
            try {
                if (!release.await(5, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            return GatewayReceipt.rejected("late unredacted test response");
        };
        try (var pool = Executors.newSingleThreadExecutor()) {
            var first = pool.submit(() -> transmissions.transmitNow(SCOPE, invoice.invoiceNo()));
            try {
                assertTrue(firstNetworkCall.await(5, java.util.concurrent.TimeUnit.SECONDS));
                var committed = transmissionAudit.list(SCOPE, invoice.invoiceNo()).getFirst();
                assertEquals("STARTED", committed.outcome(), "journal must commit before network");
                assertEquals(1L, committed.attemptIndex());
                assertEquals(SCOPE.actorNo(), committed.actorNo());
                svc.update("UPDATE ivc_transmission SET updated_at=UTC_TIMESTAMP(3) - INTERVAL 11 MINUTE WHERE ref_no=?",
                        invoice.invoiceNo());
                assertEquals(1, transmissions.transmitDue(10).done());
            } finally {
                release.countDown();
            }
            assertEquals(0, first.get(5, java.util.concurrent.TimeUnit.SECONDS));
        }
        var attempts = transmissionAudit.list(SCOPE, invoice.invoiceNo());
        assertEquals(List.of(1L, 2L), attempts.stream().map(a -> a.attemptIndex()).toList());
        assertEquals(List.of("UNKNOWN", "ACCEPTED"), attempts.stream().map(a -> a.outcome()).toList());
        assertEquals("STALE_CLAIM", attempts.getFirst().safeCode());
        assertEquals(attempts.getFirst().payloadHash(), attempts.getLast().payloadHash());
        assertEquals("G-NEW", svc.queryForObject("SELECT gateway_ref FROM ivc_transmission WHERE ref_no=?",
                String.class, invoice.invoiceNo()));
        assertEquals(1, svc.queryForObject("SELECT attempts FROM ivc_transmission WHERE ref_no=?",
                Integer.class, invoice.invoiceNo()));
        assertCode(ErrorCode.INVOICE_NOT_FOUND, () -> transmissionAudit.list(
                new Scope(SCOPE.tenantNo(), SCOPE.entityNo(), "OTHER", SCOPE.actorNo()), invoice.invoiceNo()));
    }

    @Test
    void ac14NoRegimeMeansNoInvoice() {
        svc.update("UPDATE ivc_regime_profile SET status='SUSPENDED'");
        sources.paid("SO1", 1_000);
        assertCode(ErrorCode.INVOICE_REGIME_NOT_ENABLED, () -> issue("SO1"));
    }

    @Test
    void ac15ListByPeriodAndStatusInTheCurrentStore() {
        sources.paid("SO1", 1_000);
        sources.paid("SO2", 1_000);
        var a = issue("SO1");
        issue("SO2");
        invoices.voidInvoice(SCOPE, a.invoiceNo(), "x");
        assertEquals(2, invoices.list(SCOPE, new InvoiceQuery(period, null, 1, 20)).total());
        assertEquals(1, invoices.list(SCOPE, new InvoiceQuery(period, "VOIDED", 1, 20)).total());
        var other = new Scope("T1", "E1", "S2", "U1");
        assertEquals(0, invoices.list(other, new InvoiceQuery(null, null, 1, 20)).total());
        assertCode(ErrorCode.INVOICE_NOT_FOUND, () -> invoices.get(other, a.invoiceNo()));

        // TDD-发票B端接口补齐 AC1：按来源单号找回（收款逾时后），别的门店查不到
        var bySource = invoices.list(SCOPE, new InvoiceQuery(null, null, "SUB_ORDER", "SO2", 1, 20));
        assertEquals(1, bySource.total());
        assertEquals("SO2", bySource.records().getFirst().sourceNo());
        assertEquals(0, invoices.list(SCOPE, new InvoiceQuery(null, null, "STORE_ORDER", "SO2", 1, 20)).total());
        assertEquals(0, invoices.list(other, new InvoiceQuery(null, null, null, "SO2", 1, 20)).total());
    }

    /** TDD-发票B端接口补齐 AC2 / AC3：actions 随生命周期变化；说不能做的，调用得到同一错误码。 */
    @Test
    void actionsFollowTheInvoiceLifecycle() {
        sources.paid("SO1", 1_000);
        sources.paid("SO2", 1_000);
        var no = issue("SO1").invoiceNo();
        var fresh = invoices.get(SCOPE, no);
        assertEquals(List.of("VOID", "ALLOWANCE", "REVOKE", "REISSUE"),
                fresh.actions().stream().map(InvoiceDtos.InvoiceActionVO::action).toList());
        assertTrue(action(fresh, "VOID").allowed() && action(fresh, "ALLOWANCE").allowed());
        assertEquals("UPLOAD_NOT_SENT", action(fresh, "REVOKE").blockedBy());
        assertEquals(fresh.revocable(), action(fresh, "REVOKE").allowed());
        assertEquals(2, invoices.list(SCOPE, new InvoiceQuery(null, null, null, "SO1", 1, 20)).records().getFirst()
                .actions().stream().filter(InvoiceDtos.InvoiceActionVO::allowed).count(), "列表也带 actions");

        var partly = invoices.allowance(SCOPE, no, 400, "退一份");
        assertEquals("HAS_ALLOWANCE", action(partly, "VOID").blockedBy());
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> invoices.voidInvoice(SCOPE, no, "x"));
        var full = invoices.allowance(SCOPE, no, 600, "全退");
        assertEquals("FULLY_ALLOWED", action(full, "ALLOWANCE").blockedBy());
        assertCode(ErrorCode.INVOICE_ALLOWANCE_EXCEEDED, () -> invoices.allowance(SCOPE, no, 1, "再退"));

        var voided = invoices.voidInvoice(SCOPE, issue("SO2").invoiceNo(), "開錯");
        assertTrue(voided.actions().stream().noneMatch(InvoiceDtos.InvoiceActionVO::allowed));
        assertEquals("NOT_ISSUED", action(voided, "ALLOWANCE").blockedBy());
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> invoices.allowance(SCOPE, voided.invoiceNo(), 1, "x"));
        assertEquals("NOT_REVOKED", action(voided, "REISSUE").blockedBy());
        assertCode(ErrorCode.INVOICE_STATE_INVALID, () -> invoices.reissue(SCOPE, voided.invoiceNo(), null));
    }

    private static InvoiceDtos.InvoiceActionVO action(InvoiceVO v, String action) {
        return v.actions().stream().filter(a -> a.action().equals(action)).findFirst().orElseThrow();
    }

    /** TDD-发票B端接口补齐 AC4：厂商选项带名称；没有词条时回代号。 */
    /** TDD-发票中等项 AC5–AC7、AC9：回执退件转待人工并留 RECEIPT 记录；旧回执、对不上的不动；确认补记送达。 */
    @Test
    void receiptsMoveDeliveredUploadsAndKeepAnAttemptRecord() {
        sources.paid("SO1", 1_000);
        var r = issue("SO1");
        assertEquals(1, transmissions.transmitDue(10).done());
        String ref = svc.queryForObject("SELECT gateway_ref FROM ivc_transmission WHERE ref_no=?", String.class,
                r.invoiceNo());
        var past = java.time.Instant.now().minus(java.time.Duration.ofHours(1));
        var later = java.time.Instant.now().plusSeconds(5);
        var Rejected = ai.neargo.shop.invoice.gateway.ReceiptCapability.Receipt.Result.REJECTED;

        // 旧回执（早于任务送达）与对不上的回执号：不改任务
        gateway.receipts.add(new ai.neargo.shop.invoice.gateway.ReceiptCapability.Receipt(ref, Rejected, "old", past));
        gateway.receipts.add(new ai.neargo.shop.invoice.gateway.ReceiptCapability.Receipt("G-404", Rejected, "x", later));
        assertArrayEquals(new int[] {0, 0, 1, 0}, transmissions.pollReceipts(past.minusSeconds(60)));
        assertEquals("SENT", invoices.get(SCOPE, r.invoiceNo()).uploadStatus());

        // 新的退件：转待人工、带原因、回到期限巡检
        gateway.receipts.clear();
        gateway.receipts.add(new ai.neargo.shop.invoice.gateway.ReceiptCapability.Receipt(ref, Rejected,
                "TURNKEY_ERR:F0401_X.xml", later));
        assertArrayEquals(new int[] {1, 0, 0, 0}, transmissions.pollReceipts(past));
        assertEquals("REVIEW", invoices.get(SCOPE, r.invoiceNo()).uploadStatus());
        var row = svc.queryForMap("SELECT last_error, deadline_level FROM ivc_transmission WHERE ref_no=?",
                r.invoiceNo());
        assertEquals("TURNKEY_ERR:F0401_X.xml", row.get("last_error"));
        assertEquals(0, ((Number) row.get("deadline_level")).intValue(), "回到期限巡检");
        assertTrue(transmissionAudit.list(SCOPE, r.invoiceNo()).stream()
                .anyMatch(a -> a.operation().equals("RECEIPT") && a.outcome().equals("REJECTED")));

        // 同一条再扫一遍：已是待人工，不重复处理
        assertArrayEquals(new int[] {0, 0, 0, 0}, transmissions.pollReceipts(past));

        // 对方事后确认收下：补记已送达
        assertArrayEquals(new int[] {0, 1, 0}, transmissions.applyReceipts("TEST", List.of(
                new ai.neargo.shop.invoice.gateway.ReceiptCapability.Receipt(ref,
                        ai.neargo.shop.invoice.gateway.ReceiptCapability.Receipt.Result.CONFIRMED, null,
                        java.time.Instant.now().plusSeconds(10)))));
        assertEquals("SENT", invoices.get(SCOPE, r.invoiceNo()).uploadStatus());
    }

    /** TDD-发票中等项 AC4：经能力接口的厂商调用在统一审计留痕，不带密钥。 */
    @Test
    void providerCallsAreTracedInTheAuditLog() {
        useProvider();
        audit.entries.clear();
        sources.paid("SO1", 1_000);
        var r = issue("SO1");
        transmissions.transmitDue(10);
        transmissions.checkWithProvider(SCOPE, r.invoiceNo());
        var calls = audit.entries.stream().filter(e -> e.action().equals("INVOICE_PROVIDER_CALL")).toList();
        assertTrue(calls.stream().anyMatch(e -> e.detail().startsWith("op=QueryCapability.queryStatus")
                && e.detail().contains("outcome=OK")), calls.toString());
        assertTrue(calls.stream().noneMatch(e -> e.detail().contains("secret")), calls.toString());
    }

    @Test
    void providerOptionsCarryName() {
        var options = setup.providerOptions("TW_EGUI").options();
        assertTrue(options.stream().allMatch(o -> o.name() != null && !o.name().isBlank()));
        assertEquals("PROV", options.stream().filter(o -> o.code().equals("PROV")).findFirst().orElseThrow().name());
    }

    /** TDD-发票B端接口补齐 AC5：同键重送回首次结果；同键不同内容冲突；不带键照旧报重叠。 */
    @Test
    void addRangeWithSameKeyReturnsTheFirstResult() {
        var req = new NumberRangeReq("TW_EGUI", period, "AC", 0, 49, "S1");
        var first = setup.addRange(SCOPE, req, "RANGE-K1");
        var again = setup.addRange(SCOPE, req, "RANGE-K1");
        assertEquals(first.rangeNo(), again.rangeNo());
        assertEquals(1, svc.queryForObject("SELECT COUNT(*) FROM ivc_number_range WHERE track='AC'", Integer.class));
        assertCode(ErrorCode.CONFLICT, () -> setup.addRange(SCOPE,
                new NumberRangeReq("TW_EGUI", period, "AC", 50, 99, "S1"), "RANGE-K1"));
        assertCode(ErrorCode.INVOICE_RANGE_INVALID, () -> setup.addRange(SCOPE, req));
    }

    @Test
    void autoIssueUsesTheRememberedBuyerOnlyWhenTheEntityTurnedItOn() {
        sources.paid("SO1", 1_000);
        assertTrue(invoices.issueIfAutomatic(SCOPE, "SUB_ORDER", "SO1").isEmpty(), "auto issue is off by default");
        assertCode(ErrorCode.INVOICE_BUYER_INVALID, () -> invoices.rememberBuyer(SCOPE, "SUB_ORDER", "SO1",
                new Buyer(null, null, "3J0002", "bad", null)));
        invoices.rememberBuyer(SCOPE, "SUB_ORDER", "SO1", new Buyer("22099131", "台積", null, null, null));
        invoices.rememberBuyer(SCOPE, "SUB_ORDER", "SO1", new Buyer(null, null, "3J0002", "/ABC+123", null));
        setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人", "TEST", null, null, true, null, null, null, null, null));
        var r = invoices.issueIfAutomatic(SCOPE, "SUB_ORDER", "SO1").orElseThrow();
        var vo = invoices.get(SCOPE, r.invoiceNo());
        assertEquals("/ABC+123", vo.carrierId(), "last remembered choice wins");
        assertEquals(null, vo.buyerTaxId(), "the earlier tax id was cleared, not kept");
        assertFalse(vo.printMark());
        assertEquals(r.invoiceNo(), invoices.issueIfAutomatic(SCOPE, "SUB_ORDER", "SO1").orElseThrow().invoiceNo());
        assertTrue(setup.profile(SCOPE).orElseThrow().autoIssue());
        assertTrue(setup.profile(SCOPE).orElseThrow().qrKeyConfigured(), "omitting the key keeps the stored one");
    }

    @Test
    void setupRejectsOverlappingRangesAndRoleSeedGotInvoicePermissions() {
        assertCode(ErrorCode.INVOICE_RANGE_INVALID,
                () -> setup.addRange(SCOPE, new NumberRangeReq("TW_EGUI", period, "AB", 40, 60, null)));
        setup.addRange(SCOPE, new NumberRangeReq("TW_EGUI", period, "AB", 51, 100, "S1"));
        assertEquals(2, setup.ranges(SCOPE, period).size());
        String manager = jdbc.queryForObject("SELECT perms FROM mch_role WHERE role_code='MANAGER'", String.class);
        String clerk = jdbc.queryForObject("SELECT perms FROM mch_role WHERE role_code='CLERK'", String.class);
        assertTrue(manager.contains("biz:invoice:setup") && manager.contains("biz:invoice:void"));
        assertTrue(clerk.contains("biz:invoice:issue") && !clerk.contains("biz:invoice:void"));
    }

    // ---------------------------------------------------------------- 载具优先（§8）

    private void memberCarrier(String type, boolean auto) {
        setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人", "TEST", null, type, auto, null, null, null, null, null));
    }

    @Test
    void ac20BuyerKeepsCarriersAndTheFirstOrChosenOneIsDefault() {
        var phone = buyers.saveCarrier("T1", "B1", new SaveCarrierReq("3J0002", "/ABC+123", "我的手機", null));
        assertTrue(phone.isDefault(), "the first carrier becomes default");
        var cert = buyers.saveCarrier("T1", "B1", new SaveCarrierReq("CQ0001", "AB12345678901234", null, true));
        assertTrue(cert.isDefault());
        assertEquals(List.of("CQ0001", "3J0002"), buyers.carriers("T1", "B1").stream().map(c -> c.carrierType()).toList());
        assertEquals(1, buyers.carriers("T1", "B1").stream().filter(c -> c.isDefault()).count());
        assertCode(ErrorCode.INVOICE_BUYER_INVALID,
                () -> buyers.saveCarrier("T1", "B1", new SaveCarrierReq("3J0002", "/abc1234", null, null)));
        assertTrue(buyers.carriers("T1", "B2").isEmpty(), "carriers belong to their buyer");
        assertCode(ErrorCode.INVOICE_NOT_FOUND, () -> buyers.deleteCarrier("T1", "B2", phone.carrierNo()));
        buyers.deleteCarrier("T1", "B1", phone.carrierNo());
        assertEquals(1, buyers.carriers("T1", "B1").size());
    }

    @Test
    void ac21MemberCarrierNumberIsTheLoggedInBuyerAndIssuesWithoutPaper() {
        memberCarrier("EJ0113", true);
        sources.paid("SUB1", 1_000, "B1");
        sources.orders.put("B1/ORD1", List.of(new BuyerSource("SUB_ORDER", "SUB1", "E1", "S1", false)));
        var saved = buyers.choose("T1", "B1", new InvoiceChoiceReq("ORD1", "MEMBER", null, "SOMEONE-ELSE", null, null, null));
        assertEquals("SAVED", saved.getFirst().outcome(), "unpaid: only remembered");
        var r = invoices.issueIfAutomatic(SCOPE, "SUB_ORDER", "SUB1").orElseThrow();
        var vo = invoices.getForBuyer("T1", "B1", r.invoiceNo());
        assertEquals("EJ0113", vo.carrierType());
        assertEquals("B1", vo.carrierId(), "server fills the member number; a client-sent id is ignored");
        assertFalse(vo.printMark());
        assertEquals("示例營業人", vo.sellerName());
        assertEquals(1, invoices.listForBuyer("T1", "B1", 1, 20).total());
        assertEquals(0, invoices.listForBuyer("T1", "B2", 1, 20).total());
        assertCode(ErrorCode.INVOICE_NOT_FOUND, () -> invoices.getForBuyer("T1", "B2", r.invoiceNo()));
    }

    @Test
    void ac22AutoIssueDefaultsToMemberCarrierWhenThereIsABuyerAndNoChoice() {
        memberCarrier("EJ0113", true);
        sources.paid("APP", 1_000, "B1");
        sources.paid("POS", 1_000);
        assertFalse(invoices.issueIfAutomatic(SCOPE, "SUB_ORDER", "APP").orElseThrow().printMark(),
                "app order with a buyer: member carrier, no paper");
        assertTrue(invoices.issueIfAutomatic(SCOPE, "SUB_ORDER", "POS").orElseThrow().printMark(),
                "walk-in without an account: ordinary consumer with a proof");
        memberCarrier(null, true);
        sources.paid("APP2", 1_000, "B1");
        assertTrue(invoices.issueIfAutomatic(SCOPE, "SUB_ORDER", "APP2").orElseThrow().printMark(),
                "no member carrier type: falls back to consumer");
    }

    @Test
    void ac23ChoosingOnAPaidOrderIssuesNowAndEachShopAnswersForItself() {
        memberCarrier(null, true);
        sources.paid("SUB1", 1_000, "B1");
        sources.paid("SUB2", 1_000, "B1");
        sources.orders.put("B1/ORD1", List.of(new BuyerSource("SUB_ORDER", "SUB1", "E1", "S1", true),
                new BuyerSource("SUB_ORDER", "SUB2", "E9", "S9", true)));
        var first = buyers.choose("T1", "B1", new InvoiceChoiceReq("ORD1", "CARRIER", "3J0002", "/ABC+123", null, null, null));
        assertEquals("ISSUED", first.get(0).outcome());
        assertTrue(first.get(0).fiscalNumber().startsWith("AB"));
        assertEquals("NOT_ENABLED", first.get(1).outcome(), "the other shop never enabled e-invoices");
        var again = buyers.choose("T1", "B1", new InvoiceChoiceReq("ORD1", "CONSUMER", null, null, null, null, null));
        assertEquals("ALREADY_ISSUED", again.get(0).outcome());
        var member = buyers.choose("T1", "B1", new InvoiceChoiceReq("ORD1", "MEMBER", null, null, null, null, null));
        assertEquals("ALREADY_ISSUED", member.get(0).outcome());
        sources.orders.put("B1/ORD2", List.of(new BuyerSource("SUB_ORDER", "SUB3", "E1", "S1", false)));
        assertEquals("MEMBER_CARRIER_UNAVAILABLE", buyers.choose("T1", "B1",
                new InvoiceChoiceReq("ORD2", "MEMBER", null, null, null, null, null)).getFirst().outcome());
        assertCode(ErrorCode.INVOICE_SOURCE_NOT_READY, () -> buyers.choose("T1", "B2",
                new InvoiceChoiceReq("ORD1", "CONSUMER", null, null, null, null, null)));
    }

    // ---------------------------------------------------------------- 打印（§9）

    @Test
    void ac25EveryInvoiceHasAFrozenDetailSlipAndCarrierOnesSayWhereTheInvoiceWent() {
        sources.paid("SO1", 105_000);
        var paper = issue("SO1");
        var inv = row(paper.invoiceNo());
        var detail = printSource.snapshot(InvoicePrintSourceFactsPortImpl.detailRef(inv));
        assertEquals(Printability.READY, detail.printability());
        assertEquals("SO1", detail.subOrderNo(), "invoice prints hang on the source sub-order in the print centre");
        String json = detail.immutablePayload().canonicalJson();
        assertTrue(json.contains("\"unitPrice\":\"1049\""), json);
        assertTrue(json.contains("本明細非發票"), json);
        verify(events, times(2)).publish(any(BusinessPrintFactReady.class));

        clearInvocations(events);
        sources.paid("SO2", 1_000);
        var carrier = invoices.issue(SCOPE, "SUB_ORDER", "SO2", new Buyer(null, null, "3J0002", "/ABC+123", null));
        var carrierRow = row(carrier.invoiceNo());
        assertTrue(printSource.snapshot(InvoicePrintSourceFactsPortImpl.detailRef(carrierRow)).immutablePayload()
                .canonicalJson().contains("發票已存入手機條碼載具 /ABC+123"));
        verify(events, times(1)).publish(any(BusinessPrintFactReady.class));
        var refs = printSource.referencesByOrder(new PrintScope("T1", "E1", "S1"), "SO2");
        assertEquals(List.of("INVOICE_DETAIL"), refs.stream().map(r -> r.scene()).toList(),
                "no proof for a carrier invoice, only the detail slip");
    }

    @Test
    void ac26AllowanceProofIsFrozenPrintableAndVoidStopsTheInvoiceDocuments() {
        sources.paid("SO1", 105_000);
        var r = issue("SO1");
        clearInvocations(events);
        var after = invoices.allowance(SCOPE, r.invoiceNo(), 45_000, "退一碗牛肉麵");
        String allowanceNo = after.allowances().getFirst().allowanceNo();
        verify(events).publish(any(BusinessPrintFactReady.class));
        var ref = printSource.resolveReference(new PrintSourceReference("INVOICE_ALLOWANCE", allowanceNo, allowanceNo,
                "1", "INVOICE_ALLOWANCE"), new PrintScope("T1", "E1", "S1"));
        String json = printSource.snapshot(ref).immutablePayload().canonicalJson();
        assertTrue(json.contains("\"originalNumber\":\"" + r.fiscalNumber().substring(0, 2) + "-"), json);
        assertTrue(json.contains("\"total\":\"450\""), json);
        assertTrue(json.contains("買受人簽收"), json);
        assertEquals(List.of("INVOICE_PROOF", "INVOICE_DETAIL", "INVOICE_ALLOWANCE"),
                printSource.referencesByOrder(new PrintScope("T1", "E1", "S1"), r.invoiceNo()).stream()
                        .map(x -> x.scene()).toList());

        sources.paid("SO2", 1_000);
        var other = issue("SO2");
        invoices.voidInvoice(SCOPE, other.invoiceNo(), "開錯");
        var voided = row(other.invoiceNo());
        assertEquals(GuardDecision.CANCEL_UNSUBMITTED_EXECUTION,
                printSource.executionGuard(InvoicePrintSourceFactsPortImpl.detailRef(voided)).decision());
    }

    // ---------------------------------------------------------------- helpers

    private InvoiceReceipt issue(String sourceNo) {
        return invoices.issue(SCOPE, "SUB_ORDER", sourceNo, Buyer.consumer());
    }

    private IvcInvoice row(String invoiceNo) {
        return invoiceRows.selectOne(new QueryWrapper<IvcInvoice>().eq("invoice_no", invoiceNo));
    }

    private int count(String table) {
        return svc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private static InvoiceSourcePort.Line line(String name, long amount) {
        return line(name, amount, InvoiceSourcePort.Line.TAXABLE);
    }

    private static InvoiceSourcePort.Line line(String name, long amount, String taxType) {
        return new InvoiceSourcePort.Line(name, name, BigDecimal.ONE, null, amount, amount, taxType);
    }

    /**
     * 台湾发票 P1 S8（IV1）：拦截开关打开时，核定免用的主体开通（营业人设定、建账户、提交凭据、切换）与新开都被拒，
     * 付款后的自动开票返回空；作废、查询不拦。开关关闭（本套件其余用例的默认）时一律放行。
     */
    @Test
    void enforcedEligibilityRefusesExemptEntityOpeningAndIssuingButNotVoidOrQuery() {
        sources.paid("SO-ELIG", 1_000);
        sources.paid("SO-BEFORE", 1_000);
        var before = issue("SO-BEFORE");
        var port = mock(ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.class);
        var exempt = new ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.Eligibility(
                "EXEMPT_SMALL", "12345675", "示例營業人", false, "EXEMPT_SMALL");
        when(port.of("T1", "E1")).thenReturn(exempt);
        var beans = new org.springframework.beans.factory.support.StaticListableBeanFactory();
        beans.addBean("port", port);
        var enforcing = new InvoiceEligibilityGuard(
                beans.getBeanProvider(ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.class), true);
        var targets = List.<Object>of(org.springframework.test.util.AopTestUtils.getTargetObject(invoices),
                org.springframework.test.util.AopTestUtils.getTargetObject(setup),
                org.springframework.test.util.AopTestUtils.getTargetObject(invoiceChannels));
        var original = org.springframework.test.util.ReflectionTestUtils.getField(targets.getFirst(), "eligibility");
        targets.forEach(t -> org.springframework.test.util.ReflectionTestUtils.setField(t, "eligibility", enforcing));
        try {
            for (Runnable call : List.<Runnable>of(
                    () -> setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人", "TEST",
                            null, null, true, null, null, null, null, null)),
                    () -> invoiceChannels.createAccount(SCOPE, new CreateAccountCommand("TW_EGUI", "PROV", "OFFICE")),
                    () -> issue("SO-ELIG"))) {
                var e = assertThrows(ai.neargo.shop.common.BizDetailedException.class, call::run);
                assertEquals(ErrorCode.BAD_REQUEST, e.errorCode());
                assertEquals(java.util.Map.of("reason", "INVOICE_NOT_ELIGIBLE", "detail", "EXEMPT_SMALL"), e.details());
            }
            assertTrue(invoices.issueIfAutomatic(SCOPE, "SUB_ORDER", "SO-ELIG").isEmpty());
            assertEquals(before.invoiceNo(), invoices.get(SCOPE, before.invoiceNo()).invoiceNo(), "query is not gated");
            assertEquals("VOIDED", invoices.voidInvoice(SCOPE, before.invoiceNo(), "x").status(), "void is not gated");

            when(port.of("T1", "E1")).thenReturn(new ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.Eligibility(
                    "UNIFORM_INVOICE", "12345675", "示例營業人", true, null));
            assertTrue(issue("SO-ELIG").invoiceNo() != null, "uniform-invoice entity issues normally");
        } finally {
            targets.forEach(t -> org.springframework.test.util.ReflectionTestUtils.setField(t, "eligibility", original));
        }
    }

    /**
     * 台湾发票 P1 S13：新号段必须属于本主体的某家店（不再写 '*'）；有路由时新号段自动归当前账户、开票能取到；
     * 按店列表含本店专用与主体共用；存量 '*' 号段没用过时可以改派到某家店。
     */
    @Test
    void rangesBelongToAStoreAndNewRangesFollowTheActiveAccount() {
        var ops = new Scope("T1", "E1", "*", "OPS1");
        var missing = assertThrows(ai.neargo.shop.common.BizDetailedException.class,
                () -> setup.addRange(ops, new NumberRangeReq("TW_EGUI", period, "AC", 1, 50, null)));
        assertEquals(java.util.Map.of("reason", "RANGE_STORE_REQUIRED"), missing.details());
        assertEquals(java.util.Map.of("reason", "RANGE_STORE_REQUIRED"), assertThrows(
                ai.neargo.shop.common.BizDetailedException.class,
                () -> setup.addRange(SCOPE, new NumberRangeReq("TW_EGUI", period, "AC", 1, 50, "*"))).details());
        assertEquals(java.util.Map.of("reason", "RANGE_STORE_NOT_OWNED"), assertThrows(
                ai.neargo.shop.common.BizDetailedException.class,
                () -> setup.addRange(SCOPE, new NumberRangeReq("TW_EGUI", period, "AC", 1, 50, "S9"))).details());
        var s2 = setup.addRange(ops, new NumberRangeReq("TW_EGUI", period, "AC", 1, 50, "S2"));
        assertEquals("S2", s2.storeNo());
        assertEquals("S1", setup.ranges(SCOPE, period).stream().filter(r -> r.track().equals("AB")).findFirst()
                .orElseThrow().storeNo(), "B 端不传门店：归当前门店");

        // 存量共用号段：只能改派没用过的
        svc.update("INSERT INTO ivc_number_range (tenant_no, entity_no, range_no, regime_code, store_no, period_code,"
                + " track, start_no, end_no, next_no, status, allocation_owner, created_at, updated_at) VALUES"
                + " ('T1','E1','RNG-SHARED','TW_EGUI','*',?,'AF',1,50,1,'ACTIVE','MANUAL',NOW(),NOW()),"
                + " ('T1','E1','RNG-USED','TW_EGUI','*',?,'AG',1,50,3,'ACTIVE','MANUAL',NOW(),NOW())", period, period);
        assertEquals(List.of("AB", "AF", "AG"), setup.ranges(SCOPE, period, "S1").stream().map(r -> r.track()).toList(),
                "按店：本店专用 + 主体共用");
        assertEquals(List.of("AB", "AC", "AF", "AG"), setup.ranges(SCOPE, period, "ALL").stream()
                .map(r -> r.track()).toList());
        assertEquals("S2", setup.assignRangeStore(ops, "RNG-SHARED", "S2").storeNo());
        assertEquals("S2", svc.queryForObject("SELECT store_no FROM ivc_number_range WHERE range_no='RNG-SHARED'",
                String.class));
        assertCode(ErrorCode.INVOICE_RANGE_INVALID, () -> setup.assignRangeStore(ops, "RNG-USED", "S2"));
        assertCode(ErrorCode.INVOICE_RANGE_INVALID, () -> setup.assignRangeStore(ops, "RNG-SHARED", "S1"));
        assertEquals(java.util.Map.of("reason", "RANGE_STORE_NOT_OWNED"), assertThrows(
                ai.neargo.shop.common.BizDetailedException.class,
                () -> setup.assignRangeStore(ops, "RNG-USED", "S9")).details());

        // 有路由时：用完绑定号段后新登记的号段自动归当前账户，开票能取到
        svc.update("DELETE FROM ivc_number_range WHERE track IN ('AC','AF','AG')");
        var bound = setup.ranges(SCOPE, period).getFirst().rangeNo();
        var account = bindChannel(SCOPE, "PROV", "12345675", "OFFICE-OLD", bound, 0L);
        svc.update("UPDATE ivc_number_range SET next_no=end_no+1, status='EXHAUSTED' WHERE range_no=?", bound);
        var fresh = setup.addRange(SCOPE, new NumberRangeReq("TW_EGUI", period, "AH", 1, 50, null));
        assertEquals(account, svc.queryForObject("SELECT channel_account_no FROM ivc_number_range WHERE range_no=?",
                String.class, fresh.rangeNo()));
        var issued = issueApplication(SCOPE, "ROUTED-NEW-RANGE");
        assertEquals("AH00000001", issued.fiscalNumber());
        assertEquals(account, invoices.get(SCOPE, issued.invoiceNo()).channelAccountNo());
    }

    /**
     * 台湾发票 P1 S15：营业人统编、名称取自主体登记资料；请求里的统编与主体不一致报 SELLER_MISMATCH；
     * 主体没有统编时，开了拦截就拒绝，没开时沿用请求里的值（存量兼容）。
     */
    @Test
    void opsSellerRowShowsInvoiceUsageTaxIdMatchAndFiltersMismatches() {
        var e2 = new Scope("T1", "E2", "S9", "U1");
        setup.saveProfile(e2, new RegimeProfileReq("TW_EGUI", "53212539", "第二家", "TEST", null, null, null,
                null, null, null, null, null));
        var port = mock(ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.class);
        when(port.of("T1", "E1")).thenReturn(new ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.Eligibility(
                "UNIFORM_INVOICE", "12345675", "示例營業人", true, null));
        when(port.of("T1", "E2")).thenReturn(new ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.Eligibility(
                "UNIFORM_INVOICE", "50766768", "第二家", true, null));
        var beans = new org.springframework.beans.factory.support.StaticListableBeanFactory();
        beans.addBean("port", port);
        var target = org.springframework.test.util.AopTestUtils.getTargetObject(ops);
        var original = org.springframework.test.util.ReflectionTestUtils.getField(target, "eligibility");
        org.springframework.test.util.ReflectionTestUtils.setField(target, "eligibility", new InvoiceEligibilityGuard(
                beans.getBeanProvider(ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.class), false));
        try {
            var rows = ops.sellers("T1", null, new OpsSellerQuery(null, null, null, null, null)).records();
            var e1 = rows.stream().filter(r -> r.entityNo().equals("E1")).findFirst().orElseThrow();
            assertEquals("UNIFORM_INVOICE", e1.invoiceUsage());
            assertEquals(Boolean.TRUE, e1.sellerMatchesEntity());
            var second = rows.stream().filter(r -> r.entityNo().equals("E2")).findFirst().orElseThrow();
            assertEquals(Boolean.FALSE, second.sellerMatchesEntity(), "存量营业人统编与主体登记不同");
            assertEquals("50766768", second.entitySellerTaxId());
            assertEquals(List.of("E2"), ops.sellers("T1", null, new OpsSellerQuery(null, "SELLER_MISMATCH", null, null, null))
                    .records().stream().map(OpsSellerVO::entityNo).toList());
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(target, "eligibility", original);
        }
    }

    @Test
    void sellerTaxIdAndNameComeFromTheEntityRegistration() {
        var port = mock(ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.class);
        when(port.of("T1", "E1")).thenReturn(new ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.Eligibility(
                "UNIFORM_INVOICE", "53212539", "登記名稱股份有限公司", true, null));
        var beans = new org.springframework.beans.factory.support.StaticListableBeanFactory();
        beans.addBean("port", port);
        var target = org.springframework.test.util.AopTestUtils.getTargetObject(setup);
        var original = org.springframework.test.util.ReflectionTestUtils.getField(target, "eligibility");
        java.util.function.Consumer<Boolean> guard = enforce -> org.springframework.test.util.ReflectionTestUtils.setField(
                target, "eligibility", new InvoiceEligibilityGuard(
                        beans.getBeanProvider(ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.class), enforce));
        try {
            guard.accept(false);
            var saved = setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", null, null, "TEST", null, null, null,
                    null, null, null, null, null));
            assertEquals("53212539", saved.sellerTaxId());
            assertEquals("登記名稱股份有限公司", saved.sellerName());
            assertEquals("53212539", setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "53212539", "隨便填", "TEST",
                    null, null, null, null, null, null, null, null)).sellerTaxId(), "同统编可以带，名称仍取主体");
            assertEquals("登記名稱股份有限公司", setup.profile(SCOPE).orElseThrow().sellerName());
            var mismatch = assertThrows(ai.neargo.shop.common.BizDetailedException.class, () -> setup.saveProfile(SCOPE,
                    new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人", "TEST", null, null, null, null, null, null,
                            null, null)));
            assertEquals(java.util.Map.of("reason", "SELLER_MISMATCH"), mismatch.details());

            when(port.of("T1", "E1")).thenReturn(new ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.Eligibility(
                    null, null, "存量主體", false, "NOT_DECLARED"));
            assertEquals("12345675", setup.saveProfile(SCOPE, new RegimeProfileReq("TW_EGUI", "12345675", "示例營業人",
                    "TEST", null, null, null, null, null, null, null, null)).sellerTaxId(), "未开拦截：沿用请求里的统编");
            var missing = assertThrows(ai.neargo.shop.common.BizDetailedException.class, () -> setup.saveProfile(SCOPE,
                    new RegimeProfileReq("TW_EGUI", null, null, "TEST", null, null, null, null, null, null, null, null)));
            assertEquals(java.util.Map.of("reason", "SELLER_TAX_ID_MISSING"), missing.details());
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(target, "eligibility", original);
        }
    }

    private static void assertCode(ErrorCode code, Runnable call) {
        var e = assertThrows(BizException.class, call::run);
        assertEquals(code, e.errorCode());
    }

    interface Task<T> {
        T run(int i) throws Exception;
    }

    private static <T> List<T> concurrently(int n, Task<T> task) throws Exception {
        var pool = Executors.newFixedThreadPool(n);
        var start = new CountDownLatch(1);
        var futures = new ArrayList<Future<T>>();
        for (int i = 0; i < n; i++) {
            int k = i;
            futures.add(pool.submit(() -> {
                start.await();
                return task.run(k);
            }));
        }
        start.countDown();
        var out = new ArrayList<T>();
        for (var f : futures) out.add(f.get());
        pool.shutdown();
        return out;
    }

    // ---------------------------------------------------------------- 门店开票设定与常用品项（TDD-统一订单与开票资料 AC11）

    @Test
    void storeSettingsDefaultToManualAndSaveClearsTheDefaultTaxTypeExplicitly() {
        assertEquals(new StoreSettingsVO(null, "MANUAL"), storeSetup.settings(SCOPE));
        assertEquals(new StoreSettingsVO("ZERO_RATED", "ON_PAID"),
                storeSetup.saveSettings(SCOPE, new StoreSettingsReq("ZERO_RATED", "ON_PAID")));
        assertEquals(new StoreSettingsVO("ZERO_RATED", "ON_PAID"), storeSetup.settings(SCOPE));
        storeSetup.saveSettings(SCOPE, new StoreSettingsReq(null, "LATER"));
        assertEquals(new StoreSettingsVO(null, "LATER"), storeSetup.settings(SCOPE), "清空默认税别要真的写 NULL");
        assertEquals(new StoreSettingsVO(null, "MANUAL"), storeSetup.settings(new Scope("T1", "E1", "S2", "U1")),
                "门店级：别店不受影响");
        assertEquals(1, svc.queryForObject("SELECT COUNT(*) FROM ivc_store_setting", Integer.class));
        assertThrows(DataAccessException.class, () -> svc.update("UPDATE ivc_store_setting SET invoice_timing='NOW'"));
    }

    @Test
    void storeItemsArePerStoreCappedAndEditable() {
        var a = storeSetup.addItem(SCOPE, new StoreItemReq(" 清潔用品 ", "TAXABLE", 2, null));
        var b = storeSetup.addItem(SCOPE, new StoreItemReq("外銷品", "ZERO_RATED", 1, false));
        assertTrue(a.storeItemNo().startsWith("IVS"));
        assertEquals(List.of("外銷品|ZERO_RATED|false", "清潔用品|TAXABLE|true"), storeSetup.items(SCOPE).stream()
                .map(i -> i.name() + "|" + i.taxType() + "|" + i.enabled()).toList());
        var other = new Scope("T1", "E1", "S2", "U1");
        assertTrue(storeSetup.items(other).isEmpty());
        assertNull(storeSetup.item(other, a.storeItemNo()), "别店的品项看不到");
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(BizException.class, () -> storeSetup.updateItem(other,
                a.storeItemNo(), new StoreItemReq("x", "EXEMPT", null, null))).errorCode());
        assertEquals("EXEMPT", storeSetup.updateItem(SCOPE, b.storeItemNo(),
                new StoreItemReq("書籍", "EXEMPT", 1, true)).taxType());
        storeSetup.deleteItem(SCOPE, a.storeItemNo());
        storeSetup.deleteItem(SCOPE, a.storeItemNo());
        assertEquals(List.of("書籍"), storeSetup.items(SCOPE).stream().map(i -> i.name()).toList());
        for (int i = 1; i < InvoiceStoreSetupService.MAX_STORE_ITEMS; i++)
            storeSetup.addItem(SCOPE, new StoreItemReq("品項" + i, "TAXABLE", null, null));
        var full = assertThrows(BizException.class, () -> storeSetup.addItem(SCOPE,
                new StoreItemReq("第 51 項", "TAXABLE", null, null)));
        assertEquals(ErrorCode.INVOICE_STORE_ITEM_LIMIT, full.errorCode());
        assertEquals(InvoiceStoreSetupService.MAX_STORE_ITEMS, storeSetup.items(SCOPE).size());
    }

    // ---------------------------------------------------------------- fixture

    static final class Db {
        static final String SCHEMA = "invoice_test_" + UUID.randomUUID().toString().replace("-", "");
        static final String URL = System.getenv("COMMERCE_MYSQL_URL");
        static final String USER = System.getenv("COMMERCE_MYSQL_USER");
        static final String PASS = System.getenv("COMMERCE_MYSQL_PASSWORD");
        static DataSource ds;
        static boolean created;
        static String serviceUrl;

        /** 发票库：设计的建表语句（V1）+ 补充脚本（V2），与主库是两个 schema。 */
        static synchronized String serviceUrl() {
            if (serviceUrl != null) return serviceUrl;
            dataSource();
            String schema = SCHEMA + "_svc";
            new JdbcTemplate(new DriverManagerDataSource(URL, USER, PASS)).execute("CREATE DATABASE " + schema);
            String url = URL.replace("/?", "/" + schema + "?");
            var populator = new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                    new org.springframework.core.io.ClassPathResource("db/n_service/V1__ivc_design.sql"),
                    new org.springframework.core.io.ClassPathResource("db/n_service/V2__ivc_supplement.sql"),
                    new org.springframework.core.io.ClassPathResource("db/n_service/V3__notify_delivery.sql"),
                    new org.springframework.core.io.ClassPathResource("db/n_service/V4__ivc_store_range_alert.sql"),
                    new org.springframework.core.io.ClassPathResource("db/n_service/V5__ivc_channel_request.sql"),
                    new org.springframework.core.io.ClassPathResource("db/n_service/V6__ivc_channel_request_open_uk.sql"),
                    new org.springframework.core.io.ClassPathResource("db/n_service/V7__ivc_plain_credentials.sql"),
                    new org.springframework.core.io.ClassPathResource("db/n_service/V8__ivc_drop_plain_credentials.sql"),
                    new org.springframework.core.io.ClassPathResource("db/n_service/V9__ivc_settings_s6_s9.sql"));
            populator.execute(new DriverManagerDataSource(url, USER, PASS));
            serviceUrl = url;
            return url;
        }

        static synchronized DataSource dataSource() {
            if (ds != null) return ds;
            assumeTrue(URL != null && URL.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*"),
                    "COMMERCE_MYSQL_URL not set — native MySQL 9 test skipped");
            new JdbcTemplate(new DriverManagerDataSource(URL, USER, PASS)).execute("CREATE DATABASE " + SCHEMA);
            ds = new DriverManagerDataSource(URL.replace("/?", "/" + SCHEMA + "?"), USER, PASS);
            created = true;
            // V2 追加角色权限：先放一张与平台同形的 mch_role 与两条内置角色
            var jdbc = new JdbcTemplate(ds);
            jdbc.execute("CREATE TABLE mch_role (id BIGINT AUTO_INCREMENT PRIMARY KEY, entity_no VARCHAR(64),"
                    + " builtin TINYINT, role_code VARCHAR(32), deleted TINYINT, perms JSON,"
                    + " updated_at DATETIME(3), version BIGINT)");
            jdbc.update("INSERT INTO mch_role(entity_no,builtin,role_code,deleted,perms,version) VALUES"
                    + " ('*',1,'MANAGER',0,'[\"biz:print:read\"]',0),('*',1,'CLERK',0,'[]',0)");
            // V10 运营端菜单写平台的功能点 / 角色点：放两张与平台同形（只含用到的列与唯一键）的表
            jdbc.execute("CREATE TABLE sys_function_point (id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                    + " point_code VARCHAR(64) NOT NULL UNIQUE, function_code VARCHAR(64), name VARCHAR(64),"
                    + " group_name VARCHAR(64), href VARCHAR(255), ui_perm_code VARCHAR(64), perm_code VARCHAR(64),"
                    + " backend_status VARCHAR(32), ui_ready TINYINT, matrix_code VARCHAR(32), point_type VARCHAR(16),"
                    + " sort INT, created_at DATETIME, updated_at DATETIME)");
            jdbc.execute("CREATE TABLE sys_role_point (id BIGINT AUTO_INCREMENT PRIMARY KEY, role_code VARCHAR(64),"
                    + " point_code VARCHAR(64), end_code VARCHAR(16), created_at DATETIME, updated_at DATETIME,"
                    + " UNIQUE KEY uk_role_point (role_code, point_code, end_code))");
            // 防重回执表：与 n_base 同形
            jdbc.execute("CREATE TABLE sys_idempotent (id BIGINT AUTO_INCREMENT PRIMARY KEY, idem_key VARCHAR(128) NOT NULL,"
                    + " endpoint VARCHAR(128) NOT NULL, user_no VARCHAR(64), result_json TEXT, created_at DATETIME NOT NULL,"
                    + " expire_at DATETIME NOT NULL, request_hash VARCHAR(64), UNIQUE KEY uk_key_endpoint (idem_key, endpoint))");
            int applied = Flyway.configure().dataSource(ds).locations("classpath:db/invoice")
                    .table("ivc_flyway_history").baselineOnMigrate(true).baselineVersion("0").load().migrate()
                    .migrationsExecuted;
            assertEquals(22, applied);
            return ds;
        }
    }

    @AfterAll
    static void dropSchema() {
        if (Db.created)
            new JdbcTemplate(new DriverManagerDataSource(Db.URL, Db.USER, Db.PASS)).execute("DROP DATABASE " + Db.SCHEMA);
        if (Db.serviceUrl != null)
            new JdbcTemplate(new DriverManagerDataSource(Db.URL, Db.USER, Db.PASS))
                    .execute("DROP DATABASE " + Db.SCHEMA + "_svc");
    }

    static final class Sources implements InvoiceSourcePort {
        final Map<String, InvoiceSource> byNo = new ConcurrentHashMap<>();

        final Map<String, List<BuyerSource>> orders = new ConcurrentHashMap<>();

        void paid(String no, long total) {
            paid(no, total, null);
        }

        void paid(String no, long total, String buyer) {
            byNo.put(no, new InvoiceSource("FOOD", "TWD", Instant.now(), total,
                    List.of(line("牛肉麵", total - 100), line("小菜", 100)), buyer));
        }

        /** 这张单开票前已经退掉一部分 */
        void refundBeforeIssue(String no, long refunded) {
            var paid = byNo.get(no);
            var lines = new ArrayList<>(paid.lines());
            lines.add(new Line(Line.REFUND, "退款", BigDecimal.ONE, null, -refunded, -refunded, Line.TAXABLE));
            byNo.put(no, new InvoiceSource(paid.industryCode(), paid.currency(), paid.paidAt(),
                    paid.totalMinor() - refunded, lines, paid.buyerUserNo()));
        }

        public List<BuyerSource> sourcesOfBuyerOrder(String tenantNo, String buyer, String orderNo) {
            return orders.getOrDefault(buyer + "/" + orderNo, List.of());
        }

        public Set<String> sourceTypes() {
            return Set.of("SUB_ORDER", "PAY_ORDER", "OFFLINE_RECORD");
        }

        public InvoiceSource load(Scope scope, String type, String no) {
            var s = byNo.get(no);
            if (s == null) throw BizException.of(ErrorCode.INVOICE_SOURCE_NOT_READY);
            return s;
        }
    }

    static final class FlakyGateway implements InvoiceGateway, ai.neargo.shop.invoice.gateway.ReceiptCapability {
        final AtomicBoolean fail = new AtomicBoolean();
        /** 测试里排好的回执：拉取时按 since 过滤 */
        volatile boolean pollFails;
        final List<Receipt> receipts = new java.util.concurrent.CopyOnWriteArrayList<>();

        public List<Receipt> pollReceipts(java.time.Instant since) {
            if (pollFails) throw new IllegalStateException("down");
            return receipts.stream().filter(r -> r.at() == null || r.at().isAfter(since)).toList();
        }
        final List<String> payloads = new ArrayList<>();
        volatile java.util.function.Function<GatewayRequest, GatewayReceipt> overrideSend;

        public String code() {
            return "TEST";
        }

        public ProviderProfile profile() {
            return new ProviderProfile(java.util.Set.of("TW_EGUI"), ProviderProfile.NumberingMode.LOCAL_RANGE,
                    ProviderProfile.ReportMode.ASYNC_UPLOAD, false);
        }

        public GatewayReceipt send(GatewayRequest request) {
            var handler = overrideSend;
            if (handler != null) return handler.apply(request);
            if (fail.get()) throw new IllegalStateException("gateway down");
            payloads.add(request.payloadJson());
            return GatewayReceipt.accepted("G-" + payloads.size());
        }
    }

    /** 加值中心桩：记下收到的账号，核验回固定统编与 QR 金钥，配号回固定一段。 */
    static final class FakeProvider implements InvoiceGateway, AccountCapability, RangeCapability, QueryCapability,
            ai.neargo.shop.invoice.gateway.TrackCapability, ai.neargo.shop.invoice.gateway.BlankRangeCapability,
            RevokeStatusCapability {
        /** Z11 依次回的进度；空 = PENDING */
        /** 下一次查注销进度抛这个 */
        volatile RuntimeException revokeFails;
        final java.util.Deque<RevokeState> revokeStates = new java.util.concurrent.ConcurrentLinkedDeque<>();
        final List<String> revokeChecks = new ArrayList<>();
        final List<ai.neargo.shop.invoice.gateway.TrackCapability.TrackUpload> uploads = new ArrayList<>();
        final List<ai.neargo.shop.invoice.gateway.BlankRangeCapability.BlankReport> blanks = new ArrayList<>();
        volatile String trackFailCode;
        final List<InvoiceGateway.ProviderAccount> seen = new ArrayList<>();
        volatile String taxId = "12345675";
        volatile String failCode;
        /** 上传回执：null = 成功；invalid = 账号问题；error = 可重试；其它 = 被拒 */
        volatile String sendCode;
        final java.util.concurrent.atomic.AtomicInteger sends = new java.util.concurrent.atomic.AtomicInteger();

        private final String channelCode;

        FakeProvider() {
            this("PROV");
        }

        FakeProvider(String channelCode) {
            this.channelCode = channelCode;
        }

        public String code() {
            return channelCode;
        }

        static final ProviderProfile DEFAULT_PROFILE = new ProviderProfile(java.util.Set.of("TW_EGUI"),
                ProviderProfile.NumberingMode.PROVIDER_RANGE, ProviderProfile.ReportMode.ASYNC_UPLOAD, true)
                .withUploads(java.util.Set.of(ai.neargo.shop.invoice.gateway.ProviderOperation.ISSUE,
                        ai.neargo.shop.invoice.gateway.ProviderOperation.VOID,
                        ai.neargo.shop.invoice.gateway.ProviderOperation.ALLOWANCE,
                        ai.neargo.shop.invoice.gateway.ProviderOperation.ALLOWANCE_VOID,
                        ai.neargo.shop.invoice.gateway.ProviderOperation.REVOKE));
        /** 测试按需改声明（期别窗口、QR 金钥来源、凭据字段） */
        volatile ProviderProfile declared = DEFAULT_PROFILE;
        /** 非空 = 预检不通过的原因 */
        volatile String preflightReason;
        /** 能力动作失败的分类；空 = 旧写法（未分类） */
        volatile ProviderException.Kind failKind;
        /** 领号随段回传的 QR 金钥 */
        volatile String rangeQrKey;

        public ProviderProfile profile() {
            return declared;
        }

        public java.util.Optional<String> preflight(GatewayRequest request) {
            return java.util.Optional.ofNullable(preflightReason);
        }

        private ProviderException failure() {
            return failKind == null ? new ProviderException(failCode, null)
                    : new ProviderException(failKind, failCode, null, null);
        }

        public GatewayReceipt send(GatewayRequest request) {
            seen.add(request.account());
            sends.incrementAndGet();
            String code = sendCode;
            if (code == null) return GatewayReceipt.accepted("P-" + request.refNo());
            return switch (code) {
                case "invalid" -> GatewayReceipt.accountProblem("prov invalid");
                case "error" -> GatewayReceipt.retryable("prov error");
                default -> GatewayReceipt.rejected("prov " + code);
            };
        }

        public ProviderOffice verify(InvoiceGateway.ProviderAccount account) {
            seen.add(account);
            if (failCode != null) throw failure();
            return new ProviderOffice(taxId, "示例營業人", KEY_HEX);
        }

        volatile QueryCapability.ProviderInvoiceStatus.State queryState =
                QueryCapability.ProviderInvoiceStatus.State.ISSUED;

        public ProviderInvoiceStatus queryStatus(InvoiceGateway.ProviderAccount account, String fiscalNumber,
                java.time.LocalDate invoiceDate) {
            seen.add(account);
            if (failCode != null) throw new ProviderException(failCode, null);
            return new ProviderInvoiceStatus(queryState, queryState.name());
        }

        public AllocatedRange allocate(InvoiceGateway.ProviderAccount account, String periodCode) {
            seen.add(account);
            if (failCode != null) throw failure();
            return new AllocatedRange("APPLY-1", "CD", 12_345_600, 12_345_649, "07", rangeQrKey);
        }

        public AllocationMode allocationMode(InvoiceGateway.ProviderAccount account, String periodCode) {
            seen.add(account);
            if (trackFailCode != null) throw new ProviderException(trackFailCode, null);
            return AllocationMode.MANUAL;
        }

        public List<TrackRange> downloadedTracks(InvoiceGateway.ProviderAccount account, String periodCode) {
            seen.add(account);
            if (trackFailCode != null) throw new ProviderException(trackFailCode, null);
            return List.of(new TrackRange("07", "AB", 0, 99));
        }

        public void uploadNextTracks(InvoiceGateway.ProviderAccount account, TrackUpload upload) {
            seen.add(account);
            if (trackFailCode != null) throw new ProviderException(trackFailCode, null);
            uploads.add(upload);
        }

        public RevokeState revokeStatus(InvoiceGateway.ProviderAccount account, String fiscalNumber,
                java.time.LocalDate invoiceDate) {
            seen.add(account);
            revokeChecks.add(fiscalNumber + "@" + invoiceDate);
            var broken = revokeFails;
            revokeFails = null;
            if (broken != null) throw broken;
            var next = revokeStates.poll();
            return next == null ? RevokeState.PENDING : next;
        }

        public void reportBlank(InvoiceGateway.ProviderAccount account, BlankReport report) {
            seen.add(account);
            if (trackFailCode != null) throw new ProviderException(trackFailCode, null);
            blanks.add(report);
        }
    }

    /** 统一审计的内存替身：真实现（shop-core）提交后异步写，这里同步记，按对象倒序读。 */
    static final class MemoryAudit implements ai.neargo.shop.spi.platform.AuditLogPort {
        record Row(long id, String action, String target, String detail, String afterJson, long at) {}

        final List<Row> entries = java.util.Collections.synchronizedList(new ArrayList<>());
        final AtomicLong ids = new AtomicLong();

        public void record(String action, String target, String detail) {
            record(action, target, detail, false, null, null);
        }

        public void record(String action, String target, String detail, boolean critical, String beforeJson,
                String afterJson) {
            Runnable write = () -> entries.add(new Row(ids.incrementAndGet(), action, target, detail, afterJson,
                    System.currentTimeMillis()));
            if (!org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
                write.run();
                return;
            }
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        public void afterCommit() {
                            write.run();
                        }
                    });
        }

        public long countSince(String action, long since) {
            return entries.stream().filter(e -> e.action().equals(action) && e.at() >= since).count();
        }

        public List<Entry> byTarget(String target, long beforeId, int limit) {
            synchronized (entries) {
                return entries.stream().filter(e -> e.target().equals(target) && e.id() < beforeId)
                        .sorted(java.util.Comparator.comparingLong(Row::id).reversed()).limit(limit)
                        .map(e -> new Entry(e.id(), e.action(), e.detail(), e.afterJson(), e.at())).toList();
            }
        }
    }

    static final class MemoryVault implements SecretVault {
        final Map<Long, byte[]> blobs = new ConcurrentHashMap<>();
        final AtomicLong ids = new AtomicLong();

        public SecretRef seal(KeyOwner owner, byte[] plaintext) {
            long id = ids.incrementAndGet();
            blobs.put(id, plaintext.clone());
            owners.put(id, owner);
            return new SecretRef(id);
        }

        final Map<Long, KeyOwner> owners = new ConcurrentHashMap<>();

        public byte[] open(SecretNamespace namespace, SecretRef ref) {
            throw new AssertionError("发票模块读密文必须按归属打开");
        }

        public byte[] open(KeyOwner expected, SecretRef ref) {
            if (!expected.equals(owners.get(ref.blobId())))
                throw new ai.neargo.secret.api.SecretException(
                        ai.neargo.secret.api.SecretException.Reason.OWNER_MISMATCH, "blob " + ref.blobId());
            return blobs.get(ref.blobId()).clone();
        }
    }

    @Configuration
    @EnableTransactionManagement
    @MapperScan(basePackages = "ai.neargo.shop.invoice.mapper",
            sqlSessionFactoryRef = ai.neargo.shop.common.config.ModuleDataSources.INVOICE_SQL_SESSION_FACTORY)
    @MapperScan(basePackages = "ai.neargo.shop.idem", sqlSessionFactoryRef = "sqlSessionFactory",
            markerInterface = com.baomidou.mybatisplus.core.mapper.BaseMapper.class)
    @Import({ai.neargo.shop.invoice.port.InvoicePortImpl.class, InvoiceServiceImpl.class, InvoiceSetupServiceImpl.class, InvoiceProviderAccounts.class, InvoiceOpsServiceImpl.class, InvoiceBuyerServiceImpl.class, InvoiceTransmissionServiceImpl.class, InvoiceTransmissionJournal.class, InvoiceStoreSetupServiceImpl.class, InvoiceGateways.class, InvoiceGatewayPolicy.class,
            InvoiceRegimes.class, TwEguiRegime.class, InvoicePrintSourceFactsPortImpl.class,
            InvoiceChannelServiceImpl.class, InvoiceChannelRequestServiceImpl.class, InvoiceApplicationServiceImpl.class, InvoiceDeliveryServiceImpl.class,
            ai.neargo.shop.invoice.legacy.InvoiceHistory.class, InvoiceEligibilityGuard.class,
            InvoiceCommandRunner.class, ai.neargo.shop.idem.port.RequestIdempotencyPortImpl.class,
            ai.neargo.shop.notify.port.NotifyDeliveryStore.class, MemoryAudit.class,
            ai.neargo.shop.common.config.ModuleDataSourceRegistrar.class})
    static class Config {
        @Bean PrintQueryService deliveryPrintQuery() { return mock(PrintQueryService.class); }
        /** 门店归属：E1 有 S1、S2、OTHER，E2 有 S2、S9。 */
        @Bean ai.neargo.shop.spi.user.MerchantScopeFactsPort storeFacts() {
            var owned = Map.of("E1", Set.of("S1", "S2", "OTHER"), "E2", Set.of("S2", "S9"));
            return new ai.neargo.shop.spi.user.MerchantScopeFactsPort() {
                public boolean entityActive(String tenantNo, String entityNo) { return true; }
                public boolean storesOwned(String tenantNo, String entityNo, Set<String> storeNos) {
                    return owned.getOrDefault(entityNo, Set.of()).containsAll(storeNos);
                }
            };
        }
        @Bean PrintExportFacade deliveryExports() { return mock(PrintExportFacade.class); }
        @Bean OtpSendService deliveryOtp() { return mock(OtpSendService.class); }
        @Bean MailPort deliveryMail() { return mock(MailPort.class); }
        @Bean
        @Primary
        DataSource dataSource() {
            return Db.dataSource();
        }

        /**
         * 发票库的工厂由注册器建，它要这两样（平台里由主库装配提供）。
         *
         * <p>拦截器链照平台主库装配（{@code PrimaryPersistenceConfiguration}）放上数据权限拦截器：它会解析每条
         * UPDATE / DELETE，把 INSERT 写在 {@code @Update} 里的语句当场打成 {@code UnsupportedOperationException}
         * （IA10：.81 号段巡检每轮失败）。只放分页时这类问题在测试里看不见。这里的处理器不加条件，原样返回。
         */
        @Bean
        MybatisPlusInterceptor mybatisPlusInterceptor() {
            var interceptor = new MybatisPlusInterceptor();
            interceptor.addInnerInterceptor(new DataPermissionInterceptor((where, mappedStatementId) -> where));
            interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
            return interceptor;
        }

        @Bean
        com.baomidou.mybatisplus.autoconfigure.MybatisPlusProperties mybatisPlusProperties() {
            var properties = new com.baomidou.mybatisplus.autoconfigure.MybatisPlusProperties();
            var configuration = new com.baomidou.mybatisplus.autoconfigure.MybatisPlusProperties.CoreConfiguration();
            configuration.setMapUnderscoreToCamelCase(true);
            properties.setConfiguration(configuration);
            return properties;
        }

        @Bean
        @Primary
        SqlSessionFactory sqlSessionFactory(DataSource ds, MybatisPlusInterceptor interceptor) throws Exception {
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(ds);
            factory.setPlugins(interceptor);
            return factory.getObject();
        }

        @Bean
        @Primary
        PlatformTransactionManager transactionManager(DataSource ds) {
            return new DataSourceTransactionManager(ds);
        }

        @Bean
        JdbcTemplate svc(@Qualifier(ai.neargo.shop.common.config.ModuleDataSources.INVOICE_DATA_SOURCE) DataSource ds) {
            return new JdbcTemplate(ds);
        }

        @Bean
        @Primary
        JdbcTemplate jdbcTemplate(DataSource ds) {
            return new JdbcTemplate(ds);
        }

        @Bean
        ObjectMapper objectMapper() {
            return JsonMapper.builder().build();
        }

        @Bean
        OutboxEventBus outboxEventBus() {
            return mock(OutboxEventBus.class);
        }

        @Bean
        Sources sources() {
            return new Sources();
        }

        @Bean
        FlakyGateway gateway() {
            return new FlakyGateway();
        }

        @Bean
        @Primary
        FakeProvider provider() {
            return new FakeProvider();
        }

        @Bean
        FakeProvider secondProvider() {
            return new FakeProvider("PROV2");
        }

        @Bean
        SecretVault vault() {
            return new MemoryVault();
        }
    }
}

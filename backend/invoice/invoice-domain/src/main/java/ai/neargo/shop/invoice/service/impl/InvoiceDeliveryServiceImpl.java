package ai.neargo.shop.invoice.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import static ai.neargo.shop.common.otp.service.OtpSendService.Channel.EMAIL;

import ai.neargo.secret.api.KeyOwner;
import ai.neargo.secret.api.SecretNamespace;
import ai.neargo.secret.api.SecretRef;
import ai.neargo.secret.api.SecretVault;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.MaskScope;
import ai.neargo.shop.common.Masks;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.common.otp.OtpEntries;
import ai.neargo.shop.common.otp.OtpKeys;
import ai.neargo.shop.common.otp.OtpScenes;
import ai.neargo.shop.common.otp.service.OtpSendService;
import ai.neargo.shop.common.otp.service.OtpSendService.OtpContext;
import ai.neargo.shop.common.otp.service.OtpSendService.SendCommand;
import ai.neargo.shop.common.otp.service.OtpSendService.VerifyCommand;
import ai.neargo.shop.invoice.entity.IvcInvoice;
import ai.neargo.shop.invoice.mapper.InvoiceMappers.InvoiceMapper;
import ai.neargo.shop.invoice.service.InvoiceDeliveryService;
import ai.neargo.shop.print.api.ExportSourceType;
import ai.neargo.shop.print.api.PrintActor;
import ai.neargo.shop.print.api.PrintExportFacade;
import ai.neargo.shop.print.api.PrintFailure;
import ai.neargo.shop.print.api.PrintHashes;
import ai.neargo.shop.print.api.PrintQueryService;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import ai.neargo.shop.spi.notify.MailPort;
import ai.neargo.shop.spi.notify.MailPort.Attachment;
import ai.neargo.shop.spi.notify.NotifyDeliveryPort;
import ai.neargo.shop.spi.notify.NotifyDeliveryPort.NewDelivery;
import ai.neargo.shop.spi.notify.NotifyDeliveryPort.Subject;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 发票邮件投递。
 *
 * <p>投递记录在通知表（发票 P1 第十五节，I-S16b）：一张发票一条 {@code notify_message}（{@code biz_type=INVOICE}），
 * 每发一次一条 {@code notify_delivery}，经 {@link NotifyDeliveryPort} 读写。通知与发票必须绑同一个具名数据源，
 * 这样入队、改状态、记打开都和发票行锁同一个事务；绑得不一样拒绝启动。
 *
 * <p>幂等键走 {@link InvoiceCommandRunner}（回执在基础能力库），不再存在投递行上。
 */
@Service
@ConditionalOnProperty(name = "shop.invoice.delivery.enabled", havingValue = "true")
public class InvoiceDeliveryServiceImpl implements InvoiceDeliveryService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String OWNER_TYPE = "INVOICE_DELIVERY";
    private static final String PROOF_LINK = "INVOICE_PROOF_LINK_V1";
    private static final String DETAIL_LINK = "INVOICE_DETAIL_LINK_V1";
    private static final String PROOF_ATTACHMENT = "INVOICE_PROOF_ATTACHMENT_V1";
    private static final String DETAIL_ATTACHMENT = "INVOICE_DETAIL_ATTACHMENT_V1";
    private static final String TO_MAIL_LOG = "INVOICE_DELIVERY";
    private static final String PUBLIC_PATH = "/public/invoice-deliveries/open";
    static final String BIZ_TYPE = "INVOICE";
    private static final String CHANNEL = "MAIL";
    private static final String ENDPOINT = "invoice.delivery.";
    private static final int TARGET_MAX = 32;

    private final InvoiceMapper invoices;
    private final NotifyDeliveryPort deliveries;
    private final InvoiceCommandRunner commands;
    private final SecretVault vault;
    private final PrintQueryService printing;
    private final PrintExportFacade exports;
    private final ObjectProvider<MailPort> mailProvider;
    private final OtpSendService otp;
    private final String origin;
    private final boolean mailStub;

    public InvoiceDeliveryServiceImpl(InvoiceMapper invoices, NotifyDeliveryPort deliveries,
            InvoiceCommandRunner commands, SecretVault vault,
            PrintQueryService printing, PrintExportFacade exports, ObjectProvider<MailPort> mailProvider, OtpSendService otp,
            @Value("${shop.invoice.delivery.public-origin}") String origin,
            @Value("${shop.mail.stub:true}") boolean mailStub,
            @Qualifier(ModuleDataSources.INVOICE_DATA_SOURCE) DataSource invoiceData,
            @Qualifier(ModuleDataSources.NOTIFICATION_DATA_SOURCE) DataSource notificationData) {
        if (invoiceData != notificationData) {
            throw new IllegalStateException("shop.invoice.delivery.enabled=true 需要发票与通知绑同一个数据源"
                    + "（shop.modules.invoice.datasource 与 shop.modules.notification.datasource）：投递要和发票同事务");
        }
        URI uri = URI.create(origin);
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getQuery() != null || uri.getFragment() != null) {
            throw new IllegalArgumentException("shop.invoice.delivery.public-origin requires a public HTTPS API base");
        }
        this.origin = origin.replaceAll("/+$", "");
        this.invoices = invoices;
        this.deliveries = deliveries;
        this.commands = commands;
        this.vault = vault;
        this.printing = printing;
        this.exports = exports;
        this.mailProvider = mailProvider;
        this.otp = otp;
        this.mailStub = mailStub;
    }

    @Override
    public PageData<Delivery> list(Scope scope, String invoiceNo, int page, int size) {
        invoice(scope, invoiceNo, false);
        return listOfCheckedInvoice(scope, invoiceNo, page, size);
    }

    @Override
    public PageData<Delivery> listOfCheckedInvoice(Scope scope, String invoiceNo, int page, int size) {
        var subject = subject(scope, invoiceNo);
        long current = Math.max(1, page);
        var rows = deliveries.list(subject, (current - 1) * size, size);
        return PageData.of(rows.stream().map(InvoiceDeliveryServiceImpl::view).toList(),
                deliveries.count(subject, Set.of(), false), current, size);
    }

    /* 三个写方法都在发票事务里先锁发票行（同一张发票的投递串行），投递记录与之同事务。 */
    @Override
    public Delivery enqueue(Scope scope, String invoiceNo, String exportNo, String email, String reason, String key) {
        String address = OtpKeys.normalize(EMAIL, email);
        String requestHash = PrintHashes.sha256("SEND\n" + invoiceNo + "\n" + exportNo + "\n" + address + "\n" + reason);
        return commands.once(scope, ENDPOINT + "SEND", key, requestHash, Delivery.class, () -> {
            var invoice = invoice(scope, invoiceNo, true);
            readyInvoice(invoice);
            var subject = subject(scope, invoiceNo);
            if (deliveries.count(subject, Set.of(), true) != 0) throw badState();
            var template = attachmentTemplate(InvoiceDocumentServiceImpl.sourceType(invoice));
            var row = create(scope, invoice, exportNo, template, null, Masks.email(address, MaskScope.STORED), reason);
            sealRecipient(row.id(), address.getBytes(StandardCharsets.UTF_8));
            return view(deliveries.find(subject, row.notifyNo()).orElseThrow());
        });
    }

    @Override
    public Delivery resend(Scope scope, String invoiceNo, String deliveryNo, String reason,
            boolean acknowledgeUnknown, String key) {
        String requestHash = PrintHashes.sha256("RESEND\n" + invoiceNo + "\n" + deliveryNo + "\n" + acknowledgeUnknown
                + "\n" + reason);
        return commands.once(scope, ENDPOINT + "RESEND", key, requestHash, Delivery.class, () -> {
            var invoice = invoice(scope, invoiceNo, true);
            readyInvoice(invoice);
            var subject = subject(scope, invoiceNo);
            var parent = deliveries.find(subject, deliveryNo).orElse(null);
            if (parent == null || !Set.of("ACCEPTED", "FAILED", "UNKNOWN").contains(parent.status())
                    || ("UNKNOWN".equals(parent.status()) && !acknowledgeUnknown)
                    || deliveries.count(subject, Set.of("PENDING", "SENDING"), false) != 0) {
                throw badState();
            }
            var template = attachmentTemplate(documentType(parent.templateCode()));
            var row = create(scope, invoice, parent.values().get("exportNo"), template, parent.notifyNo(),
                    recipientMask(parent), reason);
            // 补发也封一份归自己的：每条投递只按自己的 id 打开收件地址，不共用上一条的引用
            sealRecipient(row.id(), recipientBytes(parent));
            return view(deliveries.find(subject, row.notifyNo()).orElseThrow());
        });
    }

    private NotifyDeliveryPort.Delivery create(Scope scope, IvcInvoice invoice, String exportNo, String template,
            String parentNo, String mask, String reason) {
        if (documentType(template) != InvoiceDocumentServiceImpl.sourceType(invoice)) throw badState();
        Instant expiry;
        try {
            expiry = documentExpiry(invoice.getInvoiceNo(), exportNo, template, scope);
        } catch (PrintFailure failure) {
            throw InvoiceDocumentServiceImpl.exportFailure(failure);
        }
        var values = new LinkedHashMap<String, String>();
        values.put("exportNo", exportNo);
        values.put("applicationNo", invoice.getApplicationNo());
        values.put("applicationRevisionNo", invoice.getApplicationRevisionNo() == null ? null
                : invoice.getApplicationRevisionNo().toString());
        values.put("recipientMask", mask);
        var attributes = new LinkedHashMap<String, String>();
        attributes.put("reason", reason);
        return deliveries.create(subject(scope, invoice.getInvoiceNo()),
                new NewDelivery(BizKey.next(BizKey.INVOICE_DELIVERY), parentNo, CHANNEL, target(mask), null, template,
                        scope.actorNo(), expiry.toEpochMilli(), values, attributes));
    }

    @Override
    public void dispatchDue() {
        long time = System.currentTimeMillis();
        deliveries.expireClaimed(BIZ_TYPE, time - 10 * 60_000L, "UNKNOWN", "SMTP_RESULT_UNKNOWN", time);
        for (var row : deliveries.pending(BIZ_TYPE, 20)) dispatch(row);
    }

    private void dispatch(NotifyDeliveryPort.Delivery row) {
        if (!deliveries.claim(row.id(), System.currentTimeMillis())) return;
        var scope = scopeOf(row);
        IvcInvoice invoice;
        try {
            invoice = invoice(scope, row.subject().bizNo(), false);
            readyInvoice(invoice);
            documentExpiry(row.subject().bizNo(), row.values().get("exportNo"), row.templateCode(), scope);
        } catch (BizException | PrintFailure unavailable) {
            finish(row, "CANCELLED", "INVOICE_OR_PDF_UNAVAILABLE", null);
            return;
        }
        var mail = mailStub ? null : mailProvider.getIfAvailable();
        if (mail == null) {
            finish(row, "FAILED", "MAIL_CHANNEL_DISABLED", null);
            return;
        }
        Draft draft;
        try {
            draft = draft(row, scope, invoice);
        } catch (PrintFailure unavailable) {
            finish(row, "CANCELLED", "INVOICE_OR_PDF_UNAVAILABLE", null);
            return;
        }
        if (!deliveries.prepare(row.id(), draft.tokenHash(), Map.of("contentHash", draft.contentHash()))) return;
        String recipient = recipient(row);
        try {
            var result = draft.attachment() == null
                    ? mail.send(recipient, draft.subject(), draft.body(), TO_MAIL_LOG, row.operatorNo())
                    : mail.sendAttachment(recipient, draft.subject(), draft.body(), draft.attachment(),
                            TO_MAIL_LOG, row.operatorNo());
            if (result.providerMsgId() == null) finish(row, "UNKNOWN", "SMTP_RECEIPT_MISSING", null);
            else finish(row, "ACCEPTED", null, result.providerMsgId());
        } catch (MailPort.MailException responseUnknown) {
            finish(row, "UNKNOWN", "SMTP_RESULT_UNKNOWN", null);
        }
    }

    private Draft draft(NotifyDeliveryPort.Delivery row, Scope scope, IvcInvoice invoice) {
        var template = row.templateCode();
        boolean detail = documentType(template) == ExportSourceType.INVOICE_DETAIL;
        String subject = detail ? "NearGo 電子發票明細" : "NearGo 電子發票證明聯";
        if (template.equals(PROOF_ATTACHMENT) || template.equals(DETAIL_ATTACHMENT)) {
            byte[] pdf = exports.readVerified(row.values().get("exportNo"), printActor(scope));
            String fiscalNumber = invoice.getFiscalNumber().replaceAll("[^A-Za-z0-9_-]", "_");
            String filename = fiscalNumber + (detail ? "-detail.pdf" : "-proof.pdf");
            String body = detail ? "附件為電子發票交易明細。發票已存入手機條碼載具，交易明細僅供查閱。"
                    : "附件為電子發票證明聯，請下載 PDF 查閱。";
            String hash = PrintHashes.sha256(subject + "\n" + body + "\n" + filename + "\n" + PrintHashes.sha256(pdf));
            return new Draft(subject, body, new Attachment(filename, "application/pdf", pdf), null, hash);
        }
        var bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String intro = detail ? "請開啟下方連結，完成電子郵件驗證後下載發票明細。此檔案僅供查閱，不是電子發票證明聯。"
                : "請開啟下方連結，完成電子郵件驗證後下載發票。";
        String body = intro + "\n\n"
                + origin + PUBLIC_PATH + "#" + token + "\n\n連結有效至發票 PDF 保存期限。";
        return new Draft(subject, body, null, PrintHashes.sha256(token), PrintHashes.sha256(subject + "\n" + body));
    }

    private record Draft(String subject, String body, Attachment attachment, String tokenHash, String contentHash) {}

    private void finish(NotifyDeliveryPort.Delivery row, String status, String failureCode, String messageId) {
        deliveries.finish(row.id(), status, failureCode, messageId, System.currentTimeMillis());
    }

    @Override
    public void challenge(String token, String ip) {
        var row = verifiedLink(token);
        otp.send(new SendCommand(OtpScenes.INVOICE_ARTIFACT_ACCESS, EMAIL, recipient(row), row.notifyNo(),
                "zh-Hant", Map.of(), null), new OtpContext(OtpEntries.INVOICE_ARTIFACT, ip, null));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INVOICE_TX_MANAGER)
    public String download(String token, String code, String ip) {
        var row = verifiedLink(token);
        if (!otp.verifyAndConsume(new VerifyCommand(OtpScenes.INVOICE_ARTIFACT_ACCESS, EMAIL, recipient(row),
                row.notifyNo(), code), new OtpContext(OtpEntries.INVOICE_ARTIFACT, ip, null))) {
            throw BizException.of(ErrorCode.OTP_INVALID);
        }
        var scope = scopeOf(row);
        readyInvoice(invoice(scope, row.subject().bizNo(), true));
        var url = exports.download(row.values().get("exportNo"), printActor(scope)).url();
        deliveries.markOpened(row.id(), System.currentTimeMillis());
        return url.isAbsolute() ? url.toASCIIString() : origin + url;
    }

    private NotifyDeliveryPort.Delivery verifiedLink(String token) {
        var row = deliveries.findByAccessToken(BIZ_TYPE, PrintHashes.sha256(token), Set.of("ACCEPTED", "UNKNOWN"),
                System.currentTimeMillis()).orElseThrow(InvoiceDeliveryServiceImpl::badState);
        var scope = scopeOf(row);
        readyInvoice(invoice(scope, row.subject().bizNo(), false));
        try {
            documentExpiry(row.subject().bizNo(), row.values().get("exportNo"), row.templateCode(), scope);
        } catch (PrintFailure failure) {
            throw badState();
        }
        return row;
    }

    private Instant documentExpiry(String invoiceNo, String exportNo, String template, Scope scope) {
        var source = documentType(template);
        return source == ExportSourceType.INVOICE_PROOF
                ? printing.originalInvoiceProofExpiry(invoiceNo, exportNo, printActor(scope))
                : printing.invoiceDeliveryDocumentExpiry(invoiceNo, exportNo, source, printActor(scope));
    }

    private static ExportSourceType documentType(String template) {
        return switch (template) {
            case PROOF_LINK, PROOF_ATTACHMENT -> ExportSourceType.INVOICE_PROOF;
            case DETAIL_LINK, DETAIL_ATTACHMENT -> ExportSourceType.INVOICE_DETAIL;
            default -> throw badState();
        };
    }

    private static String attachmentTemplate(ExportSourceType source) {
        return source == ExportSourceType.INVOICE_DETAIL ? DETAIL_ATTACHMENT : PROOF_ATTACHMENT;
    }

    private IvcInvoice invoice(Scope scope, String invoiceNo, boolean lock) {
        return InvoiceDocumentServiceImpl.scopedInvoice(invoices, scope, invoiceNo, lock);
    }

    private static void readyInvoice(IvcInvoice invoice) {
        if (!"ISSUED".equals(invoice.getStatus())) throw badState();
    }

    private String recipient(NotifyDeliveryPort.Delivery row) {
        return new String(recipientBytes(row), StandardCharsets.UTF_8);
    }

    /** 收件地址按「这条投递」的归属打开：引用指到别的投递（或别的业务）的密文即拒绝 */
    private byte[] recipientBytes(NotifyDeliveryPort.Delivery row) {
        return vault.open(recipientOwner(row.id()), new SecretRef(row.recipientSecretRef()));
    }

    private void sealRecipient(long deliveryId, byte[] address) {
        deliveries.setRecipientSecretRef(deliveryId, vault.seal(recipientOwner(deliveryId), address).blobId());
    }

    private static KeyOwner recipientOwner(long deliveryId) {
        return new KeyOwner(SecretNamespace.PLATFORM, OWNER_TYPE, deliveryId);
    }

    private static Subject subject(Scope scope, String invoiceNo) {
        return new Subject(scope.tenantNo(), scope.entityNo(), scope.storeNo(), BIZ_TYPE, invoiceNo);
    }

    /** 通知表的收件地址列只有 32 位：放得下就放掩码，放不下截断；完整掩码在消息变量里。 */
    private static String target(String mask) {
        return mask == null || mask.length() <= TARGET_MAX ? mask : mask.substring(0, TARGET_MAX);
    }

    private static String recipientMask(NotifyDeliveryPort.Delivery row) {
        var mask = row.values().get("recipientMask");
        return mask != null ? mask : row.target();
    }


    private static Scope scopeOf(NotifyDeliveryPort.Delivery row) {
        var subject = row.subject();
        return new Scope(subject.tenantNo(), subject.entityNo(), subject.storeNo(), row.operatorNo());
    }

    private static PrintActor printActor(Scope scope) {
        return new PrintActor(scope.tenantNo(), scope.entityNo(), scope.storeNo(), "SYSTEM", scope.actorNo(),
                null, Set.of("SOURCE_INVOICE_READ", "biz:print:export"));
    }

    private static BizException badState() { return BizException.of(ErrorCode.INVOICE_STATE_INVALID); }

    private static Delivery view(NotifyDeliveryPort.Delivery row) {
        var revision = row.values().get("applicationRevisionNo");
        return new Delivery(row.notifyNo(), row.values().get("exportNo"), row.resendOfNo(),
                row.values().get("applicationNo"), revision == null ? null : Integer.valueOf(revision),
                recipientMask(row), row.status(), row.providerMsgId(), row.attributes().get("reason"), row.operatorNo(),
                row.error(), row.createdAt(), time(row.claimedAt()), time(row.sentAt()), time(row.openedAt()),
                documentType(row.templateCode()).name());
    }

    private static LocalDateTime time(Long millis) {
        return millis == null ? null
                : LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }
}

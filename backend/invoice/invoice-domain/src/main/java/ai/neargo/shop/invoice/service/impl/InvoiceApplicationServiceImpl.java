package ai.neargo.shop.invoice.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.invoice.dto.InvoiceApplicationDtos.ApplicationView;
import ai.neargo.shop.invoice.dto.InvoiceApplicationDtos.BuyerView;
import ai.neargo.shop.invoice.dto.InvoiceApplicationDtos.ChangeApplicationStateReq;
import ai.neargo.shop.invoice.dto.InvoiceApplicationDtos.EventView;
import ai.neargo.shop.invoice.dto.InvoiceApplicationDtos.IssueApplicationReq;
import ai.neargo.shop.invoice.dto.InvoiceApplicationDtos.ReviseApplicationReq;
import ai.neargo.shop.invoice.dto.InvoiceApplicationDtos.RevisionView;
import ai.neargo.shop.invoice.dto.InvoiceApplicationDtos.SubmitApplicationReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.BuyerReq;
import ai.neargo.shop.invoice.entity.IvcInvoiceApplication;
import ai.neargo.shop.invoice.entity.IvcInvoiceApplicationRevision;
import ai.neargo.shop.invoice.mapper.InvoiceApplicationMappers.ApplicationMapper;
import ai.neargo.shop.invoice.mapper.InvoiceApplicationMappers.RevisionMapper;
import ai.neargo.shop.invoice.service.InvoiceApplicationService;
import ai.neargo.shop.invoice.service.InvoiceService;
import ai.neargo.shop.print.api.PrintHashes;
import ai.neargo.shop.spi.invoice.InvoicePort.Buyer;
import ai.neargo.shop.spi.invoice.InvoicePort.InvoiceReceipt;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import ai.neargo.shop.spi.invoice.InvoiceSourcePort;
import ai.neargo.shop.spi.invoice.InvoiceSourcePort.InvoiceSource;
import ai.neargo.shop.spi.platform.AuditLogPort;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * 开票申请。
 *
 * <p><b>防重与历史</b>（发票 P1 第十五节，I-S16a）：申请表在发票库（{@code n_service}），
 * 以前另有一张主库事件表兼做防重和历史，新库里没有这张表。现在拆给两样基础能力：
 * <ul>
 *   <li>防重：{@link InvoiceCommandRunner}（回执在基础能力库）。同店同键同动作只执行一次，之后原样返回首次结果；
 *       同键内容不同 → {@code CONFLICT}。</li>
 *   <li>历史：{@link AuditLogPort}，对象 {@code INVOICE_APPLICATION:<申请号>}，结构化内容放在变更后快照里；
 *       审计在业务提交后才写，写失败不影响业务。</li>
 * </ul>
 * 回执丢失（业务已提交、结果没记上）时，各操作仍按业务状态兜底：同来源同买方的重复提交回原申请，已开立的重复开立回原发票。
 */
@Service
public class InvoiceApplicationServiceImpl implements InvoiceApplicationService {

    private static final String SUBMITTED = "SUBMITTED";
    private static final String REJECTED = "REJECTED";
    private static final String CANCELLED = "CANCELLED";
    private static final String ISSUED = "ISSUED";
    static final String ENDPOINT = "invoice.application.";
    static final String AUDIT_ACTION = "INVOICE_APPLICATION_";
    static final String AUDIT_TARGET = "INVOICE_APPLICATION:";

    private final ApplicationMapper applications;
    private final RevisionMapper revisions;
    private final InvoiceCommandRunner commands;
    private final AuditLogPort audit;
    private final InvoiceService invoices;
    private final Map<String, InvoiceSourcePort> sources;
    private final ObjectMapper json;

    public InvoiceApplicationServiceImpl(ApplicationMapper applications, RevisionMapper revisions,
            InvoiceCommandRunner commands, AuditLogPort audit,
            InvoiceService invoices, List<InvoiceSourcePort> sources, ObjectMapper json) {
        this.applications = applications;
        this.revisions = revisions;
        this.commands = commands;
        this.audit = audit;
        this.invoices = invoices;
        this.sources = sources.stream().flatMap(source -> source.sourceTypes().stream()
                .map(type -> Map.entry(type, source))).collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
        this.json = json;
    }

    @Override
    public ApplicationView submit(Scope scope, SubmitApplicationReq request, String key) {
        var command = command("SUBMIT", key, List.of(request.sourceType(), request.sourceNo(), buyer(request.buyer())));
        return once(scope, command, ApplicationView.class, () -> doSubmit(scope, request, command));
    }

    private ApplicationView doSubmit(Scope scope, SubmitApplicationReq request, Command command) {
        var now = now();
        var reserved = new IvcInvoiceApplication();
        reserved.setTenantNo(scope.tenantNo());
        reserved.setEntityNo(scope.entityNo());
        reserved.setStoreNo(scope.storeNo());
        reserved.setApplicationNo(BizKey.next("IVA"));
        reserved.setSourceType(request.sourceType());
        reserved.setSourceNo(request.sourceNo());
        reserved.setCurrentRevision(1);
        reserved.setStatus(SUBMITTED);
        reserved.setCreatedBy(scope.actorNo());
        reserved.setCreatedAt(now);
        applications.reserve(reserved);
        var app = require(scoped(scope).eq("source_type", request.sourceType()).eq("source_no", request.sourceNo())
                .last("FOR UPDATE"));
        if (!reserved.getApplicationNo().equals(app.getApplicationNo())) {
            // 换了键或回执丢失：同一来源、同一买方的重复提交按业务状态回原申请
            if (SUBMITTED.equals(app.getStatus()) && sameBuyer(app, buyer(request.buyer()))) return view(app);
            throw BizException.of(ErrorCode.CONFLICT);
        }
        appendRevision(scope, app, buyer(request.buyer()), now);
        appendEvent(app, command, scope, null, null, now);
        return view(app);
    }

    @Override
    public ApplicationView get(Scope scope, String applicationNo) {
        return view(require(scoped(scope).eq("application_no", applicationNo)));
    }

    @Override
    public PageData<ApplicationView> list(Scope scope, String sourceType, String sourceNo, String status,
            int page, int size) {
        var rows = applications.selectPage(new Page<>(page, size), scoped(scope)
                .eq(sourceType != null, "source_type", sourceType)
                .eq(sourceNo != null, "source_no", sourceNo)
                .eq(status != null, "status", status).orderByDesc("id"));
        return new PageData<>(rows.getRecords().stream().map(InvoiceApplicationServiceImpl::view).toList(),
                rows.getTotal(), page, size);
    }

    @Override
    public List<RevisionView> revisions(Scope scope, String applicationNo) {
        var app = require(scoped(scope).eq("application_no", applicationNo));
        return revisions.selectList(revisionScope(app).orderByAsc("revision_no")).stream()
                .map(InvoiceApplicationServiceImpl::revisionView).toList();
    }

    @Override
    public List<EventView> events(Scope scope, String applicationNo) {
        var app = require(scoped(scope).eq("application_no", applicationNo));
        var entries = new ArrayList<>(audit.byTarget(auditTarget(app.getApplicationNo()), Long.MAX_VALUE, 500));
        Collections.reverse(entries);
        return entries.stream().map(this::eventView).filter(Objects::nonNull).toList();
    }

    @Override
    public ApplicationView revise(Scope scope, String applicationNo, ReviseApplicationReq request, String key) {
        var command = command("REVISE", key, List.of(applicationNo, request.expectedRevision(), buyer(request.buyer()),
                request.changeReason()));
        return once(scope, command, ApplicationView.class, () -> doRevise(scope, applicationNo, request, command));
    }

    private ApplicationView doRevise(Scope scope, String applicationNo, ReviseApplicationReq request, Command command) {
        var app = lock(scope, applicationNo);
        requireRevision(app, request.expectedRevision());
        if (ISSUED.equals(app.getStatus())) throw BizException.of(ErrorCode.INVOICE_STATE_INVALID);
        var from = app.getStatus();
        var now = now();
        app.setCurrentRevision(Math.incrementExact(app.getCurrentRevision()));
        app.setStatus(SUBMITTED);
        app.setRejectReason(null);
        app.setUpdatedBy(scope.actorNo());
        app.setUpdatedAt(now);
        appendRevision(scope, app, buyer(request.buyer()), now);
        applications.updateById(app);
        appendEvent(app, command, scope, from, request.changeReason(), now);
        return view(app);
    }

    @Override
    public ApplicationView reject(Scope scope, String applicationNo, ChangeApplicationStateReq request, String key) {
        return changeState(scope, applicationNo, request, key, "REJECT", REJECTED);
    }

    @Override
    public ApplicationView cancel(Scope scope, String applicationNo, ChangeApplicationStateReq request, String key) {
        return changeState(scope, applicationNo, request, key, "CANCEL", CANCELLED);
    }

    private ApplicationView changeState(Scope scope, String applicationNo, ChangeApplicationStateReq request,
            String key, String action, String target) {
        var command = command(action, key, List.of(applicationNo, request));
        return once(scope, command, ApplicationView.class, () -> {
            var app = lock(scope, applicationNo);
            return doChangeState(scope, app, request, command, target);
        });
    }

    private ApplicationView doChangeState(Scope scope, IvcInvoiceApplication app, ChangeApplicationStateReq request,
            Command command, String target) {
        requireRevision(app, request.expectedRevision());
        if (target.equals(app.getStatus())) return view(app);
        requireSubmitted(app);
        var now = now();
        app.setStatus(target);
        app.setRejectReason(REJECTED.equals(target) ? request.reason() : null);
        app.setOperatorNo(scope.actorNo());
        app.setUpdatedBy(scope.actorNo());
        app.setUpdatedAt(now);
        applications.updateById(app);
        appendEvent(app, command, scope, SUBMITTED, request.reason(), now);
        return view(app);
    }

    @Override
    public InvoiceReceipt issue(Scope scope, String applicationNo, IssueApplicationReq request, String key) {
        var command = command("ISSUE", key, List.of(applicationNo, request));
        return once(scope, command, InvoiceReceipt.class, () -> doIssue(scope, applicationNo, request));
    }

    private InvoiceReceipt doIssue(Scope scope, String applicationNo, IssueApplicationReq request) {
        var app = lock(scope, applicationNo);
        requireRevision(app, request.expectedRevision());
        if (ISSUED.equals(app.getStatus())) return receipt(scope, app.getIssuedInvoiceNo());
        requireSubmitted(app);
        var version = revisions.selectOne(revisionScope(app).eq("revision_no", app.getCurrentRevision()));
        var buyer = new Buyer(version.getBuyerTaxId(), version.getBuyerName(), version.getCarrierType(),
                version.getCarrierId(), version.getDonateCode());
        var result = invoices.issueFromApplication(scope, app.getSourceType(), app.getSourceNo(), buyer,
                applicationNo, version.getRevisionNo(), version.getSourceFingerprint());
        var now = now();
        app.setStatus(ISSUED);
        app.setIssuedInvoiceNo(result.invoiceNo());
        app.setIssuedAt(now);
        app.setOperatorNo(scope.actorNo());
        app.setUpdatedBy(scope.actorNo());
        app.setUpdatedAt(now);
        applications.updateById(app);
        appendEvent(app, "ISSUE", scope, SUBMITTED, null, now);
        return result;
    }

    private InvoiceReceipt receipt(Scope scope, String invoiceNo) {
        var invoice = invoices.get(scope, invoiceNo);
        return new InvoiceReceipt(invoice.invoiceNo(), invoice.regimeCode(), invoice.fiscalNumber(),
                invoice.periodCode(), invoice.randomCode(), invoice.status(), invoice.printMark(), invoice.currency(),
                invoice.totalMinor());
    }

    private void appendRevision(Scope scope, IvcInvoiceApplication app, Buyer buyer, LocalDateTime now) {
        var port = sources.get(app.getSourceType());
        if (port == null) throw BizException.of(ErrorCode.INVOICE_SOURCE_NOT_READY);
        var source = port.load(scope, app.getSourceType(), app.getSourceNo());
        var revision = new IvcInvoiceApplicationRevision();
        revision.setTenantNo(scope.tenantNo());
        revision.setApplicationNo(app.getApplicationNo());
        revision.setRevisionNo(app.getCurrentRevision());
        revision.setBuyerTaxId(buyer.taxId());
        revision.setBuyerName(buyer.name());
        revision.setCarrierType(buyer.carrierType());
        revision.setCarrierId(buyer.carrierId());
        revision.setDonateCode(buyer.donateCode());
        revision.setCurrency(source.currency());
        revision.setSourceAmountMinor(source.totalMinor());
        revision.setSourceFingerprint(sourceFingerprint(json, source));
        revision.setSourceSnapshot(json.writeValueAsString(source));
        revision.setSubmittedBy(scope.actorNo());
        revision.setSubmittedAt(now);
        revisions.insert(revision);
    }

    static String sourceFingerprint(ObjectMapper json, InvoiceSource source) {
        return PrintHashes.sha256(json.writeValueAsString(source));
    }

    private Command command(String action, String key, Object payload) {
        return new Command(action, key, PrintHashes.sha256(json.writeValueAsString(payload)));
    }

    private <T> T once(Scope scope, Command command, Class<T> type, Supplier<T> body) {
        return commands.once(scope, ENDPOINT + command.action(), command.key(), command.payloadHash(), type, body);
    }

    private void appendEvent(IvcInvoiceApplication app, Command command, Scope scope, String from, String reason,
            LocalDateTime now) {
        appendEvent(app, command.action(), scope, from, reason, now);
    }

    /** 申请历史记进统一审计；审计在发票事务提交后才写，回滚不写。 */
    private void appendEvent(IvcInvoiceApplication app, String action, Scope scope, String from, String reason,
            LocalDateTime now) {
        var event = new LinkedHashMap<String, Object>();
        event.put("tenantNo", scope.tenantNo());
        event.put("entityNo", scope.entityNo());
        event.put("storeNo", scope.storeNo());
        event.put("applicationNo", app.getApplicationNo());
        event.put("revisionNo", app.getCurrentRevision());
        event.put("action", action);
        event.put("fromStatus", from);
        event.put("toStatus", app.getStatus());
        event.put("actorNo", scope.actorNo());
        event.put("reason", reason);
        event.put("relatedInvoiceNo", app.getIssuedInvoiceNo());
        event.put("occurredAt", now.toString());
        var detail = "开票申请 " + app.getApplicationNo() + " " + action + "：" + (from == null ? "-" : from) + " → "
                + app.getStatus();
        audit.record(AUDIT_ACTION + action, auditTarget(app.getApplicationNo()), detail, false, null,
                json.writeValueAsString(event));
    }

    private EventView eventView(AuditLogPort.Entry entry) {
        if (entry.afterJson() == null) return null;
        var node = json.readTree(entry.afterJson());
        return new EventView(node.path("revisionNo").asInt(), node.path("action").asString(null),
                text(node, "fromStatus"), text(node, "toStatus"), text(node, "actorNo"), text(node, "reason"),
                text(node, "relatedInvoiceNo"), LocalDateTime.parse(node.path("occurredAt").asString()));
    }

    private static String text(tools.jackson.databind.JsonNode node, String field) {
        var value = node.get(field);
        return value == null || value.isNull() ? null : value.asString();
    }

    static String auditTarget(String applicationNo) {
        return AUDIT_TARGET + applicationNo;
    }

    private boolean sameBuyer(IvcInvoiceApplication app, Buyer buyer) {
        var version = revisions.selectOne(revisionScope(app).eq("revision_no", app.getCurrentRevision()));
        return version != null && Objects.equals(version.getBuyerTaxId(), buyer.taxId())
                && Objects.equals(version.getBuyerName(), buyer.name())
                && Objects.equals(version.getCarrierType(), buyer.carrierType())
                && Objects.equals(version.getCarrierId(), buyer.carrierId())
                && Objects.equals(version.getDonateCode(), buyer.donateCode());
    }

    private IvcInvoiceApplication lock(Scope scope, String applicationNo) {
        return require(scoped(scope).eq("application_no", applicationNo).last("FOR UPDATE"));
    }

    private IvcInvoiceApplication require(QueryWrapper<IvcInvoiceApplication> query) {
        var app = applications.selectOne(query);
        if (app == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return app;
    }

    private static QueryWrapper<IvcInvoiceApplication> scoped(Scope scope) {
        return new QueryWrapper<IvcInvoiceApplication>().eq("tenant_no", scope.tenantNo())
                .eq("entity_no", scope.entityNo()).eq("store_no", scope.storeNo());
    }

    private static QueryWrapper<IvcInvoiceApplicationRevision> revisionScope(IvcInvoiceApplication app) {
        return new QueryWrapper<IvcInvoiceApplicationRevision>().eq("tenant_no", app.getTenantNo())
                .eq("application_no", app.getApplicationNo());
    }

    private static void requireRevision(IvcInvoiceApplication app, int expected) {
        if (app.getCurrentRevision() != expected) throw BizException.of(ErrorCode.CONFLICT);
    }

    private static void requireSubmitted(IvcInvoiceApplication app) {
        if (!SUBMITTED.equals(app.getStatus())) throw BizException.of(ErrorCode.INVOICE_STATE_INVALID);
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }

    private static Buyer buyer(BuyerReq request) {
        return request == null ? Buyer.consumer()
                : new Buyer(request.taxId(), request.name(), request.carrierType(), request.carrierId(), request.donateCode());
    }

    private static ApplicationView view(IvcInvoiceApplication app) {
        return new ApplicationView(app.getApplicationNo(), app.getSourceType(), app.getSourceNo(), app.getCurrentRevision(),
                app.getStatus(), app.getIssuedInvoiceNo(), app.getCreatedAt(), app.getUpdatedAt());
    }

    private static RevisionView revisionView(IvcInvoiceApplicationRevision revision) {
        var carrier = revision.getCarrierId();
        var masked = carrier == null ? null : "••••" + carrier.substring(Math.max(0, carrier.length() - 4));
        var buyer = new BuyerView(revision.getBuyerTaxId(), revision.getBuyerName(), revision.getCarrierType(), masked,
                revision.getDonateCode());
        return new RevisionView(revision.getRevisionNo(), buyer, revision.getCurrency(), revision.getSourceAmountMinor(),
                revision.getSourceFingerprint(), revision.getSubmittedBy(), revision.getSubmittedAt());
    }

    private record Command(String action, String key, String payloadHash) {}
}

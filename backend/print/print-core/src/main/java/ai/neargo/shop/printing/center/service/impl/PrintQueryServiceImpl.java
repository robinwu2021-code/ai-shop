package ai.neargo.shop.printing.center.service.impl;

import ai.neargo.shop.file.export.FileExport;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.FileExportMapper;

import ai.neargo.shop.print.core.persistence.entity.PrnRequest;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RequestMapper;

import static ai.neargo.shop.printing.center.support.PrintSupport.*;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintJobDtos.*;
import ai.neargo.shop.printing.center.layout.*;
import ai.neargo.shop.printing.entity.PrnJob;
import ai.neargo.shop.printing.entity.PrnAttempt;
import ai.neargo.shop.printing.center.persistence.entity.*;
import ai.neargo.shop.printing.mapper.PrintMappers.JobMapper;
import ai.neargo.shop.printing.mapper.PrintMappers.AttemptMapper;
import ai.neargo.shop.printing.center.persistence.mapper.PrintMappers.*;
import ai.neargo.shop.printing.center.support.*;
import ai.neargo.shop.printing.center.template.*;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;

@Service
public class PrintQueryServiceImpl implements PrintQueryService {
    private final ai.neargo.shop.printing.center.source.PrintSourceRegistry sources;
    private final PrintSceneRegistry scenes;
    private final JobMapper jobs;
    private final RequestMapper requests;
    private final PrnBatchMapper batches;
    private final AttemptMapper attempts;
    private final PrnReceiptMapper receipts;
    private final PrnOperationMapper operations;
    private final FileExportMapper exports;
    private final PrintJsonCodec json;

    public PrintQueryServiceImpl(
            JobMapper j,
            RequestMapper r,
            PrnBatchMapper b,
            AttemptMapper a,
            PrnReceiptMapper rc,
            PrnOperationMapper o,
            FileExportMapper e,
            PrintJsonCodec c,
            ai.neargo.shop.printing.center.source.PrintSourceRegistry sources,
            PrintSceneRegistry scenes) {
        this.sources = sources;
        this.scenes = scenes;
        jobs = j;
        requests = r;
        batches = b;
        attempts = a;
        receipts = rc;
        operations = o;
        exports = e;
        json = c;
    }

    private PrnJob job(String no, PrintActor a) {
        var j = jobs.selectOne(PrintSupport.<PrnJob>scoped(scope(a)).eq("job_no", no));
        require(j != null, "print.notFound");
        return j;
    }

    public PrintBatchVO getBatch(String no, PrintActor a) {
        var b = batches.selectOne(PrintSupport.<PrnBatch>scoped(scope(a)).eq("batch_no", no));
        require(b != null, "print.notFound");
        return new PrintBatchVO(
                b.getBatchNo(),
                b.getRequestNo(),
                b.getStatus(),
                b.getExpectedCount(),
                b.getConfirmedCount(),
                b.getUnknownCount(),
                b.getFailedCount(),
                b.getResolvedCount(),
                b.getRevision());
    }

    public PageData<PrintJobVO> listJobs(ListJobsQuery q, PrintActor a) {
        require(a.storeNo().equals(q.storeNo()), "print.forbidden");
        var wrapper =
                PrintSupport.<PrnJob>scoped(scope(a))
                        .eq(q.requestNo() != null, "request_no", q.requestNo())
                        .eq(q.batchNo() != null, "batch_no", q.batchNo())
                        .eq(q.scene() != null, "scene", q.scene())
                        .eq(q.status() != null, "delivery_stage", q.status())
                        .eq(q.jobKind() != null, "job_kind", q.jobKind())
                        .eq(q.printerNo() != null, "printer_no", q.printerNo())
                        .ge(q.from() != null, "created_at", q.from())
                        .le(q.to() != null, "created_at", q.to());
        if (q.orderNo() != null) {
            var refs =
                    requests.selectList(
                            PrintSupport.<PrnRequest>scoped(scope(a))
                                    .and(
                                            w ->
                                                    w.eq("order_no", q.orderNo())
                                                            .or()
                                                            .eq("sub_order_no", q.orderNo()))
                                    .last("LIMIT 1001"));
            require(refs.size() <= 1000, "print.queryRangeTooLarge");
            if (refs.isEmpty())
                return PageData.empty(
                        pageNumber(q.page()), pageSize(q.size()));
            wrapper.in("request_no", refs.stream().map(PrnRequest::getRequestNo).toList());
        }
        var p =
                jobs.selectPage(
                        new Page<>(
                                pageNumber(q.page()),
                                pageSize(q.size())),
                        wrapper.orderByDesc("id"));
        return PageData.of(
                p.getRecords().stream()
                        .map(
                                j ->
                                        view(
                                                j,
                                                a,
                                                requests.selectOne(
                                                        PrintSupport.<PrnRequest>scoped(scope(a))
                                                                .eq(
                                                                        "request_no",
                                                                        j.getRequestNo()))))
                        .toList(),
                p.getTotal(),
                p.getCurrent(),
                p.getSize());
    }

    public InvoiceProofHistory invoiceProofHistory(String invoiceNo, Integer page, Integer size, PrintActor actor) {
        var scope = scope(actor);
        access(scope, actor, PrintSourceDataScopes.required("INVOICE"));
        var proofRequests = requests.selectList(PrintSupport.<PrnRequest>scoped(scope)
                .eq("biz_type", "INVOICE").eq("biz_no", invoiceNo).eq("scene", "INVOICE_PROOF")
                .orderByDesc("id"));
        int current = pageNumber(page);
        int limit = pageSize(size);
        if (proofRequests.isEmpty()) {
            return new InvoiceProofHistory(List.of(), PageData.empty(current, limit));
        }
        var byRequest = new HashMap<String, PrnRequest>();
        proofRequests.forEach(r -> byRequest.put(r.getRequestNo(), r));
        var proofJobs = jobs.selectPage(new Page<>(current, limit), PrintSupport.<PrnJob>scoped(scope)
                .in("request_no", byRequest.keySet()).orderByDesc("id"));
        var byJob = new HashMap<String, FileExport>();
        if (!proofJobs.getRecords().isEmpty() && actor.dataScopes().contains("biz:print:export")) {
            var jobNos = proofJobs.getRecords().stream().map(PrnJob::getJobNo).toList();
            exports.selectList(PrintSupport.<FileExport>scoped(scope).eq("module", "PRINT")
                    .eq("source_type", "JOB").eq("created_by", PrintExportFacade.INVOICE_PROOF_ARCHIVE_ACTOR)
                    .in("source_no", jobNos)).forEach(e -> byJob.put(e.getSourceNo(), e));
        }
        var records = proofJobs.getRecords().stream().map(j -> {
            var e = byJob.get(j.getJobNo());
            var archive = e == null ? null : new InvoiceProofArchive(e.getExportNo(),
                    e.getExpiresAt().isAfter(now()) ? e.getStatus() : "EXPIRED",
                    e.getContentHash(), json.read(j.getLayoutSnapshot(), PrintLayout.class).pageWidthMm().intValueExact(),
                    instant(e.getReadyAt()), instant(e.getExpiresAt()), instant(e.getObjectDeletedAt()));
            return new InvoiceProofJob(view(j, actor, byRequest.get(j.getRequestNo())), j.getCurrentAttemptNo(),
                    j.getReprintReason(), archive);
        }).toList();
        return new InvoiceProofHistory(proofRequests.stream().map(PrintViews::request).toList(),
                PageData.of(records, proofJobs.getTotal(), proofJobs.getCurrent(), proofJobs.getSize()));
    }

    public Instant originalInvoiceProofExpiry(String invoiceNo, String exportNo, PrintActor actor) {
        var scope = scope(actor);
        access(scope, actor, Set.of("SOURCE_INVOICE_READ", "biz:print:export"));
        var archive = exports.selectOne(PrintSupport.<FileExport>scoped(scope).eq("module", "PRINT")
                .eq("export_no", exportNo)
                .eq("status", "READY").gt("expires_at", now()).isNull("object_deleted_at"));
        require(archive != null, "print.exportNotReady");
        if (ExportSourceType.INVOICE_PROOF.name().equals(archive.getSourceType())) {
            requireInvoiceDocument(invoiceNo, archive, ExportSourceType.INVOICE_PROOF, actor);
            return instant(archive.getExpiresAt());
        }
        require("JOB".equals(archive.getSourceType())
                        && PrintExportFacade.INVOICE_PROOF_ARCHIVE_ACTOR.equals(archive.getCreatedBy()),
                "print.exportNotReady");
        var job = jobs.selectOne(PrintSupport.<PrnJob>scoped(scope).eq("job_no", archive.getSourceNo())
                .eq("scene", "INVOICE_PROOF").eq("job_kind", "INITIAL"));
        require(job != null && requests.selectCount(PrintSupport.<PrnRequest>scoped(scope)
                .eq("request_no", job.getRequestNo()).eq("biz_type", "INVOICE").eq("biz_no", invoiceNo)) == 1,
                "print.sourceUnavailable");
        return instant(archive.getExpiresAt());
    }

    public Instant invoiceDeliveryDocumentExpiry(String invoiceNo, String exportNo, ExportSourceType type,
            PrintActor actor) {
        var scope = scope(actor);
        access(scope, actor, Set.of("SOURCE_INVOICE_READ", "biz:print:export"));
        var archive = exports.selectOne(PrintSupport.<FileExport>scoped(scope).eq("module", "PRINT")
                .eq("export_no", exportNo).eq("source_type", type.name()).eq("source_no", invoiceNo)
                .eq("status", "READY").gt("expires_at", now()).isNull("object_deleted_at"));
        require(archive != null, "print.exportNotReady");
        requireInvoiceDocument(invoiceNo, archive, type, actor);
        return instant(archive.getExpiresAt());
    }

    private void requireInvoiceDocument(String invoiceNo, FileExport archive, ExportSourceType type,
            PrintActor actor) {
        require(type.isInvoiceDocument() && type.name().equals(archive.getSourceType())
                && invoiceNo.equals(archive.getSourceNo()), "print.sourceUnavailable");
        var scope = scope(actor);
        var required = json.read(archive.getRequiredDataScopes(), String[].class);
        access(scope, actor, Set.of(required));
        var provenance = json.read(archive.getSourceSnapshot(), PdfRenderInput.class).invoiceDocument();
        var port = sources.require("INVOICE");
        var fact = port.resolveReference(new PrintSourceReference("INVOICE", invoiceNo, invoiceNo, null,
                type.name()), scope);
        require(provenance != null && fact.equals(provenance.fact()) && port.executionGuard(fact).allowed(),
                "print.sourceUnavailable");
    }

    public PrintJobView getJob(PrintJobRef ref, PrintActor a) {
        access(new PrintScope(ref.tenantNo(), ref.entityNo(), ref.storeNo()), a, Set.of());
        var j = job(ref.jobNo(), a);
        return new PrintJobView(
                view(
                        j,
                        a,
                        requests.selectOne(
                                PrintSupport.<PrnRequest>scoped(scope(a))
                                        .eq("request_no", j.getRequestNo()))),
                j.getCurrentAttemptNo(),
                j.getResultEvidence(),
                j.getLastErrorCode(),
                instant(j.getConfirmedAt()));
    }

    public PageData<PrintAttemptVO> listAttempts(String no, ListAttemptsQuery q, PrintActor a) {
        job(no, a);
        var p =
                attempts.selectPage(
                        new Page<>(
                                pageNumber(q.page()),
                                pageSize(q.size())),
                        PrintSupport.<PrnAttempt>owned(scope(a))
                                .eq("job_no", no)
                                .orderByDesc("id"));
        return PageData.of(
                p.getRecords().stream()
                        .map(
                                v ->
                                        new PrintAttemptVO(
                                                v.getAttemptNo(),
                                                v.getJobNo(),
                                                v.getStatus(),
                                                v.getProviderJobId(),
                                                v.getFenceEpoch()==null?0:v.getFenceEpoch(),
                                                instant(v.getSubmittedAt()),
                                                instant(v.getFinishedAt())))
                        .toList(),
                p.getTotal(),
                p.getCurrent(),
                p.getSize());
    }

    public PageData<PrintReceiptVO> listReceipts(String no, ListReceiptsQuery q, PrintActor a) {
        job(no, a);
        var ids =
                attempts
                        .selectList(PrintSupport.<PrnAttempt>owned(scope(a)).eq("job_no", no))
                        .stream()
                        .map(PrnAttempt::getAttemptNo)
                        .toList();
        if (ids.isEmpty()) return PageData.empty(1, 20);
        var p =
                receipts.selectPage(
                        new Page<>(
                                pageNumber(q.page()),
                                pageSize(q.size())),
                        PrintSupport.<PrnReceipt>owned(scope(a))
                                .in("attempt_no", ids)
                                .orderByDesc("id"));
        return PageData.of(
                p.getRecords().stream()
                        .map(
                                v ->
                                        new PrintReceiptVO(
                                                v.getReceiptNo(),
                                                v.getAttemptNo(),
                                                v.getReportedStatus(),
                                                v.getEvidenceLevel(),
                                                v.getStatus(),
                                                instant(v.getReceivedAt())))
                        .toList(),
                p.getTotal(),
                p.getCurrent(),
                p.getSize());
    }

    public DocumentPreviewVO getDocument(String no, PrintActor a) {
        var j = job(no, a);
        require(j.getRichDocumentSnapshot()!=null, "print.legacyDocumentFormat");
        var doc = json.read(j.getRichDocumentSnapshot(), PrintDocument.class);
        access(scope(a), a, doc.requiredDataScopes());
        return new DocumentPreviewVO(
                no, doc, json.read(j.getLayoutSnapshot(), PrintLayout.class), j.getDocumentHash());
    }

    public OrderPrintSummaryVO getOrderSummary(String no, GetOrderSummaryQuery q, PrintActor a) {
        require(a.storeNo().equals(q.storeNo()), "print.forbidden");
        var req =
                requests.selectList(
                        PrintSupport.<PrnRequest>scoped(scope(a))
                                .and(w -> w.eq("order_no", no).or().eq("sub_order_no", no))
                                .last("LIMIT 1001")).stream()
                        .filter(row -> a.dataScopes().containsAll(PrintSourceDataScopes.requiredForScene(row.getScene())))
                        .toList();
        require(req.size() <= 1000, "print.queryRangeTooLarge");
        var list =
                req.isEmpty()
                        ? List.<PrnJob>of()
                        : jobs.selectList(
                                PrintSupport.<PrnJob>scoped(scope(a))
                                        .in(
                                                "request_no",
                                                req.stream().map(PrnRequest::getRequestNo).toList())
                                        .last("LIMIT 10001"));
        require(list.size() <= 10000, "print.queryRangeTooLarge");
        var originals =
                list.stream()
                        .filter(j -> "INITIAL".equals(j.getJobKind()) && j.getRequired() == 1)
                        .toList();
        String state =
                req.stream().anyMatch(r -> "BLOCKED".equals(r.getStatus()))
                        ? "BLOCKED"
                        : req.stream().anyMatch(r -> "PENDING".equals(r.getStatus()))
                                ? "PENDING"
                                : originals.isEmpty() ? "NO_PRINT_REQUIRED" : "GENERATED";
        var batchNos = list.stream().map(PrnJob::getBatchNo).distinct().toList();
        var jobNos = list.stream().map(PrnJob::getJobNo).toList();
        var ex =
                jobNos.isEmpty()
                        ? List.<FileExport>of()
                        : exports.selectList(
                                PrintSupport.<FileExport>scoped(scope(a)).eq("module", "PRINT")
                                        .and(
                                                w ->
                                                        w.in("source_no", jobNos)
                                                                .or()
                                                                .in("source_no", batchNos))
                                        .orderByDesc("id"));
        var latest = ex.isEmpty() ? null : ex.getFirst();
        return new OrderPrintSummaryVO(
                state,
                originals.size(),
                originals.stream().filter(j -> "COMPLETED".equals(j.getStatus())).count(),
                originals.stream().filter(j -> "RESOLVED".equals(j.getResolutionStatus())).count(),
                originals.stream().filter(j -> "UNKNOWN".equals(j.getStatus())).count(),
                originals.stream().filter(j -> "FAILED".equals(j.getStatus())).count(),
                ex.size(),
                latest == null ? null : latest.getExportNo(),
                latest == null ? null : latest.getStatus(),
                Instant.now(),
                sources.referencesByOrder(scope(a), no).stream()
                        .filter(ref -> a.dataScopes().containsAll(PrintSourceDataScopes.required(ref.sourceType())))
                        .toList());
    }

    public PrintOperation getOperation(String no, PrintActor a) {
        var o =
                operations.selectOne(
                        PrintSupport.<PrnOperation>scoped(scope(a)).eq("operation_no", no));
        require(o != null, "print.notFound");
        require(
                (a.actorType().equals(o.getActorType()) && a.actorNo().equals(o.getActorNo()))
                        || a.dataScopes().contains("biz:print:resolve")
                        || (a.actorType().equals("OPS")
                                && a.dataScopes().contains("ops:print:read")),
                "print.forbidden");
        return json.read(o.getResultRef(), PrintOperation.class);
    }

    private PrintJobVO view(PrnJob j, PrintActor a, PrnRequest request) {
        return PrintViews.job(j, a, request,
                request == null || request.getScene() == null || scenes.extraCopiesAllowed(request.getScene()));
    }
}

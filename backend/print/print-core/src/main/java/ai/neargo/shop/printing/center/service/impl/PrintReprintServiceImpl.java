package ai.neargo.shop.printing.center.service.impl;

import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.print.core.persistence.entity.PrnRequest;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RequestMapper;

import static ai.neargo.shop.printing.center.support.PrintSupport.*;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintJobDtos.*;
import ai.neargo.shop.printing.center.layout.*;
import ai.neargo.shop.printing.center.operation.PrintOperationService;
import ai.neargo.shop.print.core.persistence.entity.PrnJob;
import ai.neargo.shop.print.core.persistence.entity.*;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.JobMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.*;
import ai.neargo.shop.printing.center.source.PrintSourceRegistry;
import ai.neargo.shop.printing.center.support.*;
import ai.neargo.shop.printing.center.template.*;

import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;

@Service
public class PrintReprintServiceImpl implements PrintReprintService {
    private final JobMapper jobs;
    private final BatchMapper batches;
    private final PrinterMapper printers;
    private final PrintOperationService ops;
    private final PrintJsonCodec json;
    private final PrintSystemSlotPolicy slots;
    private final PrintSceneRegistry scenes;
    private final RequestMapper requests;
    private final PrintSourceRegistry sources;
    private final PrintExportFacade exports;

    public PrintReprintServiceImpl(
            JobMapper j,
            BatchMapper b,
            PrinterMapper p,
            PrintOperationService o,
            PrintJsonCodec c,
            PrintSystemSlotPolicy s,
            PrintSceneRegistry sc,
            RequestMapper requests,
            PrintSourceRegistry sources,
            PrintExportFacade exports) {
        jobs = j;
        batches = b;
        printers = p;
        ops = o;
        json = c;
        slots = s;
        scenes = sc;
        this.requests = requests;
        this.sources = sources;
        this.exports = exports;
    }

    public PrintOperation reprint(String no, ReprintReq r, PrintActor a) {
        return ops.execute(
                a,
                "REPRINT",
                json.freeze(Map.of("no", no, "request", r)).sha256(),
                () ->
                        createCopies(
                                List.of(new JobRevision(no, r.expectedRevision())),
                                r.targetPrinterNo(),
                                1,
                                r.reason(),
                                r.riskAcknowledged(),
                                false,
                                a));
    }

    public PrintOperation batchReprint(BatchReprintReq r, PrintActor a) {
        return ops.execute(
                a,
                "BATCH_REPRINT",
                json.freeze(r).sha256(),
                () -> {
                    require(a.storeNo().equals(r.storeNo()), "print.forbidden");
                    return createCopies(
                            r.jobs(),
                            r.targetPrinterNo(),
                            1,
                            r.reason(),
                            r.riskAcknowledged(),
                            false,
                            a);
                });
    }

    public PrintOperation extraCopies(String no, ExtraCopiesReq r, PrintActor a) {
        return ops.execute(
                a,
                "EXTRA_COPIES",
                json.freeze(Map.of("no", no, "request", r)).sha256(),
                () -> {
                    require(
                            r.copies() != null && r.copies() >= 1 && r.copies() <= 10,
                            "print.copyLimit");
                    return createCopies(
                            List.of(new JobRevision(no, r.expectedRevision())),
                            r.targetPrinterNo(),
                            r.copies(),
                            r.reason(),
                            false,
                            true,
                            a);
                });
    }

    private PrintOperation createCopies(
            List<JobRevision> refs,
            String target,
            int copies,
            String reason,
            boolean risk,
            boolean extra,
            PrintActor a) {
        require(
                !refs.isEmpty()
                        && refs.size() <= 50
                        && refs.stream().map(JobRevision::jobNo).distinct().count() == refs.size(),
                "print.copyLimit");
        var scope = scope(a);
        var batchByRequest = new LinkedHashMap<String, PrnBatch>();
        var created = new ArrayList<String>();
        var mappings = new LinkedHashMap<String, List<String>>();
        boolean duplicateRisk = false;
        for (var ref : refs.stream().sorted(Comparator.comparing(JobRevision::jobNo)).toList()) {
            var source =
                    jobs.selectOne(
                            PrintSupport.<PrnJob>scoped(scope)
                                    .eq("job_no", ref.jobNo())
                                    .last("FOR UPDATE"));
            revision(source, ref.expectedRevision());
            require(
                    extra
                            ? "COMPLETED".equals(source.getDeliveryStage())
                            : Set.of("COMPLETED", "FAILED", "UNKNOWN").contains(source.getDeliveryStage()),
                    "print.reprintNotAllowed");
            if ("UNKNOWN".equals(source.getDeliveryStage())) {
                require(
                        risk && a.dataScopes().contains("biz:print:resolve"),
                        "print.duplicateRiskAcknowledgementRequired");
                duplicateRisk = true;
            }
            var active =
                    jobs.selectCount(
                            PrintSupport.<PrnJob>scoped(scope)
                                    .eq("root_job_no", source.getRootJobNo())
                                    .eq("job_kind", "REPRINT")
                                    .in(
                                            "delivery_stage",
                                            List.of(
                                                    "PENDING",
                                                    "DISPATCHING",
                                                    "ACCEPTED",
                                                    "PRINTING",
                                                    "RETRY_WAIT",
                                                    "UNKNOWN")));
            require(extra || active == 0, "print.reprintInProgress");
            String printerNo = target == null ? source.getPrinterNo() : target;
            var printer =
                    printers.selectOne(
                            PrintSupport.<PrnPrinter>scoped(scope).eq("printer_no", printerNo));
            require(
                    printer != null && !"RETIRED".equals(printer.getStatus()),
                    "print.printerUnavailable");
            require(source.getRichDocumentSnapshot()!=null,"print.legacyDocumentFormat");
            var originalLayout = json.read(source.getLayoutSnapshot(), PrintLayout.class);
            require(
                    originalLayout.pageWidthMm().intValueExact() == printer.getPaperWidthMm(),
                    "print.paperMismatch");
            var document = json.read(source.getRichDocumentSnapshot(), PrintDocument.class);
            require(!extra || scenes.extraCopiesAllowed(document.scene()), "print.extraCopiesNotAllowed");
            access(scope, a, document.requiredDataScopes());
            boolean invoiceDocument = document.scene().startsWith("INVOICE_");
            if (invoiceDocument) {
                var request = requests.selectOne(PrintSupport.<PrnRequest>scoped(scope)
                        .eq("request_no", source.getRequestNo()));
                var fact = json.read(request.getSourceRef(), PrintFactRef.class);
                require(sources.require(fact.sourceType()).executionGuard(fact).allowed(),
                        "print.sourceExecutionHeld");
            }
            var batch = batchByRequest.get(source.getRequestNo());
            if (batch == null) {
                batch = init(new PrnBatch(), scope);
                batch.setBatchNo(no("PB"));
                batch.setRequestNo(source.getRequestNo());
                batch.setStoreNo(a.storeNo());
                batch.setBatchKind(extra ? "EXTRA" : "REPRINT");
                batch.setGenerationKey(no("CP"));
                batch.setParentBatchNo(source.getBatchNo());
                batch.setStatus("PENDING");
                batch.setExpectedCount(0);
                batch.setConfirmedCount(0);
                batch.setFailedCount(0);
                batch.setUnknownCount(0);
                batch.setCancelledCount(0);
                batch.setResolvedCount(0);
                batch.setResolvedStatus("OPEN");
                batch.setRequestedBy(a.actorNo());
                batch.setCreatedBy(a.actorNo());
                batch.setUpdatedBy(a.actorNo());
                batches.insert(batch);
                batchByRequest.put(source.getRequestNo(), batch);
            }
            var resultNos = new ArrayList<String>();
            for (int copy = 1; copy <= copies; copy++) {
                var j = json.read(json.write(source), PrnJob.class);
                j.setId(null);
                j.setVersion(0L);
                j.setJobNo(no("PJ"));
                j.setBatchNo(batch.getBatchNo());
                j.setPrinterNo(printerNo);
                j.setTargetKey(printerNo);
                j.setParentJobNo(source.getJobNo());
                j.setJobKind(extra ? "EXTRA" : "REPRINT");
                j.setReprintReason(reason);
                j.setCopyIndex(copy);
                PrintSupport.stage(j, "PENDING");
                j.setResolutionStatus("OPEN");
                j.setReplacementJobNo(null);
                j.setCurrentAttemptNo(null);
                j.setResultEvidence(null);
                j.setConfirmedAt(null);
                j.setFinishedAt(null);
                j.setCancelRequestedAt(null);
                j.setLastErrorCode(null);
                j.setLastErrorSummary(null);
                j.setRetryCount(0);
                j.setNextRetryAt(null);
                j.setDeadlineAt(UtcTime.now().plusMinutes(10));
                init(j, scope);
                var warnings = new HashSet<>(document.systemSlots().warnings());
                warnings.add(extra ? "加印副本" : "补打副本");
                if (duplicateRisk) warnings.add("原票结果未明，存在重复出纸风险");
                var marks =
                        new SystemPrintSlots(
                                j.getJobNo(),
                                PrintJobKind.valueOf(j.getJobKind()),
                                copy,
                                Instant.now(),
                                source.getRootJobNo(),
                                reason,
                                warnings,
                                new OriginalTicketState(
                                        source.getJobNo(),
                                        source.getVersion(),
                                        PrintJobStatus.valueOf(source.getDeliveryStage()),
                                        Instant.now()));
                var newDoc =
                        new PrintDocument(
                                document.documentKey(),
                                document.scene(),
                                document.payloadSchemaVersion(),
                                document.businessData(),
                                marks,
                                document.requiredDataScopes());
                j.setRichDocumentSnapshot(json.write(newDoc));
                j.setDocumentHash(json.freeze(newDoc).sha256());
                j.setLayoutSnapshot(json.write(slots.instantiateCopy(originalLayout, marks)));
                long runtimeSequence = PrinterRuntimeRows.nextSequence(printers, scope, printerNo);
                j.setPrinterSequence(runtimeSequence);
                j.setRouteSnapshot(
                        json.write(
                                Map.of("printerNo", printerNo, "copiedFrom", source.getJobNo())));
                ai.neargo.shop.printing.service.PreparedPrintJobs.initialize(j);
                jobs.insert(j);
                if ("INVOICE_PROOF".equals(document.scene())) {
                    exports.archiveInvoiceProof(j.getJobNo(), j.getVersion(), a);
                }
                created.add(j.getJobNo());
                resultNos.add(j.getJobNo());
                batch.setExpectedCount(batch.getExpectedCount() + j.getRequired());
            }
            mappings.put(source.getJobNo(), resultNos);
        }
        for (var b : batchByRequest.values()) {
            b.setUpdatedAt(UtcTime.now());
            b.setUpdatedBy(a.actorNo());
            updated(batches.updateById(b));
        }
        var batchNos = batchByRequest.values().stream().map(PrnBatch::getBatchNo).toList();
        return succeeded(
                extra ? "EXTRA_COPIES" : "REPRINT",
                "BATCH",
                batchNos.getFirst(),
                json.freeze(
                        Map.of(
                                "batchNos",
                                batchNos,
                                "jobNos",
                                created,
                                "sourceJobs",
                                mappings,
                                "duplicateRisk",
                                duplicateRisk)));
    }
}

package ai.neargo.shop.printing.center.service.impl;

import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.print.core.persistence.entity.PrnRequest;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RequestMapper;

import ai.neargo.shop.common.config.ModuleDataSources;
import static ai.neargo.shop.printing.center.support.PrintSupport.*;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintJobDtos.*;
import ai.neargo.shop.printing.center.dispatch.*;
import ai.neargo.shop.printing.center.layout.*;
import ai.neargo.shop.printing.center.operation.PrintOperationService;
import ai.neargo.shop.print.core.persistence.entity.PrnJob;
import ai.neargo.shop.print.core.persistence.entity.PrnAttempt;
import ai.neargo.shop.print.core.persistence.entity.*;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.JobMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.AttemptMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.*;
import ai.neargo.shop.printing.center.source.PrintSourceRegistry;
import ai.neargo.shop.printing.center.support.*;
import ai.neargo.shop.printing.center.template.*;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;

@Service
public class PrintJobCommandServiceImpl implements PrintJobCommandService {
    private final JobMapper jobs;
    private final AttemptMapper attempts;
    private final RequestMapper requests;
    private final PrinterMapper printers;
    private final PrintOperationService ops;
    private final PrintReceiptService receipts;
    private final PrinterLeaseService leases;
    private final PrintSourceRegistry sources;
    private final PrintJsonCodec json;

    private final ai.neargo.shop.printing.center.monitor.PrintAlertNotifier alerts;

    public PrintJobCommandServiceImpl(
            JobMapper j,
            AttemptMapper a,
            RequestMapper r,
            PrinterMapper p,
            PrintOperationService o,
            PrintReceiptService rc,
            PrinterLeaseService l,
            PrintSourceRegistry s,
            PrintJsonCodec c,
            ai.neargo.shop.printing.center.monitor.PrintAlertNotifier n) {
        alerts = n;
        jobs = j;
        attempts = a;
        requests = r;
        printers = p;
        ops = o;
        receipts = rc;
        leases = l;
        sources = s;
        json = c;
    }

    private PrnJob job(String no, Long revision, PrintActor a) {
        var j =
                jobs.selectOne(
                        PrintSupport.<PrnJob>scoped(scope(a)).eq("job_no", no).last("FOR UPDATE"));
        revision(j, revision);
        require(j.getRequestNo()!=null,"print.legacyDocumentFormat");
        return j;
    }

    private PrnAttempt attempt(PrnJob j, PrintActor a) {
        var at =
                attempts.selectOne(
                        PrintSupport.<PrnAttempt>owned(scope(a))
                                .eq("attempt_no", j.getCurrentAttemptNo()));
        require(at != null, "print.attemptNotFound");
        return at;
    }

    private void save(PrnJob j) {

        j.setUpdatedAt(UtcTime.now());
        jobs.updateById(j);
    }

    private void reason(String r) {
        require(r != null && !r.isBlank() && r.length() <= 200, "print.reasonRequired");
    }

    private void evidence(String r) {
        require(r != null && r.matches("[A-Za-z0-9_:-]{4,128}"), "print.evidenceReferenceRequired");
    }

    public PrintOperation retryJob(String no, RetryJobReq r, PrintActor a) {
        return ops.execute(
                a,
                "RETRY_JOB",
                json.freeze(Map.of("no", no, "request", r)).sha256(),
                () -> {
                    reason(r.reason());
                    var j = job(no, r.expectedRevision(), a);
                    require(
                            "RETRY_WAIT".equals(j.getDeliveryStage())
                                    && j.getRetryCount() <= j.getMaxRetryCount(),
                            "print.jobNotRetryable");
                    var at = attempt(j, a);
                    var details =
                            json.tree(at.getResultSummary() == null ? "{}" : at.getResultSummary());
                    require(
                            "FAILED".equals(at.getStatus())
                                    && details.path("queueTerminated").asBoolean()
                                    && !details.path("partialOutput").asBoolean(),
                            "print.notAcceptedEvidenceRequired");
                    j.setNextRetryAt(UtcTime.now());
                    save(j);
                    return succeeded("RETRY_JOB", "JOB", no, json.freeze(Map.of("jobNo", no)));
                });
    }

    public PrintOperation cancelJob(String no, CancelJobReq r, PrintActor a) {
        return ops.execute(
                a,
                "CANCEL_JOB",
                json.freeze(Map.of("no", no, "request", r)).sha256(),
                () -> {
                    reason(r.reason());
                    var j = job(no, r.expectedRevision(), a);
                    require(
                            !Set.of("COMPLETED", "FAILED", "CANCELLED").contains(j.getDeliveryStage()),
                            "print.jobTerminal");
                    if (Set.of("PENDING", "RETRY_WAIT", "STALE").contains(j.getDeliveryStage())) {
                        PrintSupport.stage(j, "CANCELLED");
                        j.setCancelRequestedAt(UtcTime.now());
                        j.setFinishedAt(UtcTime.now());
                        save(j);
                        receipts.refreshBatchProjection(scope(a), j.getBatchNo());
                        return succeeded("CANCEL_JOB", "JOB", no, json.freeze(Map.of("jobNo", no)));
                    }
                    require(a.dataScopes().contains("biz:print:resolve"), "print.forbidden");
                    // 命令由状态推出（P3）：代理在心跳里看到取消，提交前停下或回报 CANCELLED
                    j.setCancelRequestedAt(UtcTime.now());
                    save(j);
                    return succeeded("CANCEL_JOB", "JOB", no, json.freeze(Map.of("jobNo", no)));
                });
    }

    public PrintOperation queryResult(String no, QueryResultReq r, PrintActor a) {
        return ops.execute(
                a,
                "QUERY_PRINT_RESULT",
                json.freeze(Map.of("no", no, "request", r)).sha256(),
                () -> {
                    var j = job(no, r.expectedRevision(), a);
                    var at = attempt(j, a);
                    at.setNextQueryAt(UtcTime.now());

                    at.setUpdatedAt(UtcTime.now());
                    attempts.updateById(at);
                    return succeeded(
                            "QUERY_PRINT_RESULT",
                            "JOB",
                            no,
                            json.freeze(Map.of("scheduled", true, "jobNo", no)));
                });
    }

    public PrintOperation confirmManually(String no, ConfirmManuallyReq r, PrintActor a) {
        return ops.execute(
                a,
                "CONFIRM_PRINT_MANUALLY",
                json.freeze(Map.of("no", no, "request", r)).sha256(),
                () -> {
                    reason(r.reason());
                    evidence(r.evidenceRef());
                    var j = job(no, r.expectedRevision(), a);
                    require(
                            !Set.of("COMPLETED", "FAILED", "CANCELLED").contains(j.getDeliveryStage()),
                            "print.jobTerminal");
                    var at = attempt(j, a);
                    require(
                            Set.of("PRINTED", "NOT_ACCEPTED").contains(r.outcome()),
                            "print.invalidOutcome");
                    require(
                            r.outcome().equals("PRINTED") || r.queueTerminatedConfirmed(),
                            "print.queueTerminationRequired");
                    var details =
                            json.freeze(
                                    Map.of(
                                            "queueTerminated",
                                            true,
                                            "partialOutput",
                                            false,
                                            "evidenceRef",
                                            r.evidenceRef(),
                                            "operator",
                                            a.actorNo()));
                    var ack =
                            receipts.ingest(
                                    new VerifiedPrintReceipt(
                                            scope(a),
                                            "MANUAL:" + a.actorNo(),
                                            a.idempotencyKey(),
                                            at.getAttemptNo(),
                                            r.outcome().equals("PRINTED")
                                                    ? ObservedPrintStatus.CONFIRMED
                                                    : ObservedPrintStatus.NOT_ACCEPTED,
                                            r.outcome().equals("PRINTED")
                                                    ? PrintEvidenceLevel.MANUAL_CONFIRMED
                                                    : PrintEvidenceLevel.NONE,
                                            null,
                                            Instant.now(),
                                            details));
                    receipts.applyNow(scope(a), ack.receiptNo());
                    return succeeded(
                            "CONFIRM_PRINT_MANUALLY",
                            "JOB",
                            no,
                            json.freeze(Map.of("jobNo", no, "evidenceRef", r.evidenceRef())));
                });
    }

    public PrintOperation releaseStale(String no, ReleaseStaleReq r, PrintActor a) {
        return ops.execute(
                a,
                "RELEASE_STALE",
                json.freeze(Map.of("no", no, "request", r)).sha256(),
                () -> {
                    reason(r.reason());
                    var j = job(no, r.expectedRevision(), a);
                    require("STALE".equals(j.getDeliveryStage()), "print.jobNotStale");
                    var req =
                            requests.selectOne(
                                    PrintSupport.<PrnRequest>scoped(scope(a))
                                            .eq("request_no", j.getRequestNo()));
                    require(req != null, "print.requestMissing");
                    var ref = json.read(req.getSourceRef(), PrintFactRef.class);
                    var guard = sources.require(ref.sourceType()).executionGuard(ref);
                    require(guard.allowed(), "print.sourceExecutionHeld");
                    // 可不填：任务接口不返回来源版本，页面只要来源现在还允许打就放行；填了仍要对得上
                    require(
                            r.expectedSourceRevision() == null
                                    || r.expectedSourceRevision().equals(guard.currentBizRevision()),
                            "print.sourceRevisionConflict");
                    PrintSupport.stage(j, "PENDING");
                    j.setDeadlineAt(UtcTime.now().plusMinutes(10));
                    j.setFinishedAt(null);
                    save(j);
                    return succeeded("RELEASE_STALE", "JOB", no, json.freeze(Map.of("jobNo", no)));
                });
    }

    public PrintOperation resolveDeviceUncertainty(
            String no, ResolveDeviceUncertaintyReq r, PrintActor a) {
        return ops.execute(
                a,
                "RESOLVE_DEVICE_UNCERTAINTY",
                json.freeze(Map.of("no", no, "request", r)).sha256(),
                () -> {
                    reason(r.reason());
                    evidence(r.evidenceRef());
                    require(
                            r.oldExecutorStopped() && "CONFIRM_QUEUE_TERMINATED".equals(r.action()),
                            "print.queueTerminationRequired");
                    // 锁序：打印机行（含运行态）→ 任务
                    var runtime =
                            printers.selectOne(
                                    PrintSupport.<PrnPrinter>scoped(scope(a))
                                            .eq("printer_no", no)
                                            .last("FOR UPDATE"));
                    require(runtime != null, "print.notFound");
                    revision(runtime, r.expectedRevision());
                    require(
                            r.activeAttemptNo() != null
                                    && r.activeAttemptNo().equals(runtime.getActiveAttemptNo()),
                            "print.attemptMismatch");
                    var j =
                            jobs.selectOne(
                                    PrintSupport.<PrnJob>scoped(scope(a))
                                            .eq("job_no", runtime.getActiveJobNo())
                                            .last("FOR UPDATE"));
                    require(
                            j != null
                                    && !Set.of("COMPLETED", "FAILED", "CANCELLED")
                                            .contains(j.getDeliveryStage()),
                            "print.jobTerminal");
                    String before = j.getDeliveryStage();
                    PrintSupport.stage(j, "UNKNOWN");
                    j.setLastErrorCode("print.queueManuallyTerminated");
                    save(j);
                    alerts.jobChanged(scope(a), j, before);
                    leases.releaseIfCurrent(scope(a), no, r.activeAttemptNo());
                    return succeeded(
                            "RESOLVE_DEVICE_UNCERTAINTY",
                            "PRINTER",
                            no,
                            json.freeze(
                                    Map.of(
                                            "printerNo",
                                            no,
                                            "originalJobStatus",
                                            "UNKNOWN",
                                            "evidenceRef",
                                            r.evidenceRef())));
                });
    }

    @Transactional(transactionManager = ModuleDataSources.PRINT_TX_MANAGER)
    public PrintMaintenanceReport applyControl(PrintControlFact fact) {
        int changed = 0, held = 0;
        for (var ref : fact.affectedFacts()) {
            require(
                    new PrintScope(ref.tenantNo(), ref.entityNo(), ref.storeNo())
                            .equals(fact.scope()),
                    "print.sourceMismatch");
            var guard = sources.require(ref.sourceType()).executionGuard(ref);
            if (guard.decision() == GuardDecision.ALLOW_HISTORICAL_RECEIPT) continue;
            var req =
                    requests.selectList(
                            PrintSupport.<PrnRequest>scoped(fact.scope())
                                    .eq("biz_no", ref.factNo()));
            for (var r : req) {
                for (var j :
                        jobs.selectList(
                                PrintSupport.<PrnJob>scoped(fact.scope())
                                        .eq("request_no", r.getRequestNo())
                                        .last("FOR UPDATE"))) {
                    if (guard.decision() == GuardDecision.CANCEL_UNSUBMITTED_EXECUTION
                            && Set.of("PENDING", "RETRY_WAIT", "STALE").contains(j.getDeliveryStage())) {
                        PrintSupport.stage(j, "CANCELLED");
                        j.setCancelRequestedAt(UtcTime.now());
                        save(j);
                        receipts.refreshBatchProjection(fact.scope(), j.getBatchNo());
                        changed++;
                    } else if (!Set.of("COMPLETED", "FAILED", "CANCELLED")
                            .contains(j.getDeliveryStage())) {
                        String before = j.getDeliveryStage();
                        PrintSupport.stage(j, "UNKNOWN");
                        j.setLastErrorCode("print.sourceControlRequiresReview");
                        save(j);
                        alerts.jobChanged(fact.scope(), j, before);
                        held++;
                    }
                }
            }
        }
        return new PrintMaintenanceReport(
                fact.affectedFacts().size(), changed, held, 0, false, "Source control applied");
    }
}

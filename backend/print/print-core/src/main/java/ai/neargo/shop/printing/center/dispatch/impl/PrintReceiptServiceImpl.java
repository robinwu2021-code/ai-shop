package ai.neargo.shop.printing.center.dispatch.impl;

import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.job.RecoveryBatch;
import ai.neargo.shop.job.RecoveryBatch.Outcome;
import ai.neargo.shop.print.core.persistence.entity.PrnRequest;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RequestMapper;

import ai.neargo.shop.print.core.persistence.entity.PrnScenePolicy;
import ai.neargo.shop.common.config.ModuleDataSources;
import static ai.neargo.shop.printing.center.support.PrintSupport.*;

import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintJobDtos.*;
import ai.neargo.shop.printing.center.dispatch.*;
import ai.neargo.shop.printing.center.dispatch.PrintStateModels.*;
import ai.neargo.shop.printing.center.layout.*;
import ai.neargo.shop.print.core.persistence.entity.PrnJob;
import ai.neargo.shop.print.core.persistence.entity.PrnAttempt;
import ai.neargo.shop.print.core.persistence.entity.*;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.JobMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.AttemptMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.*;
import ai.neargo.shop.printing.center.support.*;
import ai.neargo.shop.printing.center.template.*;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.*;
import java.util.*;

@Service
public class PrintReceiptServiceImpl implements PrintReceiptService {
    private PrinterMapper printers;
    @org.springframework.beans.factory.annotation.Autowired
    public void setPrinters(PrinterMapper printers) {
        this.printers = printers;
    }

    private final RequestMapper requests;
    private final AttemptMapper attempts;
    private final JobMapper jobs;
    private final BatchMapper batches;
    private final PrintStatePolicy policy;
    private final PrinterLeaseService leases;
    private final PrintJsonCodec json;
    private final OutboxEventBus events;
    private final TransactionTemplate tx;
    private final ai.neargo.shop.printing.center.monitor.PrintAlertNotifier alerts;

    public PrintReceiptServiceImpl(
            AttemptMapper a,
            JobMapper j,
            BatchMapper b,
            PrintStatePolicy p,
            PrinterLeaseService l,
            PrintJsonCodec c,
            OutboxEventBus e,
            @Qualifier(ModuleDataSources.PRINT_TX_MANAGER) PlatformTransactionManager manager,
            RequestMapper requests,
            ai.neargo.shop.printing.center.monitor.PrintAlertNotifier alerts) {
        this.requests = requests;
        this.alerts = alerts;
        attempts = a;
        jobs = j;
        batches = b;
        policy = p;
        leases = l;
        json = c;
        events = e;
        tx = new TransactionTemplate(manager);
    }

    /** 回执行在投递表里（D4 E4）：attempt_kind=RECEIPT，send_attempt_no 指向那次发送。 */
    static final String RECEIPT = "RECEIPT";

    static final String SEND = "SEND";

    /** 来源类型由来源范围的前缀定；范围列 32 位，长的取摘要前 32 位（同一来源总得到同一值）。 */
    static String sourceType(String sourceScope) {
        if (sourceScope.startsWith("AGENT:")) return "AGENT";
        if (sourceScope.startsWith("MANUAL:")) return "MANUAL";
        return "QUERY";
    }

    static String sourceScope(String sourceScope) {
        String rest =
                sourceScope.startsWith("AGENT:") || sourceScope.startsWith("MANUAL:")
                        ? sourceScope.substring(sourceScope.indexOf(':') + 1)
                        : sourceScope;
        return rest.length() <= 32 ? rest : PrintHashes.sha256(rest).substring(0, 32);
    }

    private PrnAttempt receiptRow(PrintScope scope, String type, String sourceScope, String key) {
        return attempts.selectOne(
                PrintSupport.<PrnAttempt>owned(scope)
                        .eq("attempt_kind", RECEIPT)
                        .eq("source_type", type)
                        .eq("source_scope", sourceScope)
                        .eq("source_receipt_key", key));
    }

    @Transactional(transactionManager = ModuleDataSources.PRINT_TX_MANAGER)
    public ReceiptAck ingest(VerifiedPrintReceipt r) {
        String type = sourceType(r.sourceScope()), scopeKey = sourceScope(r.sourceScope());
        var old = receiptRow(r.scope(), type, scopeKey, r.sourceReceiptKey());
        String hash = json.freeze(r).sha256();
        if (old != null) {
            require(old.getPayloadHash().equals(hash), "print.receiptConflict");
            return new ReceiptAck(old.getAttemptNo(), "DUPLICATE");
        }
        var send =
                attempts.selectOne(
                        PrintSupport.<PrnAttempt>owned(r.scope())
                                .eq("attempt_kind", SEND)
                                .eq("attempt_no", r.attemptNo()));
        require(send != null, "print.attemptNotFound");
        var job =
                jobs.selectOne(
                        PrintSupport.<PrnJob>scoped(r.scope()).eq("job_no", send.getJobNo()));
        require(job != null, "print.notFound");
        var row = init(new PrnAttempt(), r.scope());
        row.setStoreNo(job.getStoreNo());
        row.setAttemptNo(no("RC"));
        row.setAttemptKind(RECEIPT);
        row.setJobNo(send.getJobNo());
        row.setSendAttemptNo(send.getAttemptNo());
        row.setPrinterNo(send.getPrinterNo());
        row.setSourceType(type);
        row.setSourceScope(scopeKey);
        row.setSourceReceiptKey(r.sourceReceiptKey());
        row.setReportedStatus(reported(r.status()));
        row.setEvidenceLevel(r.evidenceLevel().name());
        row.setSourceSequence(r.sourceSequence());
        row.setSourceOccurredAt(LocalDateTime.ofInstant(r.occurredAt(), ZoneOffset.UTC));
        row.setReceivedAt(UtcTime.now());
        row.setPayloadHash(hash);
        row.setSanitizedPayload(r.sanitizedEvidence().canonicalJson());
        row.setStatus("PENDING");
        try {
            attempts.insert(row);
        } catch (org.springframework.dao.DuplicateKeyException race) {
            // 同一回执并发到达由唯一键 uk_prn_attempt_receipt 裁决，后到的按重复处理
            var first = receiptRow(r.scope(), type, scopeKey, r.sourceReceiptKey());
            require(first != null && first.getPayloadHash().equals(hash), "print.receiptConflict");
            return new ReceiptAck(first.getAttemptNo(), "DUPLICATE");
        }
        return new ReceiptAck(row.getAttemptNo(), "ACK");
    }

    /** 回执报告的结果原样留档（列宽 10），处理时再还原成观测状态。 */
    static String reported(ObservedPrintStatus s) {
        return s == ObservedPrintStatus.NOT_ACCEPTED ? "REJECTED" : s.name();
    }

    public static ObservedPrintStatus observed(String reported) {
        return "REJECTED".equals(reported)
                ? ObservedPrintStatus.NOT_ACCEPTED
                : ObservedPrintStatus.valueOf(reported);
    }

    /** 发送行状态用设计词：SUBMITTING / ACCEPTED / PRINTED / FAILED / UNKNOWN。 */
    public static String sendStatus(ObservedPrintStatus s) {
        return switch (s) {
            case RECEIVED, SUBMITTING -> "SUBMITTING";
            case ACCEPTED, PRINTING -> "ACCEPTED";
            case CONFIRMED -> "PRINTED";
            case NOT_ACCEPTED, FAILED, CANCELLED -> "FAILED";
            case UNKNOWN -> "UNKNOWN";
        };
    }

    public PrintWorkReport applyPending(PrintWorkerBudget budget) {
        var ids =
                attempts.selectList(
                        new QueryWrapper<PrnAttempt>()
                                .eq("attempt_kind", RECEIPT)
                                .eq("status", "PENDING")
                                .orderByAsc("id")
                                .last("LIMIT " + budget.maxItems()));
        var round = RecoveryBatch.run(ids, item -> {
            tx.executeWithoutResult(status -> apply(item.getId()));
            return Outcome.DONE;
        }, (item, e) -> { });
        return new PrintWorkReport(ids.size(), round.done(), round.failed(), ids.size() == budget.maxItems());
    }

    @Transactional(transactionManager = ModuleDataSources.PRINT_TX_MANAGER)
    public void applyNow(PrintScope scope, String no) {
        var r =
                attempts.selectOne(
                        PrintSupport.<PrnAttempt>owned(scope)
                                .eq("attempt_kind", RECEIPT)
                                .eq("attempt_no", no));
        require(r != null, "print.notFound");
        apply(r.getId());
    }

    private void apply(Long id) {
        var hint = attempts.selectById(id);
        if (hint == null || !RECEIPT.equals(hint.getAttemptKind()) || !"PENDING".equals(hint.getStatus()))
            return;
        var attempt =
                attempts.selectOne(
                        new QueryWrapper<PrnAttempt>()
                                .eq("tenant_no", hint.getTenantNo())
                                .eq("entity_no", hint.getEntityNo())
                                .eq("attempt_no", hint.getSendAttemptNo()));
        require(attempt != null, "print.attemptNotFound");
        var initial =
                jobs.selectOne(
                        new QueryWrapper<PrnJob>()
                                .eq("tenant_no", attempt.getTenantNo())
                                .eq("entity_no", attempt.getEntityNo())
                                .eq("job_no", attempt.getJobNo()));
        require(initial != null, "print.notFound");
        var scope =
                new PrintScope(initial.getTenantNo(), initial.getEntityNo(), initial.getStoreNo());
        // 锁序（D4 E2）：打印机行（含运行态）→ 回执行 → 任务 → 发送行，和投递、人工处置一致
        var printer =
                initial.getPrinterNo() == null
                        ? null
                        : PrinterRuntimeRows.lock(printers, scope, initial.getPrinterNo());
        var receipt =
                attempts.selectOne(
                        PrintSupport.<PrnAttempt>owned(scope).eq("id", id).last("FOR UPDATE"));
        if (!"PENDING".equals(receipt.getStatus())) return;
        var job =
                jobs.selectOne(
                        PrintSupport.<PrnJob>scoped(scope)
                                .eq("job_no", initial.getJobNo())
                                .last("FOR UPDATE"));
        attempt =
                attempts.selectOne(
                        PrintSupport.<PrnAttempt>owned(scope)
                                .eq("attempt_no", attempt.getAttemptNo())
                                .last("FOR UPDATE"));
        var details = json.tree(receipt.getSanitizedPayload());
        if (Set.of("COMPLETED", "FAILED", "CANCELLED", "STALE").contains(job.getDeliveryStage())) {
            receipt.setStatus("IGNORED");
            receipt.setProcessError("TERMINAL_UNCHANGED");
        } else if (printer == null
                || "RETIRED".equals(printer.getStatus())
                || !Objects.equals(attempt.getConnectionRevision(), printer.getConnectionRevision())) {
            // 投递时记下的连接版本和打印机当前的不一样（改过连接或凭据），或打印机已停用：这条回执作废
            receipt.setStatus("IGNORED");
            receipt.setProcessError("CONNECTION_CHANGED");
        } else if (!Objects.equals(job.getCurrentAttemptNo(), attempt.getAttemptNo())) {
            receipt.setStatus("IGNORED");
            receipt.setProcessError("STALE_ATTEMPT");
        } else {
            boolean partial = details.path("partialOutput").asBoolean(false);
            boolean terminated = details.path("queueTerminated").asBoolean(false);
            var observed = observed(receipt.getReportedStatus());
            var evidence = PrintEvidenceLevel.valueOf(receipt.getEvidenceLevel());
            if (receipt.getSourceType().equals("AGENT")
                    && evidence == PrintEvidenceLevel.PROVIDER_CONFIRMED)
                throw new PrintFailure("print.invalidEvidenceLevel");
            var before = job.getDeliveryStage();
            var transition =
                    policy.decide(
                            new PrintStateSnapshot(
                                    PrintJobStatus.valueOf(before),
                                    job.getCancelRequestedAt() != null,
                                    json.tree(
                                                            attempt.getResultSummary() == null
                                                                    ? "{}"
                                                                    : attempt.getResultSummary())
                                                    .path("partialOutput")
                                                    .asBoolean(false)
                                            && !(receipt.getSourceType().equals("MANUAL")
                                                    && terminated),
                                    job.getRetryCount(),
                                    job.getMaxRetryCount()),
                            new PrintObservation(observed, evidence, terminated, partial));
            PrintSupport.stage(job, transition.status().name());

            job.setUpdatedAt(UtcTime.now());
            job.setLastErrorCode(transition.reason());
            if (transition.safeToRetry()) {
                job.setRetryCount(job.getRetryCount() + 1);
                job.setNextRetryAt(UtcTime.now().plusSeconds(Math.min(300, 5L << job.getRetryCount())));
            }
            if (transition.status() == PrintJobStatus.COMPLETED) {
                job.setConfirmedAt(UtcTime.now());
                job.setResultEvidence(evidence.name());
                job.setFinishedAt(UtcTime.now());
            } else if (Set.of(PrintJobStatus.FAILED, PrintJobStatus.CANCELLED)
                    .contains(transition.status())) job.setFinishedAt(UtcTime.now());
            jobs.updateById(job);
            alerts.jobChanged(scope, job, before);
            attempt.setStatus(
                    transition.status() == PrintJobStatus.COMPLETED ? "PRINTED" : sendStatus(observed));
            attempt.setResultObservedAt(UtcTime.now());
            var prior =
                    json.tree(
                            attempt.getResultSummary() == null ? "{}" : attempt.getResultSummary());
            if (prior.path("partialOutput").asBoolean(false)
                    && !"MANUAL".equals(receipt.getSourceType())) {
                var sticky = new java.util.TreeMap<String, Object>();
                details.properties().forEach(e -> sticky.put(e.getKey(), e.getValue()));
                sticky.put("partialOutput", true);
                attempt.setResultSummary(json.write(sticky));
            } else attempt.setResultSummary(receipt.getSanitizedPayload());

            attempt.setUpdatedAt(UtcTime.now());
            if (transition.releaseGate()) attempt.setFinishedAt(UtcTime.now());
            attempts.updateById(attempt);
            if (transition.releaseGate())
                leases.releaseIfCurrent(scope, job.getPrinterNo(), attempt.getAttemptNo());
            receipt.setStatus("APPLIED");
            if (!before.equals("COMPLETED") && job.getDeliveryStage().equals("COMPLETED")) {
                if ("REPRINT".equals(job.getJobKind())) {
                    var root =
                            jobs.selectOne(
                                    PrintSupport.<PrnJob>scoped(scope)
                                            .eq("job_no", job.getRootJobNo())
                                            .last("FOR UPDATE"));
                    if (root != null && !"RESOLVED".equals(root.getResolutionStatus())) {
                        root.setResolutionStatus("RESOLVED");
                        root.setReplacementJobNo(job.getJobNo());

                        root.setUpdatedAt(UtcTime.now());
                        jobs.updateById(root);
                        alerts.jobResolved(scope, root);
                        refreshBatch(scope, root.getBatchNo());
                    }
                }
            }
            refreshBatch(scope, job.getBatchNo());
        }
        receipt.setProcessedAt(UtcTime.now());
        receipt.setUpdatedAt(UtcTime.now());
        updated(attempts.updateById(receipt));
    }

    private FrozenJson notificationPolicy(PrintScope scope, String requestNo) {
        var r =
                requests.selectOne(
                        PrintSupport.<PrnRequest>scoped(scope).eq("request_no", requestNo));
        if (r == null) return json.freeze(Map.of());
        var p = json.read(r.getPolicySnapshot(), PrnScenePolicy.class);
        return json.freeze(p.getNotificationPolicy() == null ? "{}" : p.getNotificationPolicy());
    }

    @Transactional(transactionManager = ModuleDataSources.PRINT_TX_MANAGER)
    public void refreshBatchProjection(PrintScope scope, String batchNo) {
        refreshBatch(scope, batchNo);
    }

    private void refreshBatch(PrintScope scope, String no) {
        var b =
                batches.selectOne(
                        PrintSupport.<PrnBatch>scoped(scope).eq("batch_no", no).last("FOR UPDATE"));
        if (b == null) return;
        var required =
                jobs.selectList(
                        PrintSupport.<PrnJob>scoped(scope).eq("batch_no", no).eq("required", 1));
        int
                completed =
                        (int)
                                required.stream()
                                        .filter(j -> "COMPLETED".equals(j.getDeliveryStage()))
                                        .count(),
                failed =
                        (int) required.stream().filter(j -> "FAILED".equals(j.getDeliveryStage())).count(),
                unknown =
                        (int)
                                required.stream()
                                        .filter(j -> "UNKNOWN".equals(j.getDeliveryStage()))
                                        .count(),
                cancelled =
                        (int)
                                required.stream()
                                        .filter(j -> "CANCELLED".equals(j.getDeliveryStage()))
                                        .count(),
                resolved =
                        (int)
                                required.stream()
                                        .filter(
                                                j ->
                                                        !"COMPLETED".equals(j.getDeliveryStage())
                                                                && "RESOLVED"
                                                                        .equals(
                                                                                j
                                                                                        .getResolutionStatus()))
                                        .count();
        boolean nowResolved = !required.isEmpty() && completed + resolved == required.size();
        boolean wasResolved = "RESOLVED".equals(b.getResolvedStatus());
        b.setConfirmedCount(completed);
        b.setFailedCount(failed);
        b.setUnknownCount(unknown);
        b.setCancelledCount(cancelled);
        b.setResolvedCount(resolved);
        b.setStatus(
                completed == required.size() && !required.isEmpty()
                        ? "COMPLETED"
                        : unknown + failed > 0
                                ? "ATTENTION"
                                : completed > 0 ? "PARTIAL" : "PROCESSING");
        if (nowResolved) {
            b.setResolvedStatus("RESOLVED");
            b.setResolvedAt(UtcTime.now());
        }
        b.setUpdatedAt(UtcTime.now());
        b.setUpdatedBy("PRINT_OWNER");
        updated(batches.updateById(b));
        if (nowResolved && !wasResolved)
            events.publish(
                    new PrintBatchResolved(
                            scope,
                            no,
                            resolved > 0 ? "REPLACEMENT_RESOLVED" : "RESOLVED",
                            Instant.now(),
                            b.getBatchKind(),
                            notificationPolicy(scope, b.getRequestNo())));
    }
}

package ai.neargo.shop.printing.center.service.impl;

import static ai.neargo.shop.printing.center.support.PrintSupport.*;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.print.api.LocalPrintOutcome;
import ai.neargo.shop.print.api.PrintActor;
import ai.neargo.shop.print.api.PrintEvidenceLevel;
import ai.neargo.shop.print.api.PrintFacade;
import ai.neargo.shop.print.api.PrintFactRef;
import ai.neargo.shop.print.api.PrintHashes;
import ai.neargo.shop.print.api.PrintIntent;
import ai.neargo.shop.print.api.PrintJobKind;
import ai.neargo.shop.print.api.PrintJobStatus;
import ai.neargo.shop.print.api.PrintMode;
import ai.neargo.shop.print.api.PrintReprintService;
import ai.neargo.shop.print.api.PrintScope;
import ai.neargo.shop.print.api.PrintSourceDataScopes;
import ai.neargo.shop.print.api.PrintTicketService;
import ai.neargo.shop.print.api.dto.PrintJobDtos.ReprintReq;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.LocalPrintReportReq;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.LocalPrintReportVO;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.PrintTicketReq;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.ReprintTicketReq;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.TicketJobVO;
import ai.neargo.shop.print.api.dto.PrintTicketDtos.TicketVO;
import ai.neargo.shop.print.core.persistence.entity.PrnAttempt;
import ai.neargo.shop.print.core.persistence.entity.PrnBatch;
import ai.neargo.shop.print.core.persistence.entity.PrnJob;
import ai.neargo.shop.print.core.persistence.entity.PrnRequest;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.AttemptMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.BatchMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.JobMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RequestMapper;
import ai.neargo.shop.printing.center.dispatch.PrintReceiptService;
import ai.neargo.shop.printing.center.source.PrintSourceRegistry;
import ai.neargo.shop.printing.center.support.PrintJsonCodec;
import ai.neargo.shop.printing.center.support.PrintSupport;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 收银端按业务单号用小票（TDD-零售小票并入打印任务）。只是把「单号 → 事实 → 请求 → 任务」这一段接起来：
 * 建请求仍是 {@link PrintFacade}，补打仍是 {@link PrintReprintService}，本类不另起一套生成逻辑。
 */
@Service
public class PrintTicketServiceImpl implements PrintTicketService {
    /** 本机回报在投递记录上的来源（{@code prn_attempt.source_type}）。 */
    static final String SOURCE_LOCAL = "LOCAL";

    private static final String KIND_SEND = "SEND";
    private static final String SEND_PRINTED = "PRINTED";
    private static final String REPORTED_CONFIRMED = "CONFIRMED";
    private static final String REQUEST_LIVE = "LIVE";

    /** 还没交给任何打印机的阶段：本机回报可以直接把任务结束。 */
    private static final Set<String> UNSENT =
            Set.of(PrintJobStatus.PENDING.name(), PrintJobStatus.RETRY_WAIT.name(), PrintJobStatus.STALE.name());

    private static final Set<String> SETTLED =
            Set.of(PrintJobStatus.COMPLETED.name(), PrintJobStatus.FAILED.name(), PrintJobStatus.CANCELLED.name());

    private final PrintSourceRegistry sources;
    private final PrintFacade facade;
    private final PrintReprintService reprints;
    private final PrintReceiptService receipts;
    private final RequestMapper requests;
    private final BatchMapper batches;
    private final JobMapper jobs;
    private final AttemptMapper attempts;
    private final PrintJsonCodec json;
    private final TransactionTemplate tx;

    public PrintTicketServiceImpl(
            PrintSourceRegistry sources,
            PrintFacade facade,
            PrintReprintService reprints,
            PrintReceiptService receipts,
            RequestMapper requests,
            BatchMapper batches,
            JobMapper jobs,
            AttemptMapper attempts,
            PrintJsonCodec json,
            @Qualifier(ModuleDataSources.PRINT_TX_MANAGER) PlatformTransactionManager manager) {
        this.sources = sources;
        this.facade = facade;
        this.reprints = reprints;
        this.receipts = receipts;
        this.requests = requests;
        this.batches = batches;
        this.jobs = jobs;
        this.attempts = attempts;
        this.json = json;
        tx = new TransactionTemplate(manager);
    }

    public List<TicketVO> list(String sourceNo, String scene, PrintActor a) {
        var scope = scope(a);
        return facts(scope, a, sourceNo, scene, null).stream().map(ref -> view(scope, ref)).toList();
    }

    public TicketVO print(PrintTicketReq r, PrintActor a) {
        var scope = scope(a);
        var ref = one(scope, a, r.sourceNo(), r.scene(), r.factNo());
        facade.submit(new PrintIntent(ref, PrintMode.EXISTING_FACT, null), a);
        return view(scope, ref);
    }

    public TicketVO reprint(ReprintTicketReq r, PrintActor a) {
        var scope = scope(a);
        var ref = one(scope, a, r.sourceNo(), r.scene(), r.factNo());
        var original = initial(scope, ref);
        require(original != null, "print.ticketNoJob");
        reprints.reprint(
                original.getJobNo(), new ReprintReq(original.getVersion(), r.reason(), r.printerNo(), false), a);
        return view(scope, ref);
    }

    public LocalPrintReportVO reportLocalPrint(LocalPrintReportReq r, PrintActor a) {
        require(
                r.kind() == PrintJobKind.INITIAL
                        || r.kind() == PrintJobKind.REPRINT && r.reprintReason() != null && !r.reprintReason().isBlank(),
                "print.localReportInvalid");
        var scope = scope(a);
        String key = PrintHashes.sha256(r.deviceId() + ":" + r.localKey());
        var replayed = reported(scope, key);
        if (replayed != null) return new LocalPrintReportVO(LocalPrintOutcome.REPLAYED, replayed.getJobNo());
        var found = facts(scope, a, r.sourceNo(), r.scene(), r.factNo());
        require(found.size() <= 1, "print.ticketAmbiguous");
        if (found.isEmpty() || initial(scope, found.getFirst()) == null)
            return new LocalPrintReportVO(LocalPrintOutcome.NO_JOB, null);
        var ref = found.getFirst();
        String target;
        if (r.kind() == PrintJobKind.REPRINT) {
            // 断网时的补打：先在服务端生成这张补打任务（按本机键防重），再把它记成本机已打
            var original = initial(scope, ref);
            var keyed =
                    new PrintActor(
                            a.tenantNo(), a.entityNo(), a.storeNo(), a.actorType(), a.actorNo(), "LOCAL:" + key,
                            a.dataScopes());
            var created =
                    reprints.reprint(
                            original.getJobNo(),
                            new ReprintReq(original.getVersion(), r.reprintReason(), null, false),
                            keyed);
            target = json.tree(created.result()).path("jobNos").path(0).asText();
        } else {
            target = initial(scope, ref).getJobNo();
        }
        return tx.execute(status -> record(scope, target, key, r, a));
    }

    /** 一个事务里：锁任务、写一条本机发送记录、按任务当时的阶段决定结束它还是只留痕。 */
    private LocalPrintReportVO record(PrintScope scope, String jobNo, String key, LocalPrintReportReq r, PrintActor a) {
        var job = jobs.selectOne(PrintSupport.<PrnJob>scoped(scope).eq("job_no", jobNo).last("FOR UPDATE"));
        var replayed = reported(scope, key);
        if (replayed != null) return new LocalPrintReportVO(LocalPrintOutcome.REPLAYED, replayed.getJobNo());
        String before = job.getDeliveryStage();
        var printedAt = LocalDateTime.ofInstant(r.printedAt(), ZoneOffset.UTC);
        var sent = init(new PrnAttempt(), scope);
        sent.setStoreNo(scope.storeNo());
        sent.setAttemptNo(no("AT"));
        sent.setAttemptKind(KIND_SEND);
        sent.setJobNo(jobNo);
        sent.setPrinterNo(job.getPrinterNo());
        sent.setAttemptIndex(
                attempts.selectCount(
                                        PrintSupport.<PrnAttempt>owned(scope)
                                                .eq("attempt_kind", KIND_SEND)
                                                .eq("job_no", jobNo))
                                .intValue()
                        + 1);
        sent.setSequenceNo(sent.getAttemptIndex());
        sent.setStatus(SEND_PRINTED);
        sent.setSourceType(SOURCE_LOCAL);
        sent.setSourceScope(scope.storeNo());
        sent.setSourceReceiptKey(key);
        sent.setReportedStatus(REPORTED_CONFIRMED);
        sent.setEvidenceLevel(PrintEvidenceLevel.LOCAL_FALLBACK.name());
        sent.setSourceOccurredAt(printedAt);
        sent.setReceivedAt(now());
        sent.setStartedAt(printedAt);
        sent.setFinishedAt(printedAt);
        var summary = new LinkedHashMap<String, Object>();
        summary.put("deviceId", r.deviceId());
        summary.put("localKey", r.localKey());
        summary.put("kind", r.kind().name());
        summary.put("reason", r.reason().name());
        summary.put("operator", a.actorNo());
        summary.put("jobStageBefore", before);
        if (r.printerName() != null) summary.put("printerName", r.printerName());
        sent.setResultSummary(json.write(summary));
        sent.setCreatedBy(a.actorNo());
        sent.setUpdatedBy(a.actorNo());
        attempts.insert(sent);

        LocalPrintOutcome outcome;
        if (UNSENT.contains(before)) {
            PrintSupport.stage(job, PrintJobStatus.COMPLETED.name());
            job.setResultEvidence(PrintEvidenceLevel.LOCAL_FALLBACK.name());
            job.setCurrentAttemptNo(sent.getAttemptNo());
            job.setAttemptCount(job.getAttemptCount() + 1);
            job.setConfirmedAt(printedAt);
            job.setFinishedAt(now());
            job.setNextRetryAt(null);
            outcome = LocalPrintOutcome.RECORDED;
        } else if (SETTLED.contains(before)) {
            return new LocalPrintReportVO(LocalPrintOutcome.TRACE_ONLY, jobNo);
        } else {
            // 已经交给某台打印机、结果没回来：请求取消，执行方在提交前看到会停下
            if (job.getCancelRequestedAt() == null) job.setCancelRequestedAt(now());
            outcome = LocalPrintOutcome.IN_FLIGHT;
        }
        job.setUpdatedAt(now());
        updated(jobs.updateById(job));
        if (outcome == LocalPrintOutcome.RECORDED) receipts.refreshBatchProjection(scope, job.getBatchNo());
        return new LocalPrintReportVO(outcome, jobNo);
    }

    private PrnAttempt reported(PrintScope scope, String key) {
        return attempts.selectOne(
                PrintSupport.<PrnAttempt>owned(scope)
                        .eq("source_type", SOURCE_LOCAL)
                        .eq("source_scope", scope.storeNo())
                        .eq("source_receipt_key", key));
    }

    /** 这张单名下、操作人有权看的事实；{@code scene}、{@code factNo} 为空不过滤。 */
    private List<PrintFactRef> facts(PrintScope scope, PrintActor a, String sourceNo, String scene, String factNo) {
        require(sourceNo != null && !sourceNo.isBlank() && sourceNo.length() <= 64, "print.ticketNotFound");
        return sources.referencesByOrder(scope, sourceNo).stream()
                .filter(ref -> scene == null || scene.isBlank() || scene.equals(ref.scene()))
                .filter(ref -> factNo == null || factNo.isBlank() || factNo.equals(ref.factNo()))
                .filter(ref -> a.dataScopes().containsAll(PrintSourceDataScopes.required(ref.sourceType())))
                .toList();
    }

    private PrintFactRef one(PrintScope scope, PrintActor a, String sourceNo, String scene, String factNo) {
        var found = facts(scope, a, sourceNo, scene, factNo);
        require(!found.isEmpty(), "print.ticketNotFound");
        require(found.size() == 1, "print.ticketAmbiguous");
        return found.getFirst();
    }

    private PrnRequest request(PrintScope scope, PrintFactRef ref) {
        return requests.selectOne(
                PrintSupport.<PrnRequest>scoped(scope)
                        .eq("request_type", REQUEST_LIVE)
                        .eq("biz_type", ref.sourceType())
                        .eq("biz_no", ref.factNo())
                        .eq("scene", ref.scene()));
    }

    /** 这份事实的第一张初打任务；没有请求或还没生成任务时为空。 */
    private PrnJob initial(PrintScope scope, PrintFactRef ref) {
        var request = request(scope, ref);
        if (request == null) return null;
        return jobs.selectOne(
                PrintSupport.<PrnJob>scoped(scope)
                        .eq("request_no", request.getRequestNo())
                        .eq("job_kind", PrintJobKind.INITIAL.name())
                        .orderByAsc("id")
                        .last("LIMIT 1"));
    }

    private TicketVO view(PrintScope scope, PrintFactRef ref) {
        var fact = sources.require(ref.sourceType()).snapshot(ref);
        String serviceTaskNo = json.tree(fact.immutablePayload()).path("fields").path("serviceTaskNo").asString(null);
        var request = request(scope, ref);
        if (request == null)
            return new TicketVO(ref.scene(), ref.sourceType(), ref.factNo(), fact.occurredAt(), null, null, null,
                    List.of(), serviceTaskNo);
        var rows =
                jobs.selectList(
                        PrintSupport.<PrnJob>scoped(scope)
                                .eq("request_no", request.getRequestNo())
                                .orderByAsc("id"));
        Map<String, PrnBatch> byBatch =
                rows.isEmpty()
                        ? Map.of()
                        : batches
                                .selectList(
                                        PrintSupport.<PrnBatch>scoped(scope)
                                                .eq("request_no", request.getRequestNo()))
                                .stream()
                                .collect(Collectors.toMap(PrnBatch::getBatchNo, Function.identity()));
        return new TicketVO(
                ref.scene(),
                ref.sourceType(),
                ref.factNo(),
                fact.occurredAt(),
                request.getRequestNo(),
                request.getStatus(),
                request.getBlockCode(),
                rows.stream().map(j -> job(j, byBatch.get(j.getBatchNo()))).toList(),
                serviceTaskNo);
    }

    private static TicketJobVO job(PrnJob j, PrnBatch batch) {
        return new TicketJobVO(
                j.getJobNo(),
                j.getJobKind(),
                j.getDeliveryStage(),
                j.getPrinterNo(),
                j.getRootJobNo(),
                j.getParentJobNo(),
                j.getReprintReason(),
                batch == null ? null : batch.getRequestedBy(),
                j.getResultEvidence(),
                instant(j.getCreatedAt()),
                instant(j.getConfirmedAt()));
    }

    private static Instant instant(LocalDateTime at) {
        return at == null ? null : at.toInstant(ZoneOffset.UTC);
    }
}

package ai.neargo.shop.printing.center.dispatch.impl;

import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.print.core.persistence.entity.PrnRequest;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RequestMapper;

import ai.neargo.shop.common.config.ModuleDataSources;
import static ai.neargo.shop.printing.center.support.PrintSupport.*;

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
import ai.neargo.shop.printing.center.source.PrintSourceRegistry;
import ai.neargo.shop.printing.center.support.*;
import ai.neargo.shop.printing.center.template.*;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;

@Service
public class PrinterLeaseServiceImpl implements PrinterLeaseService {
    private final PrinterMapper printers;
    private final JobMapper jobs;
    private final AttemptMapper attempts;
    private final RequestMapper requests;
    private final PrintSourceRegistry sources;
    private final PrintJsonCodec json;

    private final ai.neargo.shop.printing.center.monitor.PrintAlertNotifier alerts;

    public PrinterLeaseServiceImpl(
            PrinterMapper p,
            JobMapper j,
            AttemptMapper a,
            RequestMapper req,
            PrintSourceRegistry s,
            PrintJsonCodec c,
            ai.neargo.shop.printing.center.monitor.PrintAlertNotifier n) {
        alerts = n;
        printers = p;
        jobs = j;
        attempts = a;
        requests = req;
        sources = s;
        json = c;
    }

    /** 一次最多清掉多少张不能再打的任务，免得停了很久的打印机把一个事务拖得太长；剩下的下一次接着清。 */
    private static final int MAX_SKIPS = 50;

    /** 这台打印机下一张能打的任务；过时的、来源不再允许打的，就地标记后接着找。调用方已锁住打印机行。 */
    private PrnJob nextPrintable(PrintScope scope, String printerNo) {
        for (int skipped = 0; skipped < MAX_SKIPS; skipped++) {
            var job =
                    jobs.selectOne(
                            PrintSupport.<PrnJob>scoped(scope)
                                    .eq("printer_no", printerNo)
                                    .isNull("cancel_requested_at")
                                    .in("delivery_stage", List.of("PENDING", "RETRY_WAIT"))
                                    .and(q -> q.isNull("next_retry_at").or().le("next_retry_at", UtcTime.now()))
                                    .orderByDesc("priority")
                                    .orderByAsc("printer_sequence")
                                    .last("LIMIT 1 FOR UPDATE"));
            if (job == null) return null;
            if (job.getDeadlineAt() != null && job.getDeadlineAt().isBefore(UtcTime.now())) {
                String before = job.getDeliveryStage();
                PrintSupport.stage(job, "STALE");
                job.setFinishedAt(UtcTime.now());

                job.setUpdatedAt(UtcTime.now());
                jobs.updateById(job);
                alerts.jobChanged(scope, job, before);
                continue;
            }
            var request =
                    requests.selectOne(
                            PrintSupport.<PrnRequest>scoped(scope)
                                    .eq("request_no", job.getRequestNo()));
            require(request != null, "print.requestMissing");
            if (!"PRINTER_TEST".equals(job.getScene())) {
                var ref = json.read(request.getSourceRef(), PrintFactRef.class);
                var guard = sources.require(ref.sourceType()).executionGuard(ref);
                if (!guard.allowed()) {
                    PrintSupport.stage(job, 
                            guard.decision() == GuardDecision.CANCEL_UNSUBMITTED_EXECUTION
                                    ? "CANCELLED"
                                    : "STALE");
                    job.setLastErrorCode("print.sourceExecutionHeld");

                    job.setUpdatedAt(UtcTime.now());
                    jobs.updateById(job);
                    continue;
                }
            }
            return job;
        }
        return null;
    }

    @Transactional(transactionManager = ModuleDataSources.PRINT_TX_MANAGER)
    public PreparedPrintAttempt prepare(PrintScope scope, String printerNo, String worker) {
        // 打印机行就是投递闸（D4 E2）：先锁它，再挑任务
        var p = PrinterRuntimeRows.lock(printers, scope, printerNo);
        if (p == null || !scope.storeNo().equals(p.getStoreNo()) || !"ACTIVE".equals(p.getStatus())) return null;
        if (p.getActiveAttemptNo() != null) return null;
        var job = nextPrintable(scope, printerNo);
        if (job == null) return null;
        var attempt = init(new PrnAttempt(), scope);
        attempt.setAttemptNo(no("AT"));
        attempt.setAttemptKind("SEND");
        attempt.setJobNo(job.getJobNo());
        attempt.setPrinterNo(printerNo);
        attempt.setAttemptIndex(
                attempts.selectCount(
                                        PrintSupport.<PrnAttempt>owned(scope)
                                                .eq("attempt_kind", "SEND")
                                                .eq("job_no", job.getJobNo()))
                                .intValue()
                        + 1);
        attempt.setAgentNo(p.getAgentNo());
        attempt.setConnectionRevision(p.getConnectionRevision());
        attempt.setCredentialRef(p.getCredentialRef());
        attempt.setAdapterVersion(p.getAdapterCode() + ":1");
        attempt.setProviderScope(
                PrintHashes.sha256(p.getPhysicalKey() + ":" + p.getVendorAccountRef()));
        var connection = new LinkedHashMap<String, Object>();
        connection.put("adapterCode", p.getAdapterCode());
        connection.put("deviceSn", p.getDeviceSn());
        connection.put("vendorAccountRef", p.getVendorAccountRef());
        connection.put("agentNo", p.getAgentNo());
        connection.put("config", json.tree(p.getConnectionConfig()));
        attempt.setConnectionSnapshot(json.write(connection));
        // 发送行先记 SUBMITTING、submitted_at 为空；真正交给服务商前再补提交时刻（投递前守卫）
        attempt.setStatus("SUBMITTING");
        attempt.setNextQueryAt(UtcTime.now().plusSeconds(30));
        attempt.setStoreNo(scope.storeNo());
        attempt.setSequenceNo(attempt.getAttemptIndex());
        attempt.setStartedAt(UtcTime.now());
        attempt.setBridgeActorNo(worker);
        attempts.insert(attempt);
        p.setActiveJobNo(job.getJobNo());
        p.setActiveAttemptNo(attempt.getAttemptNo());
        p.setLeaseOwner(worker);
        p.setLeaseUntil(UtcTime.now().plusSeconds(60));
        p.setBlockedReason("IN_FLIGHT");
        p.setLastDispatchAt(UtcTime.now());
        PrinterRuntimeRows.saveRuntime(printers, p);
        job.setExecutionReleasedAt(null);
        PrintSupport.stage(job, "DISPATCHING");
        job.setCurrentAttemptNo(attempt.getAttemptNo());

        job.setUpdatedAt(UtcTime.now());
        jobs.updateById(job);
        var dispatch =
                new PrintDispatch(
                        scope,
                        job.getJobNo(),
                        attempt.getAttemptNo(),
                        printerNo,
                        p.getConnectionRevision(),
                        p.getCredentialRef(),
                        p.getAdapterCode(),
                        attempt.getProviderScope(),
                        json.freeze(connection),
                        json.read(job.getLayoutSnapshot(), PrintLayout.class));
        return new PreparedPrintAttempt(
                dispatch, p.getConnectionType(), UtcTime.instant(p.getLeaseUntil()));
    }

    @Transactional(transactionManager = ModuleDataSources.PRINT_TX_MANAGER)
    public void releaseIfCurrent(PrintScope scope, String printerNo, String attemptNo) {
        // 闸就是打印机行（D4 E2）：只有当前在途的正是这次投递才放开
        var p = PrinterRuntimeRows.lock(printers, scope, printerNo);
        if (p == null || !attemptNo.equals(p.getActiveAttemptNo())) return;
        jobs.update(
                null,
                new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<PrnJob>()
                        .eq("tenant_no", scope.tenantNo())
                        .eq("entity_no", scope.entityNo())
                        .eq("printer_no", printerNo)
                        .eq("current_attempt_no", attemptNo)
                        .set("execution_released_at", UtcTime.now()));
        PrinterRuntimeRows.clearLease(p);
        PrinterRuntimeRows.saveRuntime(printers, p);
    }
}

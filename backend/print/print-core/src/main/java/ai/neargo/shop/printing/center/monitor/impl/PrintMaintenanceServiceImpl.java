package ai.neargo.shop.printing.center.monitor.impl;

import ai.neargo.shop.print.core.persistence.entity.PrnRequest;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RequestMapper;

import ai.neargo.shop.print.core.persistence.entity.PrnScenePolicy;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.ScenePolicyMapper;
import ai.neargo.shop.print.core.persistence.entity.PrnAgent;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.AgentMapper;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.printing.*;

import static ai.neargo.shop.printing.center.support.PrintSupport.*;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintJobDtos.*;
import ai.neargo.shop.printing.center.dispatch.*;
import ai.neargo.shop.printing.center.dispatch.PrintStateModels.*;
import ai.neargo.shop.printing.center.layout.*;
import ai.neargo.shop.printing.center.monitor.*;
import ai.neargo.shop.printing.entity.PrnJob;
import ai.neargo.shop.printing.entity.PrnAttempt;
import ai.neargo.shop.printing.center.persistence.entity.*;
import ai.neargo.shop.printing.mapper.PrintMappers.JobMapper;
import ai.neargo.shop.printing.mapper.PrintMappers.AttemptMapper;
import ai.neargo.shop.printing.center.persistence.mapper.PrintMappers.*;
import ai.neargo.shop.printing.center.support.*;
import ai.neargo.shop.printing.center.service.impl.PrintAgentProtocolServiceImpl;
import ai.neargo.shop.printing.center.template.*;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.*;
import java.util.*;

import ai.neargo.shop.spi.job.JobCursorPort;

@Service
public class PrintMaintenanceServiceImpl implements PrintMaintenanceService {
    /** 一轮对账最多看多少条启用的策略（按 id）；超出的门店下一轮也会轮到 —— 排序看的是游标最近成功时间。 */
    static final int RECONCILE_POLICY_SCAN = 5000;
    private final AttemptMapper attempts;
    private final JobMapper jobs;
    private final PrnPrinterMapper printers;
    private final PrnPrinterRuntimeMapper runtimes;
    private final RequestMapper requests;
    private final ScenePolicyMapper policies;
    private final JobCursorPort cursors;
    private final AgentMapper agents;
    private final PrintDispatchService dispatch;
    private final PrintReceiptService receipts;
    private final PrintReconcileJob reconcile;
    private final PrintJsonCodec json;
    private final List<PrintDeviceProbePort> probes;
    private final TransactionTemplate tx;
    private ai.neargo.shop.printing.center.source.PrintSourceRegistry sourceRegistry;
    @org.springframework.beans.factory.annotation.Autowired
    public void setSourceRegistry(ai.neargo.shop.printing.center.source.PrintSourceRegistry registry) { sourceRegistry=registry; }


    public PrintMaintenanceServiceImpl(
            AttemptMapper at,
            JobMapper j,
            PrnPrinterMapper p,
            PrnPrinterRuntimeMapper rt,
            RequestMapper req,
            ScenePolicyMapper policy,
            JobCursorPort c,
            AgentMapper a,
            PrintDispatchService d,
            PrintReceiptService r,
            PrintReconcileJob rc,
            PrintJsonCodec codec,
            List<PrintDeviceProbePort> probes,
            @Qualifier(ModuleDataSources.PRINT_TX_MANAGER) PlatformTransactionManager manager) {
        attempts = at;
        jobs = j;
        printers = p;
        runtimes = rt;
        requests = req;
        policies = policy;
        cursors = c;
        agents = a;
        dispatch = d;
        receipts = r;
        reconcile = rc;
        json = codec;
        this.probes = probes;
        tx = new TransactionTemplate(manager);
    }

    public PrintWorkReport maintain(PrintWorkerBudget budget) {
        int done = 0, failed = 0;
        long end = System.nanoTime() + budget.timeBudget().toNanos();
        for (var at :
                attempts.selectList(
                        new QueryWrapper<PrnAttempt>()
                                .in(
                                        "status",
                                        List.of(
                                                "PREPARED",
                                                "SUBMITTING",
                                                "ACCEPTED",
                                                "PRINTING",
                                                "UNKNOWN"))
                                .le("next_query_at", now())
                                .orderByAsc("next_query_at", "id")
                                .last("LIMIT " + budget.maxItems()))) {
            if (System.nanoTime() >= end) break;
            try {
                var j =
                        jobs.selectOne(
                                new QueryWrapper<PrnJob>()
                                        .eq("tenant_no", at.getTenantNo())
                                        .eq("entity_no", at.getEntityNo())
                                        .eq("job_no", at.getJobNo()));
                if (j == null) continue;
                var scope = new PrintScope(j.getTenantNo(), j.getEntityNo(), j.getStoreNo());
                var p =
                        printers.selectOne(
                                PrintSupport.<PrnPrinter>scoped(scope)
                                        .eq("printer_no", at.getPrinterNo()));
                if (p != null
                        && "CLOUD".equals(p.getConnectionType())
                        && at.getProviderJobId() != null)
                    dispatch.reconcileAttempt(
                            new PrintAttemptRef(
                                    scope,
                                    at.getAttemptNo(),
                                    at.getProviderScope(),
                                    at.getProviderJobId(),
                                    at.getDispatchKey(),
                                    at.getCredentialRef(),
                                    json.freeze(at.getConnectionSnapshot())));
                else if (at.getCreatedAt().isBefore(now().minusSeconds(120))) {
                    receipts.ingest(
                            new VerifiedPrintReceipt(
                                    scope,
                                    "TIMEOUT",
                                    at.getAttemptNo(),
                                    at.getAttemptNo(),
                                    ObservedPrintStatus.UNKNOWN,
                                    PrintEvidenceLevel.NONE,
                                    null,
                                    instant(at.getCreatedAt().plusSeconds(120)),
                                    json.freeze(
                                            Map.of(
                                                    "queueTerminated",
                                                    false,
                                                    "partialOutput",
                                                    false))));
                    attempts.update(
                            null,
                            PrintSupport.<PrnAttempt>ownedUpdate(scope)
                                    .eq("attempt_no", at.getAttemptNo())
                                    .set("next_query_at", now().plusSeconds(60)));
                }
                done++;
            } catch (Exception ex) {
                failed++;
            }
        }
        for (var g :
                agents.selectList(
                        new QueryWrapper<PrnAgent>()
                                .eq("status", "ACTIVE")
                                .lt("last_seen_at", now().minusSeconds(45))
                                .exists(
                                        "SELECT 1 FROM prn_printer p WHERE"
                                                + " p.tenant_no=prn_agent.tenant_no AND"
                                                + " p.entity_no=prn_agent.entity_no AND"
                                                + " p.agent_no=prn_agent.agent_no AND"
                                                + " p.health_status<>'OFFLINE'")
                                .last("LIMIT " + budget.maxItems()))) {
            printers.update(
                    null,
                    PrintSupport.<PrnPrinter>ownedUpdate(
                                    new PrintScope(
                                            g.getTenantNo(), g.getEntityNo(), g.getStoreNo()))
                            .eq("agent_no", g.getAgentNo())
                            .set("health_status", "OFFLINE")
                            .set("health_observed_at", now())
                            .set("health_reason", "AGENT_HEARTBEAT_TIMEOUT")
                            .set("updated_at", now())
                            .setSql("revision = revision + 1"));
        }
        // 云打印机探测：命令由状态推出（P3），health_reason=PROBE_REQUESTED 的逐台查一次
        for (var p :
                printers.selectList(
                        new QueryWrapper<PrnPrinter>()
                                .eq("connection_type", "CLOUD")
                                .eq("health_reason", PrintAgentProtocolServiceImpl.PROBE_REQUESTED)
                                .orderByAsc("id")
                                .last("LIMIT " + budget.maxItems()))) {
            if (System.nanoTime() >= end) break;
            try {
                var scope = new PrintScope(p.getTenantNo(), p.getEntityNo(), p.getStoreNo());
                var probe =
                        probes.stream()
                                .filter(pr -> pr.adapterCode().equals(p.getAdapterCode()))
                                .findFirst()
                                .orElseThrow();
                var result =
                        probe.probe(
                                scope,
                                p.getCredentialRef(),
                                json.freeze(Map.of("deviceSn", p.getDeviceSn())));
                printers.update(
                        null,
                        PrintSupport.<PrnPrinter>ownedUpdate(scope)
                                .eq("printer_no", p.getPrinterNo())
                                .eq("connection_revision", p.getConnectionRevision())
                                .eq("health_reason", PrintAgentProtocolServiceImpl.PROBE_REQUESTED)
                                .set("health_status", result.health().name())
                                .set(
                                        "health_observed_at",
                                        LocalDateTime.ofInstant(result.observedAt(), ZoneOffset.UTC))
                                .set("health_reason", result.reason())
                                .set("updated_at", now())
                                .setSql("revision = revision + 1"));
            } catch (Exception e) {
                failed++;
            }
        }
        // 对账：水位在任务库（R6），不能与打印库连表排序 —— 取出启用的策略，按各自游标最近成功时间在内存里排，
        // 没跑过的先跑，再按最久没推进的
        var supportedScenes = sourceRegistry == null ? Set.<String>of() : sourceRegistry.scenes();
        record Target(PrintScope scope, String sourceKind, Instant lastSuccess) {}
        var targets = new ArrayList<Target>();
        if (!supportedScenes.isEmpty()) {
            var pairs = new ArrayList<Map.Entry<PrintScope, String>>();
            for (var policy :
                    policies.selectList(
                            new QueryWrapper<PrnScenePolicy>()
                                    .eq("enabled", 1)
                                    .in("scene", supportedScenes)
                                    .orderByAsc("id")
                                    .last("LIMIT " + RECONCILE_POLICY_SCAN))) {
                var scope = new PrintScope(policy.getTenantNo(), policy.getEntityNo(), policy.getStoreNo());
                for (var sourceKind : sourceRegistry.sourceTypesForScene(policy.getScene()))
                    pairs.add(Map.entry(scope, sourceKind));
            }
            var byTenant = new HashMap<String, Map<String, Instant>>();
            pairs.stream()
                    .collect(java.util.stream.Collectors.groupingBy(e -> e.getKey().tenantNo()))
                    .forEach(
                            (tenant, rows) ->
                                    byTenant.put(
                                            tenant,
                                            cursors.lastSuccess(
                                                    tenant,
                                                    PrintReconcileJob.JOB_NAME,
                                                    PrintReconcileJob.SCOPE_TYPE,
                                                    rows.stream()
                                                            .map(e -> PrintReconcileJob.scopeNo(e.getKey(), e.getValue()))
                                                            .distinct()
                                                            .toList())));
            for (var e : pairs)
                targets.add(
                        new Target(
                                e.getKey(),
                                e.getValue(),
                                byTenant.get(e.getKey().tenantNo())
                                        .get(PrintReconcileJob.scopeNo(e.getKey(), e.getValue()))));
            targets.sort(
                    Comparator.comparing(
                            Target::lastSuccess, Comparator.nullsFirst(Comparator.naturalOrder())));
        }
        for (var t : targets.subList(0, Math.min(targets.size(), budget.maxItems()))) {
            if (System.nanoTime() >= end) break;
            try {
                Instant from =
                        reconcile
                                .watermark(t.scope(), t.sourceKind())
                                .orElse(Instant.now().minus(Duration.ofDays(1)));
                reconcile.reconcile(
                        new PrintMaintenanceCommand(t.scope(), t.sourceKind(), from, Instant.now(), 100, false));
            } catch (Exception e) {
                failed++;
            }
        }
        return new PrintWorkReport(done + failed, done, failed, done + failed >= budget.maxItems());
    }
}

package ai.neargo.shop.printing.center.service.impl;

import static ai.neargo.shop.printing.center.support.PrintSupport.*;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintProtocolDtos.*;
import ai.neargo.shop.print.core.persistence.entity.PrnAgent;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.AgentMapper;
import ai.neargo.shop.printing.center.dispatch.*;
import ai.neargo.shop.print.core.persistence.entity.*;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.*;
import ai.neargo.shop.printing.center.support.*;
import ai.neargo.shop.print.core.persistence.entity.PrnAttempt;
import ai.neargo.shop.print.core.persistence.entity.PrnJob;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.AttemptMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.JobMapper;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.*;
import java.util.*;

/**
 * 设备协议（Pocket《05-打印模块需求与设计》10.3，决定 P1–P4）。
 *
 * <p>投递以 {@code attempt_no} 为键；不再有分发键、栅栏代数、投递上的会话代数和租约令牌。挡住旧执行方的三道：
 * ① 执行类请求的会话代数须等于 {@code prn_agent.session_epoch}；
 * ② 执行与续租须打印机运行态 {@code lease_owner}＝本代理且 {@code active_attempt_no}＝该投递（条件更新）；
 * ③ 投递须属于本代理的打印机。
 *
 * <p>不带请求号、不进操作台账，幂等由状态给：重复领取拿回本代理已持有的同一投递；重复回报由回执按事件号去重；心跳可重放。
 * 命令由状态推出：探测＝打印机 {@code health_reason=PROBE_REQUESTED}；取消＝任务 {@code cancel_requested_at} 有值且投递未终结。
 */
@Service
public class PrintAgentProtocolServiceImpl implements PrintAgentProtocolService {
    public static final String PROBE_REQUESTED = "PROBE_REQUESTED";
    private static final long LEASE_SECONDS = 60;
    /** 投递进行中（未终结）的任务状态。 */
    private static final List<String> IN_FLIGHT = List.of("DISPATCHING", "ACCEPTED", "PRINTING");

    private final AgentMapper agents;
    private final PrinterMapper printers;
    private final AttemptMapper attempts;
    private final JobMapper jobs;
    private final PrintReceiptService receipts;
    private final PrinterLeaseService leases;
    private final PrintAgentSecrets secrets;
    private final PrintJsonCodec json;
    private final TransactionTemplate tx;

    public PrintAgentProtocolServiceImpl(
            AgentMapper a,
            PrinterMapper p,
            AttemptMapper at,
            JobMapper j,
            PrintReceiptService r,
            PrinterLeaseService l,
            PrintAgentSecrets s,
            PrintJsonCodec c,
            @Qualifier(ModuleDataSources.PRINT_TX_MANAGER) PlatformTransactionManager manager) {
        agents = a;
        printers = p;
        attempts = at;
        jobs = j;
        receipts = r;
        leases = l;
        secrets = s;
        json = c;
        tx = new TransactionTemplate(manager);
    }

    private PrintScope scope(PrintAgentIdentity i) {
        return new PrintScope(i.tenantNo(), i.entityNo(), i.storeNo());
    }

    /** 代理须有效；{@code epoch} 非空时须等于当前会话代数（第①道）。 */
    private PrnAgent current(PrintAgentIdentity i, Long epoch) {
        var a = agents.selectOne(PrintSupport.<PrnAgent>scoped(scope(i)).eq("agent_no", i.agentNo()));
        require(
                a != null
                        && "ACTIVE".equals(a.getStatus())
                        && a.getCredentialVersion() == i.credentialVersion(),
                "print.agentUnauthorized");
        if (epoch != null) require(epoch.equals(a.getSessionEpoch()), "print.agentSessionLost");
        return a;
    }

    /** 投递须属于本代理的打印机（第③道）。 */
    private PrnAttempt attempt(String attemptNo, PrintAgentIdentity i) {
        var at =
                attempts.selectOne(
                        PrintSupport.<PrnAttempt>owned(scope(i))
                                .eq("attempt_no", attemptNo)
                                .eq("agent_no", i.agentNo()));
        require(at != null, "print.attemptNotFound");
        require(
                printers.selectCount(
                                PrintSupport.<PrnPrinter>scoped(scope(i))
                                        .eq("printer_no", at.getPrinterNo())
                                        .eq("agent_no", i.agentNo()))
                        == 1,
                "print.forbidden");
        return at;
    }

    private PrnJob job(PrnAttempt at, PrintAgentIdentity i) {
        var j = jobs.selectOne(PrintSupport.<PrnJob>scoped(scope(i)).eq("job_no", at.getJobNo()));
        require(j != null, "print.forbidden");
        return j;
    }

    /** 运行态仍由本代理持有、当前投递就是这一条且租约未过期（第②道）；不满足返回 null。 */
    private PrnPrinter held(PrnAttempt at, PrintAgentIdentity i) {
        var rt =
                printers.selectOne(
                        PrintSupport.<PrnPrinter>owned(scope(i))
                                .eq("printer_no", at.getPrinterNo())
                                .eq("lease_owner", i.agentNo())
                                .eq("active_attempt_no", at.getAttemptNo()));
        return rt != null && rt.getLeaseUntil() != null && rt.getLeaseUntil().isAfter(UtcTime.now())
                ? rt
                : null;
    }

    private ClaimedAttempt view(PrnAttempt at, PrnJob j, PrnPrinter rt) {
        var until = rt == null ? Instant.EPOCH : UtcTime.instant(rt.getLeaseUntil());
        return new ClaimedAttempt(
                at.getAttemptNo(),
                at.getJobNo(),
                at.getPrinterNo(),
                at.getConnectionRevision(),
                until,
                until,
                json.read(j.getLayoutSnapshot(), PrintLayout.class),
                j.getDocumentHash(),
                json.freeze(at.getConnectionSnapshot()),
                j.getCancelRequestedAt() != null);
    }

    public DeviceEnrollVO enroll(DeviceEnrollReq r) {
        // 配对码一次性：响应丢了在 B 端重新出码（不留台账回放密封凭据）
        return tx.execute(
                status -> {
                    var locked =
                            agents.selectOne(
                                    new QueryWrapper<PrnAgent>()
                                            .eq("agent_no", r.agentNo())
                                            .last("LIMIT 1 FOR UPDATE"));
                    require(
                            locked != null
                                    && "PAIRING".equals(locked.getStatus())
                                    && locked.getEnrollmentExpiresAt() != null
                                    && locked.getEnrollmentExpiresAt().isAfter(UtcTime.now())
                                    && secrets.matches(r.enrollmentCode(), locked.getEnrollmentHash())
                                    && r.platform() != null
                                    && r.platform().equals(locked.getPlatform()),
                            "print.agentUnauthorized");
                    int version = locked.getCredentialVersion() + 1;
                    String token = locked.getAgentNo() + "." + version + "." + secrets.random();
                    String sealed = secrets.seal(token, r.clientPublicKey());
                    locked.setCredentialVersion(version);
                    locked.setCredentialHash(PrintHashes.sha256(token));
                    locked.setStatus("ACTIVE");
                    locked.setEnrollmentHash(null);
                    locked.setSoftwareVersion(r.softwareVersion());
                    locked.setLastSeenAt(UtcTime.now());
                    locked.setUpdatedAt(UtcTime.now());
                    updated(agents.updateById(locked));
                    return new DeviceEnrollVO(r.agentNo(), sealed, version);
                });
    }

    public DeviceOpenSessionVO openSession(DeviceOpenSessionReq r, PrintAgentIdentity i) {
        var a = current(i, null);
        a.setSessionEpoch(a.getSessionEpoch() + 1);
        a.setSoftwareVersion(r.softwareVersion());
        a.setLastSeenAt(UtcTime.now());
        a.setUpdatedAt(UtcTime.now());
        updated(agents.updateById(a));
        return new DeviceOpenSessionVO(a.getSessionEpoch(), 15, Instant.now());
    }

    public DeviceHeartbeatVO heartbeat(DeviceHeartbeatReq r, PrintAgentIdentity i) {
        require(
                r.printers().size() <= 100 && r.discoveredPrinters().size() <= 100,
                "print.protocolLimit");
        var registered = new TreeMap<String, Object>();
        for (var d : r.discoveredPrinters()) {
            require(
                    d.physicalRegistrationRef() != null
                            && d.physicalRegistrationRef().matches("[A-Za-z0-9_-]{8,128}")
                            && d.queueName() != null
                            && !d.queueName().isBlank()
                            && d.queueName().length() <= 128,
                    "print.invalidDiscovery");
            registered.put(d.physicalRegistrationRef(), Map.of("queueName", d.queueName()));
        }
        return tx.execute(
                status -> {
                    var g = current(i, r.sessionEpoch());
                    for (var observation : r.printers()) {
                        // 观测即探测结果：健康写回，PROBE_REQUESTED 随之清掉
                        printers.update(
                                null,
                                PrintSupport.<PrnPrinter>ownedUpdate(scope(i))
                                        .eq("store_no", i.storeNo())
                                        .eq("printer_no", observation.printerNo())
                                        .eq("agent_no", i.agentNo())
                                        .eq("connection_revision", observation.connectionRevision())
                                        .set("health_status", observation.health().name())
                                        .set("health_reason", null)
                                        .set(
                                                "health_observed_at",
                                                LocalDateTime.ofInstant(
                                                        observation.observedAt(), ZoneOffset.UTC))
                                        .set("updated_at", UtcTime.now()));
                    }
                    g.setCapabilities(json.write(Map.of("registeredDevices", registered)));
                    g.setLastSeenAt(UtcTime.now());
                    g.setUpdatedAt(UtcTime.now());
                    updated(agents.updateById(g));

                    var mine =
                            printers.selectList(
                                    PrintSupport.<PrnPrinter>scoped(scope(i))
                                            .eq("agent_no", i.agentNo())
                                            .eq("connection_type", "LOCAL"));
                    var printerNos = mine.stream().map(PrnPrinter::getPrinterNo).toList();
                    var probes =
                            mine.stream()
                                    .filter(p -> PROBE_REQUESTED.equals(p.getHealthReason()))
                                    .map(
                                            p ->
                                                    new ProbeTarget(
                                                            p.getPrinterNo(),
                                                            p.getConnectionRevision(),
                                                            json.freeze(p.getConnectionConfig())))
                                    .toList();
                    var grants = new ArrayList<LeaseGrant>();
                    var cancels = new ArrayList<String>();
                    if (printerNos.isEmpty())
                        return new DeviceHeartbeatVO(true, Instant.now(), false, grants, probes, cancels);
                    // 续租并入心跳：本代理持有、租约未过期的投递顺延（条件更新，第②道）
                    var until = UtcTime.now().plusSeconds(LEASE_SECONDS);
                    for (var rt :
                            printers.selectList(
                                    PrintSupport.<PrnPrinter>owned(scope(i))
                                            .in("printer_no", printerNos)
                                            .eq("lease_owner", i.agentNo())
                                            .isNotNull("active_attempt_no")
                                            .gt("lease_until", UtcTime.now()))) {
                        int renewed =
                                printers.update(
                                        null,
                                        PrintSupport.<PrnPrinter>ownedUpdate(scope(i))
                                                .eq("printer_no", rt.getPrinterNo())
                                                .eq("lease_owner", i.agentNo())
                                                .eq("active_attempt_no", rt.getActiveAttemptNo())
                                                .set("lease_until", until)
                                                .set("updated_at", UtcTime.now()));
                        if (renewed == 1) grants.add(new LeaseGrant(rt.getActiveAttemptNo(), UtcTime.instant(until)));
                    }
                    for (var j :
                            jobs.selectList(
                                    PrintSupport.<PrnJob>scoped(scope(i))
                                            .in("printer_no", printerNos)
                                            .isNotNull("cancel_requested_at")
                                            .isNotNull("current_attempt_no")
                                            .in("delivery_stage", IN_FLIGHT)
                                            .last("LIMIT 100")))
                        cancels.add(j.getCurrentAttemptNo());
                    return new DeviceHeartbeatVO(true, Instant.now(), false, grants, probes, cancels);
                });
    }

    public DeviceClaimVO claim(DeviceClaimReq r, PrintAgentIdentity i) {
        require(
                r.maxJobs() == 1
                        && r.printerNos().size() <= 100
                        && r.waitSeconds() >= 0
                        && r.waitSeconds() <= 25,
                "print.protocolLimit");
        current(i, r.sessionEpoch());
        var out = new ArrayList<ClaimedAttempt>();
        for (String no : new TreeSet<>(r.printerNos())) {
            var p =
                    printers.selectOne(
                            PrintSupport.<PrnPrinter>scoped(scope(i))
                                    .eq("printer_no", no)
                                    .eq("agent_no", i.agentNo())
                                    .eq("connection_type", "LOCAL"));
            if (p == null) continue;
            // 重复领取：本代理已持有的投递原样返回
            var rt =
                    printers.selectOne(
                            PrintSupport.<PrnPrinter>owned(scope(i))
                                    .eq("printer_no", no)
                                    .eq("lease_owner", i.agentNo())
                                    .isNotNull("active_attempt_no")
                                    .gt("lease_until", UtcTime.now()));
            if (rt != null) {
                var at = attempt(rt.getActiveAttemptNo(), i);
                out.add(view(at, job(at, i), rt));
                break;
            }
            var prepared = leases.prepare(scope(i), no, i.agentNo());
            if (prepared == null) continue;
            // 领取即受理
            out.add(
                    tx.execute(
                            status -> {
                                var at = attempt(prepared.dispatch().attemptNo(), i);
                                at.setStatus("ACCEPTED");
                                at.setAcceptedAt(UtcTime.now());
                                at.setUpdatedAt(UtcTime.now());
                                updated(attempts.updateById(at));
                                var j = job(at, i);
                                PrintSupport.stage(j, "ACCEPTED");
                                j.setUpdatedAt(UtcTime.now());
                                updated(jobs.updateById(j));
                                return view(at, j, held(at, i));
                            }));
            break;
        }
        return new DeviceClaimVO(out);
    }

    public DeviceAttemptVO getAttempt(String attemptNo, PrintAgentIdentity i) {
        current(i, null);
        var at = attempt(attemptNo, i);
        var rt = held(at, i);
        var v = view(at, job(at, i), rt);
        return new DeviceAttemptVO(v, at.getStatus(), rt != null && !v.cancelRequested(), v.cancelRequested());
    }

    /** 代理一般只能报 NONE；安卓代理直接连打印机、能读到回话，印完确认过的可以报「设备已确认」。 */
    private static boolean evidenceAllowed(PrnAgent agent, DeviceResultReq r) {
        return r.evidenceLevel() == PrintEvidenceLevel.NONE
                || "ANDROID".equals(agent.getPlatform())
                        && r.status() == ObservedPrintStatus.CONFIRMED
                        && r.evidenceLevel() == PrintEvidenceLevel.DEVICE_CONFIRMED;
    }

    /** 代理报 ACCEPTED 即整张票已交出（电脑：进了系统队列；安卓：送进打印机但没有回话），凭证级别由服务端定。 */
    private static PrintEvidenceLevel evidence(DeviceResultReq r) {
        return r.status() == ObservedPrintStatus.ACCEPTED ? PrintEvidenceLevel.QUEUE_ACCEPTED : r.evidenceLevel();
    }

    /** 当场处理，下一次领取就能拿到下一张；没处理成的回执还在，由 print-lifecycle 接着处理。 */
    private void applyNow(PrintScope scope, String receiptNo) {
        try {
            receipts.applyNow(scope, receiptNo);
        } catch (RuntimeException later) {
            LoggerFactory.getLogger(getClass()).warn("回执 {} 没有当场处理，留给定时任务", receiptNo, later);
        }
    }

    public DeviceResultVO reportResult(String attemptNo, DeviceResultReq r, PrintAgentIdentity i) {
        var agent = current(i, r.sessionEpoch());
        require(r.eventNo() != null && r.eventNo().matches("[A-Za-z0-9_-]{1,64}"), "print.invalidEvent");
        try {
            var at = attempt(attemptNo, i);
            require(evidenceAllowed(agent, r), "print.agentEvidenceUnsupported");
            json.verify(r.details());
            var ack =
                    receipts.ingest(
                            new VerifiedPrintReceipt(
                                    scope(i),
                                    "AGENT:" + i.agentNo(),
                                    r.eventNo(),
                                    at.getAttemptNo(),
                                    r.status(),
                                    evidence(r),
                                    r.sequence(),
                                    r.occurredAt(),
                                    r.details()));
            if ("ACK".equals(ack.status())) applyNow(scope(i), ack.receiptNo());
            return new DeviceResultVO(r.eventNo(), ack.status());
        } catch (PrintFailure f) {
            return new DeviceResultVO(
                    r.eventNo(), "print.receiptConflict".equals(f.key()) ? "CONFLICT" : "REJECTED");
        }
    }
}

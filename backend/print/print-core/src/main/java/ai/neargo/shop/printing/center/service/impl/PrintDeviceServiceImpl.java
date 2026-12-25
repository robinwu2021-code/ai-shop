package ai.neargo.shop.printing.center.service.impl;

import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.print.core.persistence.entity.PrnAgent;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.AgentMapper;
import ai.neargo.shop.spi.printing.*;

import static ai.neargo.shop.printing.center.support.PrintSupport.*;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintDeviceDtos.*;
import ai.neargo.shop.print.api.dto.PrintJobDtos.*;
import ai.neargo.shop.printing.center.dispatch.PrintAdapterRegistry;
import ai.neargo.shop.printing.center.layout.*;
import ai.neargo.shop.printing.center.operation.PrintOperationService;
import ai.neargo.shop.print.core.persistence.entity.PrnJob;
import ai.neargo.shop.print.core.persistence.entity.*;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.JobMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.*;
import ai.neargo.shop.printing.center.support.*;
import ai.neargo.shop.printing.center.template.*;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;

@Service
public class PrintDeviceServiceImpl implements PrintDeviceService {
    private final ai.neargo.shop.printing.center.service.PrintTestJobFactory testJobs;
    private final PrinterMapper printers;
    private final AgentMapper agents;
    private final JobMapper jobs;
    private final ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RouteCatalogMapper routeVersions;
    private final PrintAdapterRegistry adapters;
    private final PrintCredentialVault vault;
    private final PrintOperationService ops;
    private final PrintJsonCodec json;

    public PrintDeviceServiceImpl(
            PrinterMapper p,
            AgentMapper a,
            JobMapper j,
            ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RouteCatalogMapper rv,
            PrintAdapterRegistry ar,
            PrintCredentialVault v,
            PrintOperationService o,
            PrintJsonCodec codec,
            ai.neargo.shop.printing.center.service.PrintTestJobFactory testJobs) {
        this.testJobs = testJobs;
        printers = p;
        agents = a;
        jobs = j;
        routeVersions = rv;
        adapters = ar;
        vault = v;
        ops = o;
        json = codec;
    }

    private PrnPrinter printer(String no, PrintActor a) {
        var p = printers.selectOne(PrintSupport.<PrnPrinter>scoped(scope(a)).eq("printer_no", no));
        require(p != null, "print.notFound");
        return p;
    }

    /**
     * 管理改动先锁打印机行（运行态也在这一行，D4 E2）：按 id 整行写回时不会盖掉投递刚写的运行态列。
     */
    private PrnPrinter lockPrinter(String no, PrintActor a) {
        var p =
                printers.selectOne(
                        PrintSupport.<PrnPrinter>scoped(scope(a))
                                .eq("printer_no", no)
                                .last("FOR UPDATE"));
        require(p != null, "print.notFound");
        return p;
    }

    private PrinterVO vo(PrnPrinter p) {
        return new PrinterVO(
                p.getPrinterNo(),
                p.getStoreNo(),
                p.getName(),
                p.getConnectionType(),
                p.getAdapterCode(),
                p.getPaperWidthMm(),
                p.getStatus(),
                p.getHealthStatus(),
                p.getVersion());
    }

    public List<AdapterVO> listAdapters(ListAdaptersQuery q, PrintActor a) {
        var list = new ArrayList<AdapterVO>();
        for (var p : adapters.all())
            if (q.connectionType() == null || "CLOUD".equals(q.connectionType()))
                list.add(new AdapterVO(p.adapterCode(), p.capabilities()));
        if (q.connectionType() == null || "LOCAL".equals(q.connectionType()))
            list.add(
                    new AdapterVO(
                            "LOCAL_SYSTEM_QUEUE",
                            new PrintAdapterCapabilities(
                                    "LOCAL_SYSTEM_QUEUE",
                                    false,
                                    false,
                                    true,
                                    false,
                                    Set.of(58, 80),
                                    Set.of(PrintEvidenceLevel.MANUAL_CONFIRMED))));
        return list;
    }

    public PageData<PrinterVO> listPrinters(ListPrintersQuery q, PrintActor a) {
        require(a.storeNo().equals(q.storeNo()), "print.forbidden");
        var p =
                printers.selectPage(
                        new Page<>(
                                pageNumber(q.page()),
                                pageSize(q.size())),
                        PrintSupport.<PrnPrinter>scoped(scope(a))
                                .eq(q.status() != null, "status", q.status())
                                .eq(q.healthStatus() != null, "health_status", q.healthStatus())
                                .eq(
                                        q.connectionType() != null,
                                        "connection_type",
                                        q.connectionType())
                                .orderByDesc("id"));
        return PageData.of(
                p.getRecords().stream().map(this::vo).toList(),
                p.getTotal(),
                p.getCurrent(),
                p.getSize());
    }

    public PrintOperation createPrinter(CreatePrinterReq r, PrintActor a) {
        return ops.execute(
                a,
                "CREATE_PRINTER",
                fingerprint(r),
                () -> {
                    require(a.storeNo().equals(r.storeNo()), "print.forbidden");
                    validate(r.name(), r.paperWidthMm());
                    var p = init(new PrnPrinter(), scope(a));
                    p.setPrinterNo(no("PP"));
                    p.setStoreNo(a.storeNo());
                    p.setName(r.name());
                    p.setPaperWidthMm(r.paperWidthMm());
                    p.setStatus("PAUSED");
                    p.setHealthStatus("UNKNOWN");
                    p.setConnectionRevision(1L);
                    p.setLastSequence(0L);
                    p.setCreatedBy(a.actorNo());
                    p.setUpdatedBy(a.actorNo());
                    configure(p, r.connection(), a);
                    printers.insert(p);
                    if ("CLOUD".equals(p.getConnectionType())) {
                        // 密文归属要用打印机行 id：先落行再封凭据，引用回写不算一次管理改动（不加 version）
                        printers.update(
                                null,
                                new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<PrnPrinter>()
                                        .eq("id", p.getId())
                                        .set("credential_ref", vault.seal(p.getId(), r.connection().credentials())));
                    }
                    return succeeded(
                            "CREATE_PRINTER",
                            "PRINTER",
                            p.getPrinterNo(),
                            json.freeze(Map.of("printerNo", p.getPrinterNo())));
                });
    }

    private String fingerprint(Object r) {
        return json.freeze(r).sha256();
    }

    private void validate(String name, int width) {
        require(
                name != null
                        && !name.isBlank()
                        && name.length() <= 64
                        && (width == 58 || width == 80),
                "print.invalidPrinter");
    }

    private void configure(PrnPrinter p, Connection c, PrintActor a) {
        require(c != null, "print.invalidConnection");
        p.setConnectionType(c.type());
        p.setAdapterCode(c.adapterCode());
        if ("CLOUD".equals(c.type())) {
            var adapter = adapters.requireCloud(c.adapterCode());
            require(
                    adapter.capabilities().paperWidthsMm().contains(p.getPaperWidthMm()),
                    "print.paperMismatch");
            require(
                    c.vendorAccountRef() != null
                            && c.vendorAccountRef().matches("[A-Za-z0-9_@.:-]{1,64}")
                            && c.deviceSn() != null
                            && c.deviceSn().matches("[A-Za-z0-9_-]{1,128}"),
                    "print.invalidConnection");
            require(
                    c.credentials().get("user") != null
                            && c.vendorAccountRef().equals(c.credentials().get("user")),
                    "print.vendorAccountMismatch");
            p.setVendorAccountRef(c.vendorAccountRef());
            p.setDeviceSn(c.deviceSn());
            p.setAgentNo(null);
            p.setConnectionConfig("{}");
            p.setPhysicalKey(
                    "CLOUD:"
                            + c.adapterCode()
                            + ":"
                            + PrintHashes.sha256(c.deviceSn().toUpperCase(java.util.Locale.ROOT)));
            p.setCapabilities(json.write(adapter.capabilities()));
            requirePhysicalUnique(p, a);
            requireCredentials(c.credentials());
            if (p.getId() != null) p.setCredentialRef(vault.seal(p.getId(), c.credentials()));
        } else {
            require(
                    "LOCAL".equals(c.type()) && "LOCAL_SYSTEM_QUEUE".equals(c.adapterCode()),
                    "print.invalidConnection");
            var agent =
                    agents.selectOne(
                            PrintSupport.<PrnAgent>scoped(scope(a))
                                    .eq("agent_no", c.agentNo())
                                    .eq("status", "ACTIVE"));
            require(
                    agent != null && c.config() != null && c.physicalRegistrationRef() != null,
                    "print.agentUnavailable");
            json.freeze(c.config());
            var queue = json.tree(c.config()).path("queueName").asText();
            require(
                    !queue.isBlank()
                            && queue.length() <= 128
                            && !queue.contains("\\")
                            && !queue.contains("://"),
                    "print.invalidQueue");
            var observed =
                    json.tree(agent.getCapabilities() == null ? "{}" : agent.getCapabilities())
                            .path("registeredDevices");
            require(
                    observed.has(c.physicalRegistrationRef())
                            && queue.equals(
                                    observed.path(c.physicalRegistrationRef())
                                            .path("queueName")
                                            .asText()),
                    "print.physicalRegistrationRequired");
            p.setPhysicalKey("LOCAL:" + PrintHashes.sha256(c.physicalRegistrationRef()));
            requirePhysicalUnique(p, a);
            p.setAgentNo(c.agentNo());
            p.setVendorAccountRef(null);
            p.setDeviceSn(null);
            p.setCredentialRef(null);
            p.setConnectionConfig(json.write(c.config()));
            p.setCapabilities(
                    json.write(
                            Map.of(
                                    "paperWidthsMm",
                                    List.of(p.getPaperWidthMm()),
                                    "evidenceLevels",
                                    List.of("MANUAL_CONFIRMED"))));
        }
    }

    /** 同一台机器（物理身份）在租户内只登记一次（uk_prn_physical）；属于别的门店另报错。 */
    private void requirePhysicalUnique(PrnPrinter p, PrintActor a) {
        var same =
                printers.selectOne(
                        new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PrnPrinter>()
                                .eq("tenant_no", a.tenantNo())
                                .eq("physical_key", p.getPhysicalKey())
                                .last("FOR UPDATE"));
        if (same == null || same.getPrinterNo().equals(p.getPrinterNo())) return;
        require(
                a.entityNo().equals(same.getEntityNo()) && a.storeNo().equals(same.getStoreNo()),
                "print.physicalDeviceOwnedElsewhere");
        throw new PrintFailure("print.physicalDeviceRegistered");
    }

    private static void requireCredentials(Map<String, String> input) {
        require(
                input != null && input.containsKey("user") && input.containsKey("ukey"),
                "print.credentialsRequired");
    }

    public PrinterDetailVO getPrinter(String no, PrintActor a) {
        var p = printer(no, a);
        return new PrinterDetailVO(
                vo(p),
                p.getConnectionRevision(),
                p.getVersion(),
                p.getAgentNo(),
                p.getCredentialRef() != null,
                jobs.selectCount(
                        PrintSupport.<PrnJob>scoped(scope(a))
                                .eq("printer_no", no)
                                .in("delivery_stage", List.of("PENDING", "RETRY_WAIT"))),
                p.getActiveJobNo(),
                p.getBlockedReason());
    }

    /** 管理改动：按 id 写回，{@code @Version} 加一并核对没被别人改过（调用方已锁行）。 */
    private void save(PrnPrinter p, PrintActor a) {
        p.setUpdatedAt(UtcTime.now());
        p.setUpdatedBy(a.actorNo());
        require(printers.updateById(p) == 1, "print.revisionConflict");
    }

    public PrintOperation updatePrinter(String no, UpdatePrinterReq r, PrintActor a) {
        return ops.execute(
                a,
                "UPDATE_PRINTER",
                json.freeze(Map.of("no", no, "request", r)).sha256(),
                () -> {
                    var p = lockPrinter(no, a);
                    revision(p, r.expectedRevision());
                    validate(r.name(), r.paperWidthMm());
                    require(
                            p.getPaperWidthMm().equals(r.paperWidthMm()),
                            "print.paperChangeRequiresNewPrinter");
                    p.setName(r.name());
                    save(p, a);
                    return succeeded(
                            "UPDATE_PRINTER", "PRINTER", no, json.freeze(Map.of("printerNo", no)));
                });
    }

    public PrintOperation changeConnection(String no, ChangeConnectionReq r, PrintActor a) {
        return ops.execute(
                a,
                "CHANGE_CONNECTION",
                json.freeze(Map.of("no", no, "request", r)).sha256(),
                () -> {
                    var p = lockPrinter(no, a);
                    revision(p, r.expectedRevision());
                    require(p.getActiveAttemptNo() == null, "print.printerUncertain");
                    configure(p, r.connection(), a);
                    p.setConnectionRevision(p.getConnectionRevision() + 1);
                    save(p, a);
                    return succeeded(
                            "CHANGE_CONNECTION",
                            "PRINTER",
                            no,
                            json.freeze(Map.of("printerNo", no)));
                });
    }

    public PrintOperation changeStatus(String no, ChangeStatusReq r, PrintActor a) {
        return ops.execute(
                a,
                "CHANGE_PRINTER_STATUS",
                json.freeze(Map.of("no", no, "request", r)).sha256(),
                () -> {
                    var p = lockPrinter(no, a);
                    revision(p, r.expectedRevision());
                    require(
                            Set.of("ACTIVE", "PAUSED", "RETIRED").contains(r.status()),
                            "print.invalidStatus");
                    if ("RETIRED".equals(r.status())) {
                        require(
                                p.getActiveAttemptNo() == null,
                                "print.printerUncertain");
                        for (var v :
                                routeVersions.selectList(
                                        PrintSupport.<ai.neargo.shop.print.core.persistence.entity.PrnRouteCatalog>scoped(scope(a))
                                                .eq("status", "ACTIVE")))
                            for (var rule :
                                    Arrays.asList(json.read(v.getRules(), RouteRule[].class)))
                                for (var target : rule.targets())
                                    require(
                                            !target.printerNo().equals(no),
                                            "print.printerReferenced");
                    }
                    p.setStatus(r.status());
                    save(p, a);
                    return succeeded(
                            "CHANGE_PRINTER_STATUS",
                            "PRINTER",
                            no,
                            json.freeze(Map.of("printerNo", no)));
                });
    }

    public PrintOperation rotateCredential(String no, RotateCredentialReq r, PrintActor a) {
        return ops.execute(
                a,
                "ROTATE_CREDENTIAL",
                json.freeze(Map.of("no", no, "request", r)).sha256(),
                () -> {
                    var p = lockPrinter(no, a);
                    revision(p, r.expectedRevision());
                    require("CLOUD".equals(p.getConnectionType()), "print.invalidConnection");
                    requireCredentials(r.credentials());
                    // 另封一份、改引用；旧密文保留给在途投递查单用
                    p.setCredentialRef(vault.seal(p.getId(), r.credentials()));
                    // 凭据也是连接的一部分：在途投递的回执按旧版本作废
                    p.setConnectionRevision(p.getConnectionRevision() + 1);
                    save(p, a);
                    return succeeded(
                            "ROTATE_CREDENTIAL",
                            "PRINTER",
                            no,
                            json.freeze(Map.of("printerNo", no)));
                });
    }

    public PrintOperation probe(String no, ProbeReq r, PrintActor a) {
        return ops.execute(
                a,
                "PROBE_PRINTER",
                json.freeze(Map.of("no", no, "request", r)).sha256(),
                () -> {
                    var p = lockPrinter(no, a);
                    revision(p, r.expectedRevision());
                    // 命令由状态推出（P3）：标记待探测，本地打印机由代理下次心跳带回观测，云打印机由维护轮询去查
                    p.setHealthStatus("UNKNOWN");
                    p.setHealthReason(PrintAgentProtocolServiceImpl.PROBE_REQUESTED);
                    save(p, a);
                    return succeeded(
                            "PROBE_PRINTER", "PRINTER", no, json.freeze(Map.of("printerNo", no)));
                });
    }

    public PrintOperation testPrint(String no, TestPrintReq r, PrintActor a) {
        return ops.execute(
                a,
                "TEST_PRINT",
                json.freeze(Map.of("no", no, "request", r)).sha256(),
                () -> {
                    var submission = testJobs.create(no, r.expectedRevision(), r.testPattern(), a);
                    return succeeded(
                            "TEST_PRINT",
                            "REQUEST",
                            submission.requestNo(),
                            json.freeze(submission));
                });
    }
}

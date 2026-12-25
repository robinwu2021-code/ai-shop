package ai.neargo.shop.printing.center.simulation.impl;

import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.print.core.persistence.entity.PrnRequest;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RequestMapper;

import ai.neargo.shop.common.config.ModuleDataSources;
import static ai.neargo.shop.printing.center.support.PrintSupport.*;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintJobDtos.*;
import ai.neargo.shop.print.api.dto.PrintSimulationDtos.*;
import ai.neargo.shop.printing.center.dispatch.PrintStateModels.*;
import ai.neargo.shop.printing.center.layout.*;
import ai.neargo.shop.printing.center.operation.PrintOperationService;
import ai.neargo.shop.print.core.persistence.entity.PrnJob;
import ai.neargo.shop.print.core.persistence.entity.*;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.JobMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.*;
import ai.neargo.shop.printing.center.simulation.SimulationModels.SimulationInput;
import ai.neargo.shop.printing.center.source.PrintSourceRegistry;
import ai.neargo.shop.printing.center.support.*;
import ai.neargo.shop.printing.center.template.*;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import org.springframework.stereotype.Service;
import ai.neargo.shop.event.AfterCommit;
import ai.neargo.shop.printing.center.simulation.SimulationRunner;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.*;
import java.util.*;

@Service
public class DefaultPrintSimulationFacade implements PrintSimulationFacade {

    @Autowired private ObjectProvider<SimulationRunner> artifactWorker;
    @Autowired @Qualifier(ModuleDataSources.PRINT_TX_MANAGER) private PlatformTransactionManager transactionManager;

    private final PrintExportFacade exports;
    private final RequestMapper simulations;
    private final JobMapper jobs;
    private final PrintSourceRegistry sources;
    private final PrintSceneRegistry scenes;
    private final PrintTemplateResolver templates;
    private final PrintDocumentCompiler compiler;
    private final PrintLayoutEngine layouts;
    private final LayoutProfileRegistry profiles;
    private final PrintJsonCodec json;
    private final PrintOperationService ops;

    public DefaultPrintSimulationFacade(
            RequestMapper s,
            JobMapper j,
            PrintSourceRegistry r,
            PrintSceneRegistry c,
            PrintTemplateResolver t,
            PrintDocumentCompiler compiler,
            PrintLayoutEngine l,
            LayoutProfileRegistry p,
            PrintJsonCodec codec,
            PrintOperationService o,
            PrintExportFacade exports) {
        this.exports = exports;
        simulations = s;
        jobs = j;
        sources = r;
        scenes = c;
        templates = t;
        this.compiler = compiler;
        layouts = l;
        profiles = p;
        json = codec;
        ops = o;
    }

    public PrintOperation create(SimulationCommand c, PrintActor a) {
        return ops.execute(
                a,
                "CREATE_SIMULATION",
                json.freeze(c).sha256(),
                () -> {
                    access(c.scope(), a, Set.of());
                    require(c.fixtureCode() != null, "print.fixtureRequired");
                    var scene = scenes.require(c.scene());
                    require(
                            scene.templates().containsKey(c.variantCode()),
                            "print.variantUnavailable");
                    var frozen = new ArrayList<PrintLayout>();
                    var fields = new HashSet<String>();
                    String no = no("SM");
                    String operationNo = no("PO");
                    if (c.source().type() == SimulationSourceType.JOB) {
                        var j =
                                jobs.selectOne(
                                        PrintSupport.<PrnJob>scoped(scope(a))
                                                .eq("job_no", c.source().no()));
                        require(j != null && j.getScene().equals(c.scene()), "print.notFound");
                        revision(j, c.source().expectedRevision());
                        require(j.getRichDocumentSnapshot()!=null,"print.legacyDocumentFormat");
                        var doc = json.read(j.getRichDocumentSnapshot(), PrintDocument.class);
                        access(scope(a), a, doc.requiredDataScopes());
                        fields.addAll(doc.requiredDataScopes());
                        frozen.add(json.read(j.getLayoutSnapshot(), PrintLayout.class));
                    } else {
                        PrintFact fact;
                        if (c.source().type() == SimulationSourceType.SAMPLE) {
                            var payload = json.freeze(scene.example());
                            var ref =
                                    new PrintFactRef(
                                            a.tenantNo(),
                                            a.entityNo(),
                                            a.storeNo(),
                                            scene.definition().path("sourceTypes").get(0).asText(),
                                            "SAMPLE",
                                            "1",
                                            c.scene(),
                                            payload.sha256());
                            fact =
                                    new PrintFact(
                                            ref,
                                            null,
                                            null,
                                            "SAMPLE",
                                            "SAMPLE",
                                            Instant.EPOCH,
                                            1,
                                            payload,
                                            Printability.READY,
                                            null,
                                            List.of());
                        } else {
                            var ref = c.source().factRef();
                            require(
                                    ref != null && ref.scene().equals(c.scene()),
                                    "print.sourceMismatch");
                            require(a.dataScopes().containsAll(PrintSourceDataScopes.required(ref.sourceType())),
                                    "print.sourceForbidden");
                            access(
                                    new PrintScope(ref.tenantNo(), ref.entityNo(), ref.storeNo()),
                                    a,
                                    Set.of());
                            fact = sources.require(ref.sourceType()).snapshot(ref);
                        }
                        var resolved =
                                templates.resolve(
                                        new TemplateResolutionCommand(
                                                scope(a),
                                                c.scene(),
                                                fact.payloadSchemaVersion(),
                                                c.variantCode(),
                                                c.templateSelection(),
                                                ResolutionPurpose.PRODUCTION,
                                                a.dataScopes()));
                        var doc =
                                compiler.compile(
                                        fact,
                                        resolved,
                                        new SystemPrintSlots(
                                                no,
                                                PrintJobKind.INITIAL,
                                                1,
                                                Instant.now(),
                                                null,
                                                null,
                                                Set.of("模拟预览，不代表真实出纸"),
                                                null));
                        access(scope(a), a, doc.requiredDataScopes());
                        fields.addAll(doc.requiredDataScopes());
                        frozen.add(
                                layouts.layout(
                                        doc,
                                        profiles.require(
                                                c.variantCode().endsWith("58")
                                                        ? "ROLL58"
                                                        : "ROLL80",
                                                "1")));
                    }
                    require(frozen.size() <= 10, "print.simulationLimit");
                    var input = json.freeze(new SimulationInput(frozen, fields));
                    var row = init(new PrnRequest(), scope(a));
                    row.setRequestNo(no);
                    row.setRequestType("SIMULATION");
                    row.setOperationNo(operationNo);
                    row.setStoreNo(a.storeNo());
                    row.setScene(c.scene());
                    row.setSourceRef(json.write(c.source()));
                    row.setFixtureCode(c.fixtureCode().name());
                    row.setFixtureVersion("1");
                    row.setSourceSnapshot(input.canonicalJson());
                    row.setSourceSnapshotHash(input.sha256());
                    row.setTemplateResolutionSnapshot("{}");
                    row.setDocumentSnapshots(input.canonicalJson());
                    row.setStatus("PENDING");
                    row.setExpectedResults("{}");
                    row.setActualResults("{}");
                    row.setNextCheckAt(UtcTime.now());
                    row.setCreatedBy(a.actorNo());
                    simulations.insert(row);
                    AfterCommit.runOutsideTransaction("print-artifact "+no,transactionManager,
                            ()->artifactWorker.getObject().runNext(new PrintWorkerBudget(1,Duration.ofSeconds(5),"print-direct")));

                    var exportNos = new ArrayList<String>();
                    if (c.outputOptions() != null && c.outputOptions().pdfEnabled()) {
                        var exported =
                                exports.create(
                                        new ExportCommand(
                                                scope(a),
                                                new ExportSource(
                                                        ExportSourceType.SIMULATION, no, 0),
                                                c.outputOptions().pdfProfile()),
                                        new PrintActor(
                                                a.tenantNo(),
                                                a.entityNo(),
                                                a.storeNo(),
                                                a.actorType(),
                                                a.actorNo(),
                                                "SIM_PDF:" + no,
                                                a.dataScopes()));
                        exportNos.add(exported.targetNo());
                    }
                    return new PrintOperation(
                            operationNo,
                            "CREATE_SIMULATION",
                            PrintOperationStatus.SUCCEEDED,
                            "SIMULATION",
                            no,
                            json.freeze(Map.of("simulationNo", no, "exportNos", exportNos)),
                            null,
                            Instant.now(),
                            Instant.now());
                });
    }

    public PageData<SimulationView> page(SimulationQuery q, PrintActor a) {
        require(a.storeNo().equals(q.storeNo()), "print.forbidden");
        var rows = PrintSupport.<PrnRequest>scoped(scope(a))
                .eq("request_type", "SIMULATION")
                .eq(q.scene() != null, "scene", q.scene())
                .eq(q.status() != null, "status", q.status());
        if (q.factNo() != null) {
            require(q.factNo().matches("[A-Za-z0-9_-]{1,64}"), "print.invalidFactNo");
            // MySQL normalizes spacing in JSON columns. Match the complete factNo value.
            // 来源类型在 source_ref 里（设计不单设列）
            rows.apply("REGEXP_LIKE(source_ref, {0})", "\"type\"\\s*:\\s*\"" + SimulationSourceType.FACT.name() + "\"")
                    .apply("REGEXP_LIKE(source_ref, {0})", "\"factNo\"\\s*:\\s*\""
                            + q.factNo() + "\"");
        }
        var p = simulations.selectPage(new Page<>(pageNumber(q.page()), pageSize(q.size())), rows.orderByDesc("id"));
        return PageData.of(
                p.getRecords().stream().map(this::view).toList(),
                p.getTotal(),
                p.getCurrent(),
                p.getSize());
    }

    public SimulationView get(String no, PrintActor a) {
        var r =
                simulations.selectOne(
                        PrintSupport.<PrnRequest>scoped(scope(a))
                                .eq("request_type", "SIMULATION")
                                .eq("request_no", no));
        require(r != null, "print.notFound");
        var input = json.read(r.getSourceSnapshot(), SimulationInput.class);
        access(scope(a), a, input.requiredDataScopes());
        return view(r);
    }

    private SimulationView view(PrnRequest r) {
        var source = json.read(r.getSourceRef(), SimulationSource.class);
        return new SimulationView(
                r.getRequestNo(),
                r.getScene(),
                r.getStatus(),
                r.getFixtureCode(),
                json.freeze(r.getExpectedResults()),
                json.freeze(r.getActualResults()),
                json.freeze(journal(r.getActualResults())),
                r.getVersion(),
                source.factRef() == null ? null : source.factRef().factNo());
    }

    /** 事件流水随实际结果存在 actual_results.journal（设计不单设列）。 */
    private String journal(String actual) {
        var node = json.read(actual == null ? "{}" : actual, Map.class).get("journal");
        return json.write(node == null ? List.of() : node);
    }
}

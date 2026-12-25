package ai.neargo.shop.printing.center.service.impl;

import static ai.neargo.shop.printing.center.support.PrintSupport.*;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.printing.center.layout.*;
import ai.neargo.shop.printing.center.operation.PrintOperationService;
import ai.neargo.shop.print.core.persistence.entity.*;
import ai.neargo.shop.print.core.persistence.entity.PrnRouteCatalog;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RouteCatalogMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.*;
import ai.neargo.shop.printing.center.support.*;
import ai.neargo.shop.printing.center.template.*;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;

@Service
public class PrintRouteServiceImpl implements PrintRouteService {
    /** 每个路由编号只看最新一行（每行一版）。 */
    private static final String LATEST =
            "version_no = (SELECT MAX(r2.version_no) FROM prn_route_catalog r2"
                    + " WHERE r2.tenant_no = prn_route_catalog.tenant_no"
                    + " AND r2.route_no = prn_route_catalog.route_no)";

    private final PrintPreviewFacts previewFacts;
    private final RouteCatalogMapper rows;
    private final PrinterMapper printers;
    private final PrintOperationService ops;
    private final PrintJsonCodec json;
    private final PrintSceneRegistry scenes;
    private final PrintRouteMatcher matcher;

    public PrintRouteServiceImpl(
            RouteCatalogMapper rows,
            PrinterMapper p,
            PrintOperationService o,
            PrintJsonCodec j,
            PrintSceneRegistry s,
            PrintRouteMatcher m,
            PrintPreviewFacts previewFacts) {
        this.previewFacts = previewFacts;
        this.rows = rows;
        printers = p;
        ops = o;
        json = j;
        scenes = s;
        matcher = m;
    }

    private QueryWrapper<PrnRouteCatalog> mine(String no, PrintActor a) {
        return PrintSupport.<PrnRouteCatalog>scoped(scope(a)).eq("route_no", no);
    }

    private PrnRouteCatalog latest(String no, PrintActor a) {
        var r = rows.selectOne(mine(no, a).orderByDesc("version_no").last("LIMIT 1"));
        require(r != null, "print.notFound");
        return r;
    }

    private PrnRouteCatalog active(String no, PrintActor a) {
        return rows.selectOne(mine(no, a).eq("status", "ACTIVE"));
    }

    private PrnRouteCatalog version(String no, int versionNo, PrintActor a) {
        var v = rows.selectOne(mine(no, a).eq("version_no", versionNo));
        require(v != null, "print.notFound");
        return v;
    }

    private List<RouteRule> rules(PrnRouteCatalog v) {
        return v.getRules() == null ? List.of() : Arrays.asList(json.read(v.getRules(), RouteRule[].class));
    }

    public PageData<RouteVO> listRoutes(ListRoutesQuery q, PrintActor a) {
        require(a.storeNo().equals(q.storeNo()), "print.forbidden");
        var p =
                rows.selectPage(
                        new Page<>(pageNumber(q.page()), pageSize(q.size())),
                        PrintSupport.<PrnRouteCatalog>scoped(scope(a))
                                .eq(q.scene() != null, "scene", q.scene())
                                .apply(LATEST)
                                .orderByDesc("id"));
        var nos = p.getRecords().stream().map(PrnRouteCatalog::getRouteNo).toList();
        var current = new HashMap<String, PrnRouteCatalog>();
        if (!nos.isEmpty())
            for (var r :
                    rows.selectList(
                            PrintSupport.<PrnRouteCatalog>scoped(scope(a))
                                    .in("route_no", nos)
                                    .eq("status", "ACTIVE")))
                current.put(r.getRouteNo(), r);
        return PageData.of(
                p.getRecords().stream()
                        .map(
                                v -> {
                                    var c = current.get(v.getRouteNo());
                                    return new RouteVO(
                                            v.getRouteNo(),
                                            v.getScene(),
                                            c == null ? null : c.getVersionNo(),
                                            v.getVersionNo(),
                                            v.getStatus(),
                                            v.getVersion(),
                                            c == null ? 0L : c.getVersion());
                                })
                        .toList(),
                p.getTotal(),
                p.getCurrent(),
                p.getSize());
    }

    /** 建路由＝建第 1 版草稿（规则在建版本时写）。一个门店一个场景只有一条路由。 */
    public PrintOperation createRoute(CreateRouteReq r, PrintActor a) {
        return ops.execute(
                a,
                "CREATE_ROUTE",
                json.freeze(r).sha256(),
                () -> {
                    require(a.storeNo().equals(r.storeNo()), "print.forbidden");
                    scenes.require(r.scene());
                    require(
                            rows.selectCount(
                                            PrintSupport.<PrnRouteCatalog>scoped(scope(a))
                                                    .eq("scene", r.scene()))
                                    == 0,
                            "print.routeExists");
                    var h = new PrnRouteCatalog();
                    h.setTenantNo(a.tenantNo());
                    h.setEntityNo(a.entityNo());
                    h.setStoreNo(a.storeNo());
                    h.setRouteNo(no("RT"));
                    h.setScene(r.scene());
                    h.setVersionNo(1);
                    h.setStatus("DRAFT");
                    h.setVersion(0L);
                    h.setCreatedAt(UtcTime.now());
                    h.setUpdatedAt(UtcTime.now());
                    h.setCreatedBy(a.actorNo());
                    rows.insert(h);
                    return succeeded(
                            "CREATE_ROUTE",
                            "ROUTE",
                            h.getRouteNo(),
                            json.freeze(Map.of("routeNo", h.getRouteNo())));
                });
    }

    /** 建版本：最新一行是未发布草稿就覆盖它，否则新增下一版草稿。expectedRevision 比最新一行的 version。 */
    public PrintOperation createRouteVersion(String no, CreateRouteVersionReq r, PrintActor a) {
        return ops.execute(
                a,
                "CREATE_ROUTE_VERSION",
                json.freeze(Map.of("no", no, "request", r)).sha256(),
                () -> {
                    var last = latest(no, a);
                    expect(last.getVersion(), r.expectedRevision());
                    matcher.validate(r.rules());
                    PrnRouteCatalog v;
                    if ("DRAFT".equals(last.getStatus())) {
                        v = last;
                    } else {
                        v = new PrnRouteCatalog();
                        v.setTenantNo(last.getTenantNo());
                        v.setEntityNo(last.getEntityNo());
                        v.setStoreNo(last.getStoreNo());
                        v.setRouteNo(no);
                        v.setScene(last.getScene());
                        v.setVersionNo(last.getVersionNo() + 1);
                        v.setStatus("DRAFT");
                        v.setVersion(0L);
                        v.setCreatedAt(UtcTime.now());
                        v.setCreatedBy(a.actorNo());
                    }
                    v.setRules(json.write(r.rules()));
                    v.setContentHash(json.freeze(r.rules()).sha256());
                    v.setUpdatedAt(UtcTime.now());
                    if (v.getId() == null) rows.insert(v);
                    else updated(rows.updateById(v));
                    return succeeded(
                            "CREATE_ROUTE_VERSION",
                            "ROUTE_VERSION",
                            no,
                            json.freeze(
                                    Map.of(
                                            "routeNo", no,
                                            "versionNo", v.getVersionNo(),
                                            "revision", v.getVersion())));
                });
    }

    /** 发布：草稿改 ACTIVE，原生效行改 DISABLED；两行都按各自 version 条件更新。 */
    public PrintOperation publishRoute(String no, int versionNo, PublishRouteReq r, PrintActor a) {
        return ops.execute(
                a,
                "PUBLISH_ROUTE",
                json.freeze(Map.of("no", no, "versionNo", versionNo, "request", r)).sha256(),
                () -> {
                    var v = version(no, versionNo, a);
                    expect(v.getVersion(), r.expectedRevision());
                    require("DRAFT".equals(v.getStatus()) && v.getRules() != null, "print.publishedImmutable");
                    var current = active(no, a);
                    expect(current == null ? 0L : current.getVersion(), r.expectedRouteRevision());
                    var rules = rules(v);
                    matcher.validate(rules);
                    boolean fallback = false;
                    for (var rule : rules) {
                        if (rule.match().all().isEmpty()) fallback = true;
                        for (var target : rule.targets()) {
                            var p =
                                    printers.selectOne(
                                            PrintSupport.<PrnPrinter>scoped(scope(a))
                                                    .eq("printer_no", target.printerNo())
                                                    .eq("status", "ACTIVE"));
                            require(
                                    p != null
                                            && target.templateSelection()
                                                    .variantCode()
                                                    .equals("STANDARD_" + p.getPaperWidthMm()),
                                    "print.routePrinterInvalid");
                        }
                    }
                    require(fallback, "print.defaultRouteRequired");
                    var at = UtcTime.now();
                    if (current != null) {
                        current.setStatus("DISABLED");
                        current.setEffectiveTo(at);
                        current.setUpdatedAt(at);
                        updated(rows.updateById(current));
                    }
                    v.setStatus("ACTIVE");
                    v.setPublishedAt(at);
                    v.setEffectiveFrom(at);
                    v.setUpdatedAt(at);
                    updated(rows.updateById(v));
                    return succeeded(
                            "PUBLISH_ROUTE",
                            "ROUTE_VERSION",
                            no,
                            json.freeze(
                                    Map.of("routeNo", no, "versionNo", versionNo, "revision", v.getVersion())));
                });
    }

    public RouteDryRunVO dryRunRoute(String no, int versionNo, DryRunRouteReq r, PrintActor a) {
        var v = version(no, versionNo, a);
        return new RouteDryRunVO(
                matcher.match(
                        "PREVIEW",
                        json.tree(previewFacts.get(v.getScene(), r.sourceRef(), a).immutablePayload()),
                        rules(v)),
                r.sourceRef() == null ? List.of("SAMPLE_ONLY") : List.of("PREVIEW_ONLY"));
    }

    public PageData<RouteVersionVO> listRouteVersions(
            String no, ListRouteVersionsQuery q, PrintActor a) {
        latest(no, a);
        var p =
                rows.selectPage(
                        new Page<>(pageNumber(q.page()), pageSize(q.size())),
                        mine(no, a).orderByDesc("version_no"));
        return PageData.of(
                p.getRecords().stream()
                        .map(
                                v ->
                                        new RouteVersionVO(
                                                v.getRouteNo(),
                                                v.getVersionNo(),
                                                v.getStatus(),
                                                rules(v),
                                                v.getVersion()))
                        .toList(),
                p.getTotal(),
                p.getCurrent(),
                p.getSize());
    }
}

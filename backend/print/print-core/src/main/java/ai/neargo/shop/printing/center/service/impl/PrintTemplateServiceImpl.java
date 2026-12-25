package ai.neargo.shop.printing.center.service.impl;

import static ai.neargo.shop.printing.center.support.PrintSupport.*;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.printing.center.layout.*;
import ai.neargo.shop.printing.center.operation.PrintOperationService;
import ai.neargo.shop.print.core.persistence.entity.PrnTemplateCatalog;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.TemplateCatalogMapper;
import ai.neargo.shop.printing.center.support.*;
import ai.neargo.shop.printing.center.template.*;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;

@Service
public class PrintTemplateServiceImpl implements PrintTemplateService {
    /** 每个模板编号只看最新一行（每行一版）。 */
    private static final String LATEST =
            "version_no = (SELECT MAX(t2.version_no) FROM prn_template_catalog t2"
                    + " WHERE t2.tenant_no = prn_template_catalog.tenant_no"
                    + " AND t2.template_no = prn_template_catalog.template_no)";

    private final PrintPreviewFacts previewFacts;
    private final TemplateCatalogMapper rows;
    private final PrintOperationService operations;
    private final PrintJsonCodec json;
    private final PrintSceneRegistry scenes;
    private final DefaultPrintDocumentCompiler compiler;
    private final PrintTemplateResolver resolver;

    public PrintTemplateServiceImpl(
            TemplateCatalogMapper rows,
            PrintOperationService o,
            PrintJsonCodec j,
            PrintSceneRegistry s,
            DefaultPrintDocumentCompiler c,
            PrintTemplateResolver r,
            PrintPreviewFacts previewFacts) {
        this.previewFacts = previewFacts;
        this.rows = rows;
        operations = o;
        json = j;
        scenes = s;
        compiler = c;
        resolver = r;
    }

    private QueryWrapper<PrnTemplateCatalog> mine(String no, PrintActor a) {
        return PrintSupport.<PrnTemplateCatalog>owned(scope(a))
                .eq("template_no", no)
                .eq("store_no", a.storeNo());
    }

    /** 本店模板最新的一行（每行一版）。 */
    private PrnTemplateCatalog latest(String no, PrintActor a) {
        var t = rows.selectOne(mine(no, a).orderByDesc("version_no").last("LIMIT 1"));
        require(t != null, "print.notFound");
        return t;
    }

    private PrnTemplateCatalog active(String no, PrintActor a) {
        return rows.selectOne(mine(no, a).eq("status", "ACTIVE"));
    }

    private PrnTemplateCatalog version(String no, int versionNo, PrintActor a) {
        var v = rows.selectOne(mine(no, a).eq("version_no", versionNo));
        require(v != null, "print.notFound");
        return v;
    }

    private TemplateVO vo(PrnTemplateCatalog t, PrnTemplateCatalog current) {
        return new TemplateVO(
                t.getTemplateNo(),
                t.getScene(),
                t.getVariantCode(),
                t.getName(),
                t.getScopeKey(),
                current == null ? null : current.getVersionNo(),
                t.getVersionNo(),
                t.getStatus(),
                t.getVersion(),
                current == null ? 0L : current.getVersion());
    }

    private TemplateVersionVO versionVo(PrnTemplateCatalog v) {
        return new TemplateVersionVO(
                v.getTemplateNo(),
                v.getVersionNo(),
                v.getStatus(),
                v.getPayloadSchemaVersion() == null ? 0 : v.getPayloadSchemaVersion(),
                v.getPaperWidthMm() == null ? 0 : v.getPaperWidthMm(),
                v.getContent() == null ? Map.of() : json.read(v.getContent(), Map.class),
                v.getVersion());
    }

    public PageData<TemplateVO> listTemplates(ListTemplatesQuery q, PrintActor a) {
        require(a.storeNo().equals(q.storeNo()), "print.forbidden");
        QueryWrapper<PrnTemplateCatalog> query;
        if (q.scene() == null)
            query =
                    new QueryWrapper<PrnTemplateCatalog>()
                            .eq("tenant_no", a.tenantNo())
                            .eq("entity_no", a.entityNo())
                            .eq("store_no", a.storeNo());
        else
            query =
                    new QueryWrapper<PrnTemplateCatalog>()
                            .eq("scene", q.scene())
                            .eq(q.variantCode() != null, "variant_code", q.variantCode())
                            .and(
                                    n ->
                                            n.eq("scope_key", "PLATFORM")
                                                    .or(
                                                            n2 ->
                                                                    n2.eq("tenant_no", a.tenantNo())
                                                                            .eq("entity_no", a.entityNo())
                                                                            .in(
                                                                                    "scope_key",
                                                                                    "ENTITY:" + a.entityNo(),
                                                                                    "STORE:" + a.storeNo())));
        var page =
                rows.selectPage(
                        new Page<>(pageNumber(q.page()), pageSize(q.size())),
                        query.apply(LATEST).orderByDesc("id"));
        var nos = page.getRecords().stream().map(PrnTemplateCatalog::getTemplateNo).toList();
        var current = new HashMap<String, PrnTemplateCatalog>();
        if (!nos.isEmpty())
            for (var r :
                    rows.selectList(
                            new QueryWrapper<PrnTemplateCatalog>()
                                    .in("template_no", nos)
                                    .eq("status", "ACTIVE")))
                current.put(r.getTenantNo() + "|" + r.getTemplateNo(), r);
        return PageData.of(
                page.getRecords().stream()
                        .map(t -> vo(t, current.get(t.getTenantNo() + "|" + t.getTemplateNo())))
                        .toList(),
                page.getTotal(),
                page.getCurrent(),
                page.getSize());
    }

    /** 建模板＝建第 1 版草稿（名称、范围、场景、变体；内容在建版本时写）。同一范围、场景、纸宽只有一个模板。 */
    public PrintOperation createTemplate(CreateTemplateReq r, PrintActor a) {
        return operations.execute(
                a,
                "CREATE_TEMPLATE",
                json.freeze(r).sha256(),
                () -> {
                    require(a.storeNo().equals(r.storeNo()), "print.forbidden");
                    require(
                            scenes.require(r.scene()).templates().containsKey(r.variantCode()),
                            "print.variantUnavailable");
                    require(
                            r.name() != null && !r.name().isBlank() && r.name().length() <= 64,
                            "print.invalidName");
                    String scopeKey = "STORE:" + a.storeNo();
                    require(
                            rows.selectCount(
                                            PrintSupport.<PrnTemplateCatalog>owned(scope(a))
                                                    .eq("scope_key", scopeKey)
                                                    .eq("scene", r.scene())
                                                    .eq("variant_code", r.variantCode()))
                                    == 0,
                            "print.templateExists");
                    var t = new PrnTemplateCatalog();
                    t.setTenantNo(a.tenantNo());
                    t.setEntityNo(a.entityNo());
                    t.setStoreNo(a.storeNo());
                    t.setTemplateNo(no("TM"));
                    t.setScopeKey(scopeKey);
                    t.setName(r.name());
                    t.setScene(r.scene());
                    t.setVariantCode(r.variantCode());
                    t.setVersionNo(1);
                    t.setStatus("DRAFT");
                    t.setVersion(0L);
                    t.setCreatedAt(UtcTime.now());
                    t.setUpdatedAt(UtcTime.now());
                    t.setCreatedBy(a.actorNo());
                    rows.insert(t);
                    return succeeded(
                            "CREATE_TEMPLATE",
                            "TEMPLATE",
                            t.getTemplateNo(),
                            json.freeze(Map.of("templateNo", t.getTemplateNo())));
                });
    }

    /** 建版本：最新一行是未发布草稿就覆盖它，否则新增下一版草稿。expectedRevision 比最新一行的 version。 */
    public PrintOperation createTemplateVersion(
            String no, CreateTemplateVersionReq r, PrintActor a) {
        return operations.execute(
                a,
                "CREATE_TEMPLATE_VERSION",
                json.freeze(Map.of("no", no, "request", r)).sha256(),
                () -> {
                    var last = latest(no, a);
                    expect(last.getVersion(), r.expectedRevision());
                    var content = json.freeze(r.content());
                    check(last, r.paperWidthMm(), r.payloadSchemaVersion(), content);
                    require(
                            "PRINT_DOC_V1".equals(r.format()) && r.schemaVersion() == 1,
                            "print.templateFormat");
                    PrnTemplateCatalog v;
                    if ("DRAFT".equals(last.getStatus())) {
                        v = last;
                    } else {
                        v = new PrnTemplateCatalog();
                        v.setTenantNo(last.getTenantNo());
                        v.setEntityNo(last.getEntityNo());
                        v.setStoreNo(last.getStoreNo());
                        v.setTemplateNo(no);
                        v.setTemplateCode(last.getTemplateCode());
                        v.setScopeKey(last.getScopeKey());
                        v.setScene(last.getScene());
                        v.setVariantCode(last.getVariantCode());
                        v.setName(last.getName());
                        v.setVersionNo(last.getVersionNo() + 1);
                        v.setStatus("DRAFT");
                        v.setVersion(0L);
                        v.setCreatedAt(UtcTime.now());
                        v.setCreatedBy(a.actorNo());
                    }
                    v.setFormat(r.format());
                    v.setSchemaVersion(1);
                    v.setPayloadSchemaVersion(r.payloadSchemaVersion());
                    v.setPaperWidthMm(r.paperWidthMm());
                    v.setContent(content.canonicalJson());
                    v.setContentHash(content.sha256());
                    v.setCompatibleCapabilities(json.write(r.compatibleCapabilities()));
                    v.setUpdatedAt(UtcTime.now());
                    if (v.getId() == null) rows.insert(v);
                    else updated(rows.updateById(v));
                    return succeeded(
                            "CREATE_TEMPLATE_VERSION",
                            "TEMPLATE_VERSION",
                            no,
                            json.freeze(
                                    Map.of(
                                            "templateNo", no,
                                            "versionNo", v.getVersionNo(),
                                            "revision", v.getVersion())));
                });
    }

    private void check(PrnTemplateCatalog t, int width, int schema, FrozenJson content) {
        require(
                (width == 58 || width == 80)
                        && t.getVariantCode().equals("STANDARD_" + width)
                        && schema == 1,
                "print.templateMismatch");
        json.verify(content);
        compiler.validateTemplate(t.getScene(), content.canonicalJson());
    }

    public PrintOperation updateTemplateDraft(
            String no, int versionNo, UpdateTemplateDraftReq r, PrintActor a) {
        return operations.execute(
                a,
                "UPDATE_TEMPLATE_DRAFT",
                json.freeze(Map.of("no", no, "versionNo", versionNo, "request", r)).sha256(),
                () -> {
                    var v = version(no, versionNo, a);
                    expect(v.getVersion(), r.expectedRevision());
                    require("DRAFT".equals(v.getStatus()), "print.publishedImmutable");
                    var content = json.freeze(r.content());
                    check(v, r.paperWidthMm(), r.payloadSchemaVersion(), content);
                    v.setPayloadSchemaVersion(r.payloadSchemaVersion());
                    v.setPaperWidthMm(r.paperWidthMm());
                    v.setContent(content.canonicalJson());
                    v.setContentHash(content.sha256());
                    v.setCompatibleCapabilities(json.write(r.compatibleCapabilities()));
                    v.setUpdatedAt(UtcTime.now());
                    updated(rows.updateById(v));
                    return succeeded(
                            "UPDATE_TEMPLATE_DRAFT",
                            "TEMPLATE_VERSION",
                            no,
                            json.freeze(
                                    Map.of("templateNo", no, "versionNo", versionNo, "revision", v.getVersion())));
                });
    }

    /** 发布：草稿改 ACTIVE，原生效行改 DISABLED；两行都按各自 version 条件更新。 */
    public PrintOperation publishTemplate(
            String no, int versionNo, PublishTemplateReq r, PrintActor a) {
        return operations.execute(
                a,
                "PUBLISH_TEMPLATE",
                json.freeze(Map.of("no", no, "versionNo", versionNo, "request", r)).sha256(),
                () -> {
                    var v = version(no, versionNo, a);
                    expect(v.getVersion(), r.expectedRevision());
                    require("DRAFT".equals(v.getStatus()) && v.getContent() != null, "print.templateInvalid");
                    var current = active(no, a);
                    expect(current == null ? 0L : current.getVersion(), r.expectedTemplateRevision());
                    check(v, v.getPaperWidthMm(), v.getPayloadSchemaVersion(), json.freeze(v.getContent()));
                    var preview = preview(v, a, null);
                    require(preview.document() != null, "print.templateInvalid");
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
                            "PUBLISH_TEMPLATE",
                            "TEMPLATE_VERSION",
                            no,
                            json.freeze(
                                    Map.of("templateNo", no, "versionNo", versionNo, "revision", v.getVersion())));
                });
    }

    public PageData<TemplateVersionVO> listTemplateVersions(
            String no, ListTemplateVersionsQuery q, PrintActor a) {
        latest(no, a);
        var page =
                rows.selectPage(
                        new Page<>(pageNumber(q.page()), pageSize(q.size())),
                        mine(no, a).orderByDesc("version_no"));
        return PageData.of(
                page.getRecords().stream().map(this::versionVo).toList(),
                page.getTotal(),
                page.getCurrent(),
                page.getSize());
    }

    public PreviewVO previewTemplate(String no, int versionNo, PreviewTemplateReq r, PrintActor a) {
        var v = version(no, versionNo, a);
        require(v.getContent() != null, "print.templateInvalid");
        require(
                r.paperWidthMm() != null && v.getPaperWidthMm().equals(r.paperWidthMm()),
                "print.templateMismatch");
        return preview(v, a, r.sampleSourceRef());
    }

    private PreviewVO preview(PrnTemplateCatalog v, PrintActor a, PrintSourceReference reference) {
        var fact = previewFacts.get(v.getScene(), reference, a);
        var resolved =
                new ResolvedTemplate(
                        v.getTemplateNo(),
                        v.getVersionNo(),
                        null,
                        1,
                        v.getScene(),
                        v.getVariantCode(),
                        json.freeze(v.getContent()),
                        json.freeze(Map.of("scope", "DRAFT_PREVIEW")));
        var doc =
                compiler.compile(
                        fact,
                        resolved,
                        new SystemPrintSlots(
                                "PREVIEW",
                                PrintJobKind.INITIAL,
                                1,
                                Instant.EPOCH,
                                null,
                                null,
                                Set.of("预览，非真实出票"),
                                null));
        return new PreviewVO(
                v.getScene(),
                v.getVariantCode(),
                v.getPaperWidthMm(),
                1,
                v.getVersionNo(),
                doc,
                json.freeze(doc).sha256(),
                fact.ref().bizRevision(),
                reference == null ? List.of("SAMPLE_ONLY") : List.of("PREVIEW_ONLY"));
    }

    public TemplateResolutionPreviewVO previewResolution(PreviewResolutionReq r, PrintActor a) {
        require(a.storeNo().equals(r.storeNo()), "print.forbidden");
        require(r.sample() == (r.sourceRef() == null), "print.sourceMismatch");
        var selection = r.templateSelection();
        require(selection != null, "print.templateSelectionRequired");
        var fact = previewFacts.get(r.scene(), r.sourceRef(), a);
        var t =
                resolver.resolve(
                        new TemplateResolutionCommand(
                                scope(a),
                                r.scene(),
                                fact.payloadSchemaVersion(),
                                selection.variantCode(),
                                selection,
                                ResolutionPurpose.SAMPLE_PREVIEW,
                                a.dataScopes()));
        var doc =
                compiler.compile(
                        fact,
                        t,
                        new SystemPrintSlots(
                                "PREVIEW",
                                PrintJobKind.INITIAL,
                                1,
                                Instant.EPOCH,
                                null,
                                null,
                                Set.of("预览，非真实出票"),
                                null));
        return new TemplateResolutionPreviewVO(
                r.scene(), selection.variantCode(), t, doc, List.of(), Instant.now());
    }
}

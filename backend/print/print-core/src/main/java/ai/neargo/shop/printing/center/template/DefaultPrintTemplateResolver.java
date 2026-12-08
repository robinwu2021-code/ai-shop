package ai.neargo.shop.printing.center.template;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.core.persistence.entity.PrnTemplateCatalog;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.TemplateCatalogMapper;
import ai.neargo.shop.printing.center.support.*;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

import org.springframework.stereotype.Component;

@Component
public final class DefaultPrintTemplateResolver implements PrintTemplateResolver {
    private final PrintSceneRegistry scenes;
    private final PrintJsonCodec json;
    private final TemplateCatalogMapper templates;

    public DefaultPrintTemplateResolver(
            PrintSceneRegistry s, PrintJsonCodec j, TemplateCatalogMapper t) {
        scenes = s;
        json = j;
        templates = t;
    }

    public ResolvedTemplate resolve(TemplateResolutionCommand c) {
        var scene = scenes.require(c.scene());
        var selection = c.selection();
        String variant = selection != null ? selection.variantCode() : c.variantCode();
        if (!scene.templates().containsKey(variant))
            throw new PrintFailure("print.variantUnavailable");
        if (selection != null && selection.mode() == TemplateSelectionMode.PINNED_VERSION) {
            // 指定版本：编号＋序号；发布过的版本（生效或已被新版替下）才能用
            var v =
                    selection.templateNo() == null || selection.templateVersion() == null
                            ? null
                            : templates.selectOne(
                                    new QueryWrapper<PrnTemplateCatalog>()
                                            .eq("tenant_no", c.scope().tenantNo())
                                            .eq("template_no", selection.templateNo())
                                            .eq("version_no", selection.templateVersion()));
            if (v == null || v.getPublishedAt() == null || !visible(v, c))
                throw new PrintFailure("print.pinnedTemplateUnavailable");
            return result(v, c);
        }
        for (String level : new String[] {"STORE", "ENTITY", "PLATFORM"}) {
            var q =
                    new QueryWrapper<PrnTemplateCatalog>()
                            .eq("scene", c.scene())
                            .eq("variant_code", variant)
                            .eq(
                                    "scope_key",
                                    level.equals("STORE")
                                            ? "STORE:" + c.scope().storeNo()
                                            : level.equals("ENTITY")
                                                    ? "ENTITY:" + c.scope().entityNo()
                                                    : "PLATFORM")
                            .eq("status", "ACTIVE");
            if (!level.equals("PLATFORM"))
                q.eq("tenant_no", c.scope().tenantNo()).eq("entity_no", c.scope().entityNo());
            if (level.equals("STORE")) q.eq("store_no", c.scope().storeNo());
            var found = templates.selectList(q.orderByAsc("template_no").last("LIMIT 2"));
            if (found.size() > 1) throw new PrintFailure("print.templateAmbiguous");
            if (!found.isEmpty()) return result(found.getFirst(), c);
        }
        var b = scene.templates().get(variant);
        if (c.payloadSchemaVersion() != b.path("payloadSchemaVersion").asInt())
            throw new PrintFailure("print.schemaMismatch");
        return new ResolvedTemplate(
                null,
                null,
                b.path("definitionKey").asText(),
                c.payloadSchemaVersion(),
                c.scene(),
                variant,
                json.freeze(b.path("content")),
                json.freeze(
                        java.util.Map.of(
                                "scope", "BUILTIN", "key", b.path("definitionKey").asText())));
    }

    private boolean visible(PrnTemplateCatalog t, TemplateResolutionCommand c) {
        return "PLATFORM".equals(t.getScopeKey())
                || (c.scope().tenantNo().equals(t.getTenantNo())
                        && c.scope().entityNo().equals(t.getEntityNo())
                        && (("ENTITY:" + c.scope().entityNo()).equals(t.getScopeKey())
                                || c.scope().storeNo().equals(t.getStoreNo())));
    }

    private ResolvedTemplate result(PrnTemplateCatalog v, TemplateResolutionCommand c) {
        if (!v.getScene().equals(c.scene())
                || !v.getVariantCode().equals(c.variantCode())
                || v.getPayloadSchemaVersion() == null
                || v.getPayloadSchemaVersion() != c.payloadSchemaVersion())
            throw new PrintFailure("print.templateMismatch");
        return new ResolvedTemplate(
                v.getTemplateNo(),
                v.getVersionNo(),
                null,
                c.payloadSchemaVersion(),
                v.getScene(),
                v.getVariantCode(),
                json.freeze(v.getContent()),
                json.freeze(
                        java.util.Map.of(
                                "scope", v.getScopeKey(), "version", v.getVersionNo())));
    }
}

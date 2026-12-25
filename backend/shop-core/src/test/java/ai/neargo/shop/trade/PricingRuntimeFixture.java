package ai.neargo.shop.trade;

import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.common.pricing.PricingCapabilities;
import ai.neargo.shop.common.pricing.PricingConfigCompiler;
import ai.neargo.shop.common.pricing.PricingRuleCatalog;
import ai.neargo.shop.common.pricing.SystemConstraints;
import ai.neargo.shop.trade.policy.PricingDefinitions.StoreRevision;
import ai.neargo.shop.trade.policy.PricingDefinitions.TemplateRevision;
import ai.neargo.shop.trade.policy.PricingRuntimeConfigPolicy;
import java.nio.file.Files;
import java.nio.file.Path;
import tools.jackson.databind.json.JsonMapper;

/** Frozen publication fixtures; these are never registered as production owner capability providers. */
final class PricingRuntimeFixture {
    private PricingRuntimeFixture() { }
    static final PricingCapabilities CAPS = new PricingCapabilities(8, 4, true, true, true);
    static StoreRevision revision() throws Exception {
        return revision("FOOD");
    }

    static StoreRevision revision(String industry) throws Exception {
        var json = JsonMapper.builder().build();
        String definition = json.readTree(Files.readString(Path.of("../../docs/technical/design/schema/"
                + "pricing-merchant-tax-initial-data.example.json"))).path("industryTemplates").get(0)
                .path("definition").toString();
        var config = new PricingConfigCompiler().compile(definition, "{}", SystemConstraints.standard(), CAPS).config();
        String engine = PricingRuleCatalog.registryVersion(3);
        String catalog = PricingRuntimeConfigPolicy.catalogHash(config);
        var template = new TemplateRevision("TEMPLATE", "TR", 1, industry, 3, config.canonicalJson(),
                Digests.sha256Hex(config.canonicalJson()), engine, catalog, null);
        return new StoreRevision("CONF", "R", 1, industry, 3, "{}", config.canonicalJson(), config.configHash(), engine,
                catalog, null, null, template);
    }

    static StoreRevision with(StoreRevision r, Integer schema, String effective, String hash, String catalog) {
        return new StoreRevision(r.configNo(), r.revisionNo(), r.revision(), r.industryCode(), schema, r.override(),
                effective, hash, r.engineSpecVersion(), catalog, null, null, r.template());
    }

    static StoreRevision withTemplateHash(StoreRevision r, String hash) {
        var t = r.template();
        return new StoreRevision(r.configNo(), r.revisionNo(), r.revision(), r.industryCode(), r.schemaVersion(),
                r.override(), r.effective(), r.effectiveHash(), r.engineSpecVersion(), r.ruleCatalogVersion(),
                null, null, new TemplateRevision(t.templateNo(), t.revisionNo(), t.revision(), t.industryCode(),
                        t.schemaVersion(), t.definition(), hash, t.engineSpecVersion(), t.ruleCatalogVersion(), null));
    }
}

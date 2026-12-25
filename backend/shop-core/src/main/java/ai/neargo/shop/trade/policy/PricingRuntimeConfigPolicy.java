package ai.neargo.shop.trade.policy;

import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.common.pricing.EffectivePricingConfig;
import ai.neargo.shop.common.pricing.PricingCapabilities;
import ai.neargo.shop.common.pricing.PricingConfigCompiler;
import ai.neargo.shop.common.pricing.PricingRuleCatalog;
import ai.neargo.shop.common.pricing.SystemConstraints;
import ai.neargo.shop.trade.policy.PricingDefinitions.StoreRevision;
import java.nio.charset.StandardCharsets;
import java.util.TreeMap;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Rebuilds the same schema3 publication from frozen inputs and current actual capabilities. */
public final class PricingRuntimeConfigPolicy {
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();
    private PricingRuntimeConfigPolicy() { }
    public static EffectivePricingConfig verify(StoreRevision row, PricingCapabilities capabilities) {
        require(row != null && row.template() != null && capabilities != null);
        var template = row.template();
        require(Integer.valueOf(3).equals(row.schemaVersion()) && Integer.valueOf(3).equals(template.schemaVersion())
                && row.industryCode().equals(template.industryCode()));
        bounded(template.definition());
        bounded(row.override());
        bounded(row.effective());
        require(Digests.sha256Hex(template.definition()).equals(template.definitionHash()));
        var definition = new PricingConfigCompiler().compileDefinition(
                template.definition(), SystemConstraints.standard());
        require(definition.valid() && definition.config().canonicalJson().equals(template.definition())
                && catalogHash(definition.config()).equals(template.ruleCatalogVersion()));
        // A valid platform definition is not executable authority; the store override is always recompiled.
        var compilation = new PricingConfigCompiler().compile(
                template.definition(), row.override(), SystemConstraints.standard(), capabilities);
        require(compilation.valid());
        var config = compilation.config();
        require(config.definition().schemaVersion() == 3 && config.canonicalJson().equals(row.effective())
                && config.configHash().equals(row.effectiveHash()));
        String registry = PricingRuleCatalog.registryVersion(3);
        String catalog = catalogHash(config);
        require(registry.equals(row.engineSpecVersion()) && registry.equals(template.engineSpecVersion())
                && catalog.equals(row.ruleCatalogVersion()) && catalog.equals(template.ruleCatalogVersion()));
        return config;
    }
    public static String catalogHash(EffectivePricingConfig config) {
        return Digests.sha256Hex(canonical(JSON.valueToTree(config.rules())));
    }
    static String canonical(JsonNode node) {
        if (node.isObject()) {
            var fields = new TreeMap<String, JsonNode>();
            node.properties().forEach(field -> fields.put(field.getKey(), field.getValue()));
            var result = JSON.createObjectNode();
            fields.forEach((name, value) -> result.set(name, JSON.readTree(canonical(value))));
            return result.toString();
        }
        if (node.isArray()) {
            var result = JSON.createArrayNode(); node.forEach(item -> result.add(JSON.readTree(canonical(item))));
            return result.toString();
        }
        return node.toString();
    }
    private static void bounded(String value) {
        require(value != null && !value.isBlank() && value.getBytes(StandardCharsets.UTF_8).length <= 1048576);
    }
    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid current pricing publication");
    }
}

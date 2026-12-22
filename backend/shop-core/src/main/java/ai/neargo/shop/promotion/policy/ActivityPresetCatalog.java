package ai.neargo.shop.promotion.policy;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 预置目录，随版本发布（会员营销库表评审决议第 14 项）：内容在 {@code promotion/activity-presets.json}，改目录就改那个文件。
 * 开放哪几条看配置，见 {@link PromotionFeatureGate#presetEnabled}。
 */
@Component
public class ActivityPresetCatalog {
    public static final String ACTIVITY = "ACTIVITY";
    public static final String PAID_PRODUCT = "PAID_PRODUCT";
    private static final String RESOURCE = "promotion/activity-presets.json";
    /** 付费权益产品的建议里没有分类 */
    private static final String PAID_PRODUCT_CATEGORY = "付费权益产品";

    private final Map<String, List<ActivityPreset>> byKind = new HashMap<>();

    public ActivityPresetCatalog(ObjectMapper json) throws IOException {
        JsonNode root;
        try (var in = new ClassPathResource(RESOURCE).getInputStream()) {
            root = json.readTree(in);
        }
        for (String kind : List.of(ACTIVITY, PAID_PRODUCT)) {
            List<ActivityPreset> rows = new ArrayList<>();
            root.path(kind).forEach(schema -> rows.add(preset(kind, schema)));
            rows.sort(Comparator.comparing(ActivityPreset::templateCode)
                    .thenComparing(Comparator.comparingInt(ActivityPreset::templateVersion).reversed()));
            byKind.put(kind, List.copyOf(rows));
        }
    }

    /** 一类预置，按编号排；同一编号新版在前 */
    public List<ActivityPreset> list(String catalogKind) {
        return byKind.getOrDefault(catalogKind, List.of());
    }

    private static ActivityPreset preset(String kind, JsonNode schema) {
        return new ActivityPreset(schema.path("templateCode").asText(), schema.path("templateVersion").asInt(), kind,
                schema.path("category").asText(PAID_PRODUCT_CATEGORY), schema.path("name").asText(),
                texts(schema.path("industryTags")), texts(schema.path("requiredCapabilities")), schema);
    }

    private static List<String> texts(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(node -> values.add(node.asText()));
        return List.copyOf(values);
    }
}

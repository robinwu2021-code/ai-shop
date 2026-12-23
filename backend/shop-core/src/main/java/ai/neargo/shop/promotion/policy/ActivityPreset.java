package ai.neargo.shop.promotion.policy;

import java.util.List;
import tools.jackson.databind.JsonNode;

/** 一条预置：活动或付费权益产品的起稿建议。它存在不代表能执行，也不代表已经开放。 */
public record ActivityPreset(String templateCode, int templateVersion, String catalogKind, String category, String name,
                             List<String> industryTags, List<String> requiredCapabilities, JsonNode draftSchema) {
}

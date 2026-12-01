package ai.neargo.shop.product.service.impl;

import java.util.List;
import java.util.Map;

/**
 * 规格固化的纯计算结果（{@link SpecBaker#bake}）：固化后的 spec_groups、有没有改动、
 * 每组的旧文案 → 新文案、每组的文案 → 取值编号、认不出的选项。
 */
public record BakedSpecs(String specGroupsJson, boolean changed, List<Map<String, String>> relabelByGroup,
                         List<Map<String, String>> valueNoByGroup, List<String> unresolved) {
}

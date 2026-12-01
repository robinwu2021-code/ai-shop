package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.product.dto.SpecTemplateVO;
import ai.neargo.shop.product.service.SpecLibraryService;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 上架前的规格固化（与旧 {@code bakeForPublish / bakeSpecs} 同口径）：按规格库把规格组名与选项文案换成当前的，
 * 选项按 code 认身份；SKU 快照的文案与取值编号跟着换。解析不动的老快照跳过，认不出的选项点名拒绝上架。
 * spec_groups 的读写沿用旧实现的 Jackson 2 树，保证写出的字节不变。
 */
@Component
public class SpecBaker {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SpecBaker.class);
    private static final com.fasterxml.jackson.databind.ObjectMapper TREE = new com.fasterxml.jackson.databind.ObjectMapper();

    private final SpecLibraryService library;
    private final SkuMapper skus;
    private final ObjectMapper json;

    public SpecBaker(SpecLibraryService library, SkuMapper skus, ObjectMapper json) {
        this.library = library;
        this.skus = skus;
        this.json = json;
    }

    /** 落库：改商品的 spec_groups（只改对象，调用方写回）与 SKU 快照；有认不出的选项抛 GOODS_SPEC_UNRESOLVED */
    public void bakeForPublish(PrdGoods g) {
        if (g.getSpecGroups() == null || g.getSpecGroups().isBlank()) {
            return;
        }
        BakedSpecs baked = bake(g.getEntityNo(), g.getCategoryNo(), g.getSpecGroups());
        if (baked == null) {
            log.warn("[上架烘焙] spec_groups 解析失败，跳过烘焙照原样上架：goods={}", g.getGoodsNo());
            return;
        }
        if (!baked.unresolved().isEmpty()) {
            throw BizException.of(ErrorCode.GOODS_SPEC_UNRESOLVED,
                    String.join("、", baked.unresolved().stream().distinct().toList()));
        }
        if (baked.changed()) {
            g.setSpecGroups(baked.specGroupsJson());
        }
        List<PrdSku> rows = DataScopeContext.executeWithoutScope(() -> skus.selectList(Wrappers.<PrdSku>lambdaQuery()
                .eq(PrdSku::getGoodsNo, g.getGoodsNo())));
        rows.forEach(sku -> rebakeSku(sku, baked));
    }

    /** 纯计算；解析不动返回 null */
    public BakedSpecs bake(String entityNo, String categoryNo, String specGroupsJson) {
        ArrayNode groups;
        try {
            groups = (ArrayNode) TREE.readTree(specGroupsJson);
        } catch (Exception e) {
            return null;
        }
        List<String> unresolved = new ArrayList<>();
        List<Map<String, String>> relabels = new ArrayList<>();
        List<Map<String, String>> valueNos = new ArrayList<>();
        Map<String, SpecTemplateVO> byDim = null;
        boolean changed = false;
        for (JsonNode node : groups) {
            if (!(node instanceof ObjectNode group) || group.path("templateNo").asText("").isBlank()) {
                relabels.add(Map.of());
                valueNos.add(Map.of());
                continue;
            }
            if (byDim == null) {
                byDim = library.templatesForCategory(entityNo, categoryNo).stream()
                        .collect(Collectors.toMap(SpecTemplateVO::templateNo, v -> v, (a, b) -> a));
            }
            changed |= bakeGroup(entityNo, group, byDim, unresolved, relabels, valueNos);
        }
        try {
            return new BakedSpecs(changed ? TREE.writeValueAsString(groups) : specGroupsJson, changed, relabels, valueNos,
                    unresolved);
        } catch (Exception e) {
            throw new IllegalStateException(e); // 刚解析成功的树写不回去 = 编程错误
        }
    }

    /** 一组规格：组名换成规格库的；选项按 code 换文案；解析取值编号。返回这组有没有改动 */
    private boolean bakeGroup(String entityNo, ObjectNode group, Map<String, SpecTemplateVO> byDim, List<String> unresolved,
                              List<Map<String, String>> relabels, List<Map<String, String>> valueNos) {
        String dimNo = group.path("templateNo").asText();
        String groupName = group.path("name").asText("");
        SpecTemplateVO vo = byDim.get(dimNo);
        Map<String, String> codeToLabel = new LinkedHashMap<>();
        boolean changed = false;
        if (vo != null) {
            changed = !vo.name().equals(groupName);
            group.put("name", vo.name());
            vo.options().forEach(o -> codeToLabel.put(o.code() == null ? "" : o.code(), o.label()));
        } else if (library.dimUsable(dimNo)) {
            // 类目没绑、但维度仍可用（商家自建 / 换过类目）：按维度的取值认
            library.valuesOfDim(entityNo, dimNo).forEach(o -> codeToLabel.put(o.code() == null ? "" : o.code(), o.label()));
        } else {
            unresolved.add(groupName + "（该规格已停用）");
            relabels.add(Map.of());
            valueNos.add(Map.of());
            return false;
        }
        String shown = vo != null ? vo.name() : groupName;
        Map<String, String> relabel = new LinkedHashMap<>();
        List<String> labels = relabelOptions(group, codeToLabel, shown, unresolved, relabel);
        Map<String, String> resolved = library.resolveValueNos(entityNo, dimNo, labels);
        for (String label : labels) {
            if (resolved.get(label) == null && !unresolved.contains(shown + "·" + label)) {
                unresolved.add(shown + "·" + label);
            }
        }
        relabels.add(relabel);
        valueNos.add(resolved);
        return changed || !relabel.isEmpty();
    }

    /** 有 code 按 code 找（文案会变，code 是身份）；没 code 的老数据按文案原样试。返回固化后的文案 */
    private static List<String> relabelOptions(ObjectNode group, Map<String, String> codeToLabel, String shown,
                                               List<String> unresolved, Map<String, String> relabel) {
        ArrayNode options = (ArrayNode) group.get("options");
        ArrayNode codes = group.get("optionCodes") instanceof ArrayNode ca ? ca : null;
        List<String> labels = new ArrayList<>();
        for (int i = 0; options != null && i < options.size(); i++) {
            String old = options.get(i).asText();
            String code = codes != null && i < codes.size() ? codes.get(i).asText() : null;
            String now = code != null && !code.isBlank() ? codeToLabel.get(code)
                    : (codeToLabel.containsValue(old) ? old : null);
            if (now == null) {
                unresolved.add(shown + "·" + old);
            } else if (!now.equals(old)) {
                options.set(i, TREE.getNodeFactory().textNode(now));
                relabel.put(old, now);
            }
            labels.add(now == null ? old : now);
        }
        return labels;
    }

    /** SKU 快照跟上：文案按组内映射换，身份按新文案重解析（位置 = 第 i 组）；只改三列，带版本号 */
    private void rebakeSku(PrdSku sku, BakedSpecs baked) {
        List<String> values = readList(sku.getOptionValues());
        if (values.isEmpty()) {
            return;
        }
        boolean changed = false;
        List<String> newValues = new ArrayList<>(values);
        List<String> newNos = new ArrayList<>();
        for (int i = 0; i < newValues.size(); i++) {
            Map<String, String> relabel = i < baked.relabelByGroup().size() ? baked.relabelByGroup().get(i) : Map.of();
            if (relabel.containsKey(newValues.get(i))) {
                newValues.set(i, relabel.get(newValues.get(i)));
                changed = true;
            }
            Map<String, String> nos = i < baked.valueNoByGroup().size() ? baked.valueNoByGroup().get(i) : Map.of();
            newNos.add(nos.get(newValues.get(i)));
        }
        String nosJson = json.writeValueAsString(newNos);
        if (!changed && nosJson.equals(sku.getOptionValueNos())) {
            return;
        }
        String valuesJson = json.writeValueAsString(newValues);
        int n = DataScopeContext.executeWithoutScope(() -> skus.update(null, Wrappers.<PrdSku>lambdaUpdate()
                .set(PrdSku::getOptionValues, valuesJson).set(PrdSku::getOptionValueNos, nosJson)
                .set(PrdSku::getSpec, String.join(" · ", newValues)).setSql("version = version + 1")
                .eq(PrdSku::getId, sku.getId()).eq(PrdSku::getVersion, sku.getVersion())));
        if (n != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    /** option_values 那种字符串数组；坏 JSON 当空 —— 固化对老数据要宽 */
    private static List<String> readList(String raw) {
        List<String> out = new ArrayList<>();
        try {
            TREE.readTree(raw == null || raw.isBlank() ? "[]" : raw).forEach(n -> out.add(n.isNull() ? null : n.asText()));
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }
}

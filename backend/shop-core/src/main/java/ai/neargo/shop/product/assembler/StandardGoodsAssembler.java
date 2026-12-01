package ai.neargo.shop.product.assembler;

import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.dto.OpsCategoryVO;
import ai.neargo.shop.product.dto.SpuStdVO;
import ai.neargo.shop.product.service.CategoryService;
import ai.neargo.shop.product.service.MerchantGoodsService;
import ai.neargo.shop.store.entity.PrdStandardGoods;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** 平台标准品（{@code prd_standard_goods}）的 VO 组装与 JSON 列读写；脏 JSON 一律按空处理，不让搜索与列表读失败。 */
@Component
public class StandardGoodsAssembler {

    private final ObjectMapper json;
    private final CategoryService categories;

    public StandardGoodsAssembler(ObjectMapper json, CategoryService categories) {
        this.json = json;
        this.categories = categories;
    }

    /** 类目名批量拼：表上只存 categoryNo。类目总量有限，一次取全表比按需查 N 次划算 */
    public List<SpuStdVO> vos(List<PrdStandardGoods> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, String> names = categories.list(null, null, true).stream()
                .collect(Collectors.toMap(OpsCategoryVO::categoryNo, OpsCategoryVO::name, (a, b) -> a));
        return rows.stream().map(t -> vo(t, names)).toList();
    }

    private SpuStdVO vo(PrdStandardGoods t, Map<String, String> categoryNames) {
        return new SpuStdVO(t.getStdNo(), t.getCategoryNo(), categoryNames.get(t.getCategoryNo()), t.getTitle(),
                read(t.getTitleI18n(), new TypeReference<Map<String, String>>() { }, Map.of()), t.getSubtitle(), t.getCover(),
                read(t.getImages(), new TypeReference<List<String>>() { }, List.of()),
                read(t.getSpecGroups(), new TypeReference<List<GoodsVO.SpecGroupVO>>() { }, List.of()),
                t.getKeywords(), t.getStatus(), t.getRefCount() == null ? 0 : t.getRefCount(), t.getBarcode(), t.getSource());
    }

    /** 规格组落库形状：name、options、optionCodes，有模板号时带 templateNo；没有规格组存 "[]" */
    public String specGroups(List<MerchantGoodsService.SpecGroup> groups) {
        if (groups == null || groups.isEmpty()) {
            return "[]";
        }
        return write(groups.stream().map(g -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", g.name());
            m.put("options", g.options() == null ? List.of() : g.options());
            m.put("optionCodes", g.optionCodes() == null ? List.of() : g.optionCodes());
            if (g.templateNo() != null && !g.templateNo().isBlank()) {
                m.put("templateNo", g.templateNo());
            }
            return m;
        }).toList());
    }

    public String map(Map<String, String> m) {
        return m == null || m.isEmpty() ? null : write(m);
    }

    public String write(Object v) {
        try {
            return json.writeValueAsString(v == null ? List.of() : v);
        } catch (RuntimeException e) {
            return "[]";
        }
    }

    private <T> T read(String raw, TypeReference<T> type, T empty) {
        if (raw == null || raw.isBlank()) {
            return empty;
        }
        try {
            return json.readValue(raw, type);
        } catch (RuntimeException e) {
            return empty;
        }
    }
}

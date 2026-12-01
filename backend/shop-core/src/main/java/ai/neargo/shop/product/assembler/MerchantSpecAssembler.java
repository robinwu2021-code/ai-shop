package ai.neargo.shop.product.assembler;

import ai.neargo.shop.product.service.SpecLibraryService.SpecDimVO;
import ai.neargo.shop.product.service.SpecLibraryService.SpecValueVO;
import ai.neargo.shop.store.entity.PrdSpecDim;
import ai.neargo.shop.store.entity.PrdSpecValue;
import java.util.List;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 门店交易库规格维度、规格值 → 对外 VO（字段与旧规格库服务返回的完全一致）。 */
public final class MerchantSpecAssembler {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {
    };

    private MerchantSpecAssembler() {
    }

    public static SpecDimVO dim(PrdSpecDim d, List<SpecValueVO> values) {
        return new SpecDimVO(d.getDimNo(), d.getCode(), d.getName(), d.getValueType(), d.getUnit(), d.getUsageType(),
                d.getUniversal() != null && d.getUniversal() == 1, d.getScope(), d.getEntityNo(),
                d.getSort() == null ? 100 : d.getSort(), d.getStatus(), values.size(), 0, values);
    }

    public static SpecValueVO value(PrdSpecValue v) {
        return new SpecValueVO(v.getValueNo(), v.getDimNo(), v.getCode(), v.getLabel(), v.getNumericValue(),
                v.getNumericUnit(), aliases(v.getAliases()), v.getScope(), v.getEntityNo(),
                v.getSort() == null ? 100 : v.getSort(), v.getStatus(), 0);
    }

    /** 别名是 JSON 字符串数组；脏数据按「没有别名」处理，不让整张规格库读失败 */
    public static List<String> aliases(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            return JSON.readValue(raw, STRINGS);
        } catch (RuntimeException e) {
            return List.of();
        }
    }
}

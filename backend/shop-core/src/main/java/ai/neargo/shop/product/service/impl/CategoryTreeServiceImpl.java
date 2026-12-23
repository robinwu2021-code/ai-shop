package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.CategoryStates.ACTIVE;

import ai.neargo.shop.product.dto.CategoryVO;
import ai.neargo.shop.product.service.CategoryTreeService;
import ai.neargo.shop.store.entity.PrdCategory;
import ai.neargo.shop.store.mapper.GoodsMappers.CategoryMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 平台类目树，读门店交易库生成的 {@link CategoryMapper}（重构方案 S1 第一个入口）。
 *
 * <p>缓存名 {@code categoryTree}：运营端保存、归档类目时按同名整组失效（{@code CategoryServiceImpl} 的 {@code @CacheEvict}）。
 */
@Service
public class CategoryTreeServiceImpl implements CategoryTreeService {

    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {
    };

    private final CategoryMapper categories;
    private final ObjectMapper json;

    public CategoryTreeServiceImpl(CategoryMapper categories, ObjectMapper json) {
        this.categories = categories;
        this.json = json;
    }

    @Override
    @Cacheable("categoryTree")
    public List<CategoryVO> tree() {
        // 一次查全量再在内存里建树：类目通常几十条，分层查询反而更慢
        List<PrdCategory> all = categories.selectList(Wrappers.<PrdCategory>lambdaQuery()
                .eq(PrdCategory::getStatus, ACTIVE)
                .orderByAsc(PrdCategory::getSort));
        Map<String, List<PrdCategory>> byParent = all.stream()
                .filter(c -> !blank(c.getParentNo()))
                .collect(Collectors.groupingBy(PrdCategory::getParentNo));
        return all.stream()
                .filter(c -> blank(c.getParentNo()))
                .sorted(BY_SORT)
                .map(c -> node(c, byParent))
                .toList();
    }

    private static final Comparator<PrdCategory> BY_SORT = Comparator.comparingInt(c -> nz(c.getSort()));

    private CategoryVO node(PrdCategory c, Map<String, List<PrdCategory>> byParent) {
        List<CategoryVO> children = byParent.getOrDefault(c.getCategoryNo(), List.of()).stream()
                .sorted(BY_SORT)
                .map(x -> node(x, byParent))
                .toList();
        return new CategoryVO(c.getCategoryNo(), c.getParentNo(), nz(c.getLevel()), c.getName(), c.getIcon(),
                nz(c.getSort()), c.getTemplate(), blank(c.getRequiredCode()) ? null : c.getRequiredCode(),
                qualifications(c.getQualificationRequired()), children);
    }

    /** 资质要求是 JSON 字符串数组；脏数据按「无要求」处理，不让整棵树读失败。 */
    private List<String> qualifications(String raw) {
        if (blank(raw)) {
            return List.of();
        }
        try {
            return json.readValue(raw, STRINGS);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static boolean blank(String v) {
        return v == null || v.isBlank();
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}

package ai.neargo.shop.product.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.product.dto.CategoryVO;
import ai.neargo.shop.store.entity.PrdCategory;
import ai.neargo.shop.store.mapper.GoodsMappers.CategoryMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 平台类目树读门店交易库生成的 {@link CategoryMapper}（重构方案 S1 第一个入口）。 */
class CategoryTreeServiceImplTest {

    private static PrdCategory category(String no, String parent, int level, int sort, String quals) {
        PrdCategory c = new PrdCategory();
        c.setCategoryNo(no);
        c.setParentNo(parent);
        c.setLevel(level);
        c.setSort(sort);
        c.setName("类目" + no);
        c.setRequiredCode(" ");
        c.setQualificationRequired(quals);
        c.setStatus("ACTIVE");
        return c;
    }

    @Test
    void builds_the_tree_from_the_generated_mapper_in_sort_order() {
        CategoryMapper mapper = mock(CategoryMapper.class);
        when(mapper.selectList(any())).thenReturn(List.of(
                category("C2", null, 1, 2, null),
                category("C1", "", 1, 1, "[\"FOOD_LICENSE\"]"),
                category("C12", "C1", 2, 2, "not-json"),
                category("C11", "C1", 2, 1, null)));

        List<CategoryVO> tree = new CategoryTreeServiceImpl(mapper, JsonMapper.builder().build()).tree();

        assertThat(tree).extracting(CategoryVO::categoryNo).containsExactly("C1", "C2");
        assertThat(tree.get(0).children()).extracting(CategoryVO::categoryNo).containsExactly("C11", "C12");
        assertThat(tree.get(0).qualifications()).containsExactly("FOOD_LICENSE");
        assertThat(tree.get(0).requiredCode()).isNull();
        assertThat(tree.get(0).children().get(1).qualifications()).isEmpty();
    }
}

package ai.neargo.shop.food.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.food.config.FoodIndustryTables;
import com.baomidou.mybatisplus.annotation.TableName;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;

/**
 * TDD-餐饮自带库存账退役：餐饮自带的库存账与出品扣料账都已删，库存一律走独立库存服务。
 * 退役的表不再有实体，谁再映射回来这里就红。
 */
class FoodLocalStockRetiredGuardTest {
    @Test
    void noEntityMapsARetiredTable() throws ClassNotFoundException {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(TableName.class));
        var tables = new TreeSet<String>();
        for (var found : scanner.findCandidateComponents("ai.neargo.shop.food.entity"))
            tables.add(Class.forName(found.getBeanClassName()).getAnnotation(TableName.class).value());
        assertThat(tables).contains("fnb_check");
        assertThat(tables).doesNotContainAnyElementsOf(FoodIndustryTables.retired());
    }
}

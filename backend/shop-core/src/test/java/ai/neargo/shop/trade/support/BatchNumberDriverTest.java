package ai.neargo.shop.trade.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class BatchNumberDriverTest {
    @Test
    void separatesOrderAndRefundListsEvenWhenOneIsEmpty() {
        var source = new BatchNumberDriver().createSqlSource(new MybatisConfiguration(),
                "<script>SELECT id FROM sample WHERE id IN " + BatchNumberDriver.NUMBERS
                        + " OR id IN " + BatchNumberDriver.FULL + "</script>", Map.class);
        var one = source.getBoundSql(Map.of("nos", List.of("A"), "full", List.of("B")));
        var two = source.getBoundSql(Map.of("nos", List.of("C", "D"), "full", List.of()));
        assertThat(one.getAdditionalParameter("batchNo0")).isEqualTo("A");
        assertThat(one.getAdditionalParameter("fullNo0")).isEqualTo("B");
        assertThat(two.getAdditionalParameter("batchNo1")).isEqualTo("D");
        assertThat(two.getSql()).contains("IN (NULL)");
    }

    @Test
    void cachesOnlyPlaceholdersAcrossThreadsAndBranches() {
        var query = new BatchNumberDriver().createSqlSource(new MybatisConfiguration(),
                "<script>SELECT id FROM sample WHERE id IN " + BatchNumberDriver.NUMBERS
                        + "<if test='repeat'> OR other_id IN " + BatchNumberDriver.NUMBERS + "</if></script>",
                Map.class);
        IntStream.range(0, 100).parallel().forEach(i -> {
            var value = "ref'" + i;
            var bound = query.getBoundSql(Map.of("nos", List.of(value), "repeat", i % 2 == 0));
            assertThat(bound.getParameterMappings()).hasSize(i % 2 == 0 ? 2 : 1);
            assertThat(bound.getAdditionalParameter("batchNo0")).isEqualTo(value);
            assertThat(bound.getSql()).doesNotContain(value);
        });
        var empty = query.getBoundSql(Map.of("nos", List.of(), "repeat", false));
        assertThat(empty.getSql()).contains("IN (NULL)");
        var large = IntStream.range(0, 513).mapToObj(String::valueOf).toList();
        var fallback = query.getBoundSql(Map.of("nos", large, "repeat", false));
        assertThat(fallback.getParameterMappings()).hasSize(513);
    }
}

package ai.neargo.shop.food.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 餐饮点餐主链迁行业库（TDD-餐饮点餐主链 §2 M0）：还挂在主数据源上的 Mapper 只准变少。
 *
 * <p>不带标记的 {@code BaseMapper} 落在主数据源；{@code TradeTableMapper} 在交易库，由 {@link FoodTradeHandleGuardTest} 管；
 * 只有 {@code IndustryTableMapper} 在行业库。每搬一组表就从名单里删掉对应的行；
 * 新写的持久层要直接放行业库，所以名单里多出一行就是红的。
 * 名单里留着已经不存在的行也是红的：不删的话，那个名字以后再加回来就免检了。
 */
class FoodMainDatasourceMapperRosterTest {
    private static final Pattern MAIN_DATASOURCE_MAPPER =
            Pattern.compile("interface\\s+(\\w+)\\s+extends\\s+BaseMapper\\s*<");
    private static final Path ROSTER = Path.of("src/test/resources/arch/main-datasource-mappers.txt");

    @Test
    void mappersOnTheMainDatasourceOnlyShrink() throws IOException {
        var actual = new TreeSet<String>();
        for (Path file : FoodSources.mainJavaFiles()) {
            Matcher matcher = MAIN_DATASOURCE_MAPPER.matcher(Files.readString(file));
            while (matcher.find()) {
                actual.add(file.getFileName() + "#" + matcher.group(1));
            }
        }
        var roster = new TreeSet<String>();
        try (Stream<String> lines = Files.lines(ROSTER)) {
            lines.map(String::trim).filter(line -> !line.isEmpty() && !line.startsWith("#")).forEach(roster::add);
        }
        assertThat(difference(actual, roster))
                .as("新挂到主数据源的 Mapper：新写的持久层放行业库（IndustryTableMapper）")
                .isEmpty();
        assertThat(difference(roster, actual))
                .as("名单里已经不存在的行：从 %s 删掉", ROSTER)
                .isEmpty();
    }

    private static List<String> difference(TreeSet<String> left, TreeSet<String> right) {
        return left.stream().filter(item -> !right.contains(item)).toList();
    }
}

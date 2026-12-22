package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 商品上的 {@code on_sale} 是门店层的汇总，只由 {@code StoreShelfRows#settle} 写（TDD-上下架以门店层为准 AC7）。
 *
 * <p>别处直接赋值，商品值就和「哪家店在卖」对不上：商品在售却没有一家店卖，或者平台压下的货被带回来，而这些都不报错。
 * 要改变在不在售，调 {@code StoreShelfRows} 上说明「门店层发生了什么」的那几个方法。
 *
 * <p>扫描面：{@code backend} 与 {@code backend-plugins} 的全部主代码。整行注释不算。
 */
@DisplayName("架构 · 商品的在售值只有一处能写")
class GoodsOnSaleSingleWriterTest {

    private static final Path ROOT = Paths.get(System.getProperty("user.dir")).getParent().getParent();

    /** 实体赋值、条件更新、手写 SQL 三种写法。只读的比较写成 {@code on_sale=1}，不带 SET，不会命中。 */
    private static final Pattern WRITE = Pattern.compile("\\bsetOnSale\\(|\\.set\\(\\s*(\\w+,\\s*)?PrdGoods::getOnSale"
            + "|(?i:\\bset\\s.*\\bon_sale\\s*=)");

    /** 文件 → 允许几处。 */
    private static final Map<String, Integer> ALLOWED = Map.of(
            "StoreShelfRows.java", 1,
            // 造演示商品，没有门店行可汇总
            "ProductDemoSeeder.java", 1,
            // 写的是门店 SKU 表的同名列：复活被删的行时清空
            "StoreSkuSqlMapper.java", 1);

    @Test
    void onlyTheStoreShelfWritesTheGoodsOnSaleFlag() throws IOException {
        Map<String, Integer> writes = new TreeMap<>();
        int scanned = 0;
        for (Path file : sources()) {
            scanned++;
            for (String line : Files.readAllLines(file)) {
                String head = line.strip();
                if (!head.startsWith("*") && !head.startsWith("/*") && !head.startsWith("//") && WRITE.matcher(line).find()) {
                    writes.merge(file.getFileName().toString(), 1, Integer::sum);
                }
            }
        }
        assertThat(scanned).as("扫到的文件太少 —— 路径错了").isGreaterThan(1000);
        assertThat(writes).as("在售与否请走 StoreShelfRows（见类注释）").isEqualTo(new TreeMap<>(ALLOWED));
    }

    private static List<Path> sources() throws IOException {
        try (Stream<Path> backend = Files.walk(ROOT.resolve("backend"));
                Stream<Path> plugins = Files.walk(ROOT.resolve("backend-plugins"))) {
            return Stream.concat(backend, plugins).filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> p.toString().replace('\\', '/').contains("/src/main/java/")).toList();
        }
    }
}

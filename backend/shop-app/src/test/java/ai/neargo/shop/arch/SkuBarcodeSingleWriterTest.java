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
 * 条码以 {@code prd_sku_barcode} 为准，{@code prd_sku.barcode} 是主码的冗余（TDD-按码找商品 AC10）。
 *
 * <p>只写其中一处，扫码认到的和商品页上显示的就对不上，而且都不报错。写条码表只在 {@code SkuBarcodeBook}；
 * 写 SKU 上那一列的几处写完都调它。多出一处，先接上 {@code SkuBarcodeBook} 再来改这份名单。
 *
 * <p>扫描面：{@code backend} 与 {@code backend-plugins} 的全部主代码。整行注释不算。
 */
@DisplayName("架构 · 条码两处写入点")
class SkuBarcodeSingleWriterTest {

    private static final Path ROOT = Paths.get(System.getProperty("user.dir")).getParent().getParent();

    /** 条码表：Mapper 只给 SkuBarcodeBook 用；手写 SQL 不许写它 */
    private static final Pattern TABLE = Pattern.compile(
            "\\bSkuBarcodeMapper\\s+\\w+[;,)]|(?i:(insert\\s+into|update)\\s+prd_sku_barcode\\b)");

    /** SKU 上的列：实体赋值、条件更新、手写 SQL */
    private static final Pattern COLUMN = Pattern.compile(
            "\\bsetBarcode\\(|\\.set\\(\\s*(\\w+,\\s*)?PrdSku::getBarcode|(?i:\\bbarcode\\s*=\\s*#\\{)");

    private static final Map<String, Integer> TABLE_ALLOWED = Map.of("SkuBarcodeBook.java", 2);

    private static final Map<String, Integer> COLUMN_ALLOWED = Map.of(
            // 商品保存：GoodsSkuWriter 写完调 SkuBarcodeBook#follow
            "SkuFields.java", 1,
            "SkuSqlMapper.java", 1,
            // 绑定、解绑、设主码、导入：同一事务里写条码表
            "SkuIdentityServiceImpl.java", 2,
            // 条码表自己的行，和把主码抄到别的市场行
            "SkuBarcodeBook.java", 2);

    @Test
    void barcodesAreWrittenOnlyThroughTheBook() throws IOException {
        Map<String, Integer> table = new TreeMap<>();
        Map<String, Integer> column = new TreeMap<>();
        int scanned = 0;
        for (Path file : sources()) {
            scanned++;
            for (String line : Files.readAllLines(file)) {
                String head = line.strip();
                if (head.startsWith("*") || head.startsWith("/*") || head.startsWith("//")) {
                    continue;
                }
                if (TABLE.matcher(line).find()) {
                    table.merge(file.getFileName().toString(), 1, Integer::sum);
                }
                if (COLUMN.matcher(line).find()) {
                    column.merge(file.getFileName().toString(), 1, Integer::sum);
                }
            }
        }
        assertThat(scanned).as("扫到的文件太少 —— 路径错了").isGreaterThan(1000);
        assertThat(table).as("条码表只由 SkuBarcodeBook 写").isEqualTo(new TreeMap<>(TABLE_ALLOWED));
        assertThat(column).as("写了 prd_sku.barcode 就要同步条码表（见类注释）").isEqualTo(new TreeMap<>(COLUMN_ALLOWED));
    }

    private static List<Path> sources() throws IOException {
        try (Stream<Path> backend = Files.walk(ROOT.resolve("backend"));
                Stream<Path> plugins = Files.walk(ROOT.resolve("backend-plugins"))) {
            return Stream.concat(backend, plugins).filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> p.toString().replace('\\', '/').contains("/src/main/java/")).toList();
        }
    }
}

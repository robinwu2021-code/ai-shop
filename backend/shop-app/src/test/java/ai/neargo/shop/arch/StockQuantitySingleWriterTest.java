package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdStoreSku;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 门店库存的数量只由库存端口后面的实现写（TDD-商品域对数量只读 AC3）：{@code prd_store_sku} 的
 * {@code sellable_qty}、{@code locked_qty} 与 {@code prd_sku.sold_count}。
 *
 * <p>商品域自己改这几列，同一件货就有两处在记数，接了进销存服务的店还会写到没人认的那一份上，而且都不报错。
 * 要改库存就调 {@code StockPort}：开库存用 {@code startStoreStock}，设数用 {@code setOnHand}。
 *
 * <p>扫描面：{@code backend} 与 {@code backend-plugins} 的全部主代码，不含 {@code backend/scripts} 里的一次性迁移脚本。整行注释不算。
 */
@DisplayName("架构 · 门店库存数量只由库存端口的实现写")
class StockQuantitySingleWriterTest {

    private static final Path ROOT = Paths.get(System.getProperty("user.dir")).getParent().getParent();

    /** 手写 SQL 赋值或整行插入、实体赋值、条件更新 */
    private static final Pattern WRITE = Pattern.compile(
            "\\b(?:sellable_qty|locked_qty|sold_count)\\s*=(?!=)"
                    + "|(?i:insert\\s+into\\s+`?prd_(?:store_)?sku\\b)"
                    + "|\\bset(?:SellableQty|LockedQty|SoldCount)\\("
                    + "|\\.set(?:IncrBy|DecrBy)?\\(\\s*(?:\\w+,\\s*)?Prd(?:Store)?Sku::get(?:SellableQty|LockedQty|SoldCount)\\b");

    /** 写数量的 SQL 只在这两个 Mapper 里 */
    private static final List<String> SQL = List.of("SkuSqlMapper.java", "StoreSkuSqlMapper.java");

    /** 库存域在门店交易库这一侧的实现：只有它们能调上面那些 SQL */
    private static final List<String> STOCK_SIDE = List.of(
            // 旧人工收款单按原锁行归还
            "OriginalStockRestoreServiceImpl.java",
            // 以进销存服务为准时的预售占用
            "PresaleStockServiceImpl.java",
            // StockPort 的本地实现
            "StockPortImpl.java",
            // 进销存过账后写回门店可售
            "StockSyncServiceImpl.java");

    private static final Pattern USES_SQL = Pattern.compile("\\b(?:Store)?SkuSqlMapper\\b");
    private static final Pattern UPDATE = Pattern.compile("@Update\\(\"\"\"(.*?)\"\"\"\\)\\s*int (\\w+)\\(", Pattern.DOTALL);

    @Test
    void onlyTheStockSideWritesQuantities() throws IOException {
        var sources = sources();
        assertThat(sources).as("扫到的文件太少 —— 路径错了").hasSizeGreaterThan(1000);
        var writers = new TreeSet<String>();
        var statements = new TreeSet<String>();
        for (Path file : sources) {
            String code = code(file);
            String name = file.getFileName().toString();
            if (WRITE.matcher(code).find()) {
                writers.add(name);
            }
            if (SQL.contains(name)) {
                UPDATE.matcher(code).results().filter(m -> WRITE.matcher(m.group(1)).find())
                        .forEach(m -> statements.add(m.group(2)));
            }
        }
        assertThat(writers).as("库存数量请经 StockPort 改（见类注释）").containsExactlyElementsOf(SQL);
        assertThat(statements).as("没认出 Mapper 里写数量的语句").contains("lockStock", "setPool", "startStock", "lockPresale");

        var call = Pattern.compile("(?:\\.|::)(?:" + String.join("|", statements) + ")\\b");
        var callers = new TreeSet<String>();
        for (Path file : sources) {
            String code = code(file);
            if (!SQL.contains(file.getFileName().toString()) && USES_SQL.matcher(code).find() && call.matcher(code).find()) {
                callers.add(file.getFileName().toString());
            }
        }
        assertThat(callers).as("写数量的 SQL 只由库存端口的实现调").containsExactlyElementsOf(STOCK_SIDE);
    }

    /** 商品域改 SKU 的别的列时走整行更新：数量列标成不随整行写，读出来的旧数才不会被带回去 */
    @Test
    void wholeRowUpdatesNeverCarryQuantities() throws NoSuchFieldException {
        for (var field : List.of(PrdSku.class.getDeclaredField("soldCount"),
                PrdStoreSku.class.getDeclaredField("sellableQty"), PrdStoreSku.class.getDeclaredField("lockedQty"))) {
            assertThat(field.getAnnotation(TableField.class)).as(field.getName()).isNotNull()
                    .extracting(TableField::updateStrategy).isEqualTo(FieldStrategy.NEVER);
        }
    }

    /** 规则认得出改之前真的有过的写法，也不把只读的认成写 */
    @Test
    void theRuleRecognisesTheFormsItReplaced() {
        for (String line : List.of(
                ".set(PrdStoreSku::getSellableQty, 0)",
                "row.setLockedQty(0);",
                "sellable_qty=#{row.sellableQty}, locked_qty=0, version=version+1",
                "INSERT INTO prd_store_sku(tenant_no, store_no) VALUES (?, ?)")) {
            assertThat(WRITE.matcher(line).find()).as(line).isTrue();
        }
        for (String line : List.of(
                "AND COALESCE(sold_count,0)=0",
                "AND b.sku_no=prd_sku.sku_no AND b.deleted=0 AND b.locked_qty != 0)",
                "WHERE sellable_qty - locked_qty >= #{qty}",
                ".isNotNull(PrdStoreSku::getSellableQty)")) {
            assertThat(WRITE.matcher(line).find()).as(line).isFalse();
        }
    }

    private static String code(Path file) throws IOException {
        return Files.readAllLines(file).stream().filter(line -> {
            String head = line.strip();
            return !head.startsWith("*") && !head.startsWith("/*") && !head.startsWith("//");
        }).collect(Collectors.joining("\n"));
    }

    private static List<Path> sources() throws IOException {
        try (Stream<Path> backend = Files.walk(ROOT.resolve("backend"));
                Stream<Path> plugins = Files.walk(ROOT.resolve("backend-plugins"))) {
            return Stream.concat(backend, plugins).filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> p.toString().replace('\\', '/').contains("/src/main/java/")).toList();
        }
    }
}

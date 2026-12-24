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
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 取价顺序（目录内售价、门店价、SKU 默认价）只在 {@code SkuListPrices#pick} 一处（TDD-取价顺序统一 AC5）。
 *
 * <p>别处再写一遍先后，同一件商品在两个入口就会标两个价，而且都不报错。要价时调 {@code SkuListPrices}；
 * 确实只读某一层的（商家编辑页显示门店价、写门店价），才进下面的名单。
 *
 * <p>扫描面：{@code backend} 与 {@code backend-plugins} 的全部主代码。整行注释不算。
 */
@DisplayName("架构 · 取价顺序只有一处")
class ListPriceOrderSingleSourceTest {

    private static final Path ROOT = Paths.get(System.getProperty("user.dir")).getParent().getParent();

    /** 自己判先后的几种写法：门店价为空就用别的、三元回退、SQL 里 COALESCE 两个价 */
    private static final Pattern OWN_ORDER = Pattern.compile(
            "\\b(?:store|catalog)Price\\w*(?:\\(\\))?\\s*[!=]=\\s*null\\s*\\?"
                    + "|\\b(?:store|catalog)Prices?\\w*(?:\\(\\))?\\.getOrDefault\\("
                    + "|(?i:coalesce\\(\\s*\\w+\\.price\\s*,)");

    /** 读门店价那一列的文件（认得门店 SKU 实体，又取了价） */
    private static final Pattern STORE_ROW = Pattern.compile("\\bPrdStoreSku\\b");
    private static final Pattern READS_PRICE = Pattern.compile("\\bgetPrice\\(\\)|\\bPrdStoreSku::getPrice\\b");

    /** 读写目录内售价那张表 */
    private static final Pattern CATALOG_PRICE_TABLE = Pattern.compile(
            "\\bCatalogItemSkuMapper\\b|\\bprd_catalog_item_sku\\b|\\bCatalogPriceSqlMapper\\s+\\w+");

    private static final Map<String, Integer> OWN_ORDER_ALLOWED = Map.of(
            // 不是选价：没有门店行时，把空的门店价递给 pick
            "CatalogPriceSourcePortImpl.java", 1,
            // 不是选价：商家编辑页「本店另定价」那一列，没有就显示原来的空
            "MerchantGoodsView.java", 1);

    private static final List<String> STORE_PRICE_READERS = List.of(
            // 估商品信息完整度，只看默认价；认得门店 SKU 是为了库存
            "AiGoodsServiceImpl.java",
            // 门店价行还要核对归属、带出行版本，取到的价交给 pick
            "CatalogPriceSourcePortImpl.java",
            // 商家编辑页的「本店另定价」
            "GoodsSkuStock.java",
            // 改门店价：和原来的价比
            "MerchantGoodsStoreServiceImpl.java",
            "MerchantGoodsView.java",
            // 运营端列各市场的默认价；认得门店 SKU 是为了库存
            "OpsGoodsListAssembler.java",
            "PlatformProductServiceImpl.java",
            "SkuListPrices.java",
            // 写门店价
            "StoreSkuWrites.java");

    private static final List<String> CATALOG_PRICE_READERS = List.of(
            "CatalogMappers.java", "CatalogPriceSqlMapper.java", "PrdCatalogItemSku.java", "SkuListPrices.java",
            // 餐牌编辑：读写餐牌自己那几行的售价，不替别处选价
            "StoreMenuPortImpl.java", "StoreMenuSqlMapper.java");

    @Test
    void theOrderOfListPricesIsDecidedOnlyInSkuListPrices() throws IOException {
        Map<String, Integer> ownOrder = new TreeMap<>();
        Map<String, Boolean> storeReaders = new TreeMap<>();
        Map<String, Boolean> catalogReaders = new TreeMap<>();
        int scanned = 0;
        for (Path file : sources()) {
            scanned++;
            String name = file.getFileName().toString();
            String code = code(file);
            int hits = (int) OWN_ORDER.matcher(code).results().count();
            if (hits > 0) {
                ownOrder.put(name, hits);
            }
            if (STORE_ROW.matcher(code).find() && READS_PRICE.matcher(code).find()) {
                storeReaders.put(name, true);
            }
            if (CATALOG_PRICE_TABLE.matcher(code).find()) {
                catalogReaders.put(name, true);
            }
        }
        assertThat(scanned).as("扫到的文件太少 —— 路径错了").isGreaterThan(1000);
        assertThat(ownOrder).as("取价先后只由 SkuListPrices#pick 判，别处调它").isEqualTo(new TreeMap<>(OWN_ORDER_ALLOWED));
        assertThat(storeReaders.keySet()).as("读门店价的地方多了一处：要标价就调 SkuListPrices")
                .containsExactlyElementsOf(STORE_PRICE_READERS);
        assertThat(catalogReaders.keySet()).as("目录内售价只由 SkuListPrices 读").containsExactlyElementsOf(CATALOG_PRICE_READERS);
    }

    /** 规则自己认得出那几种写法：都是改之前真的有过的 */
    @Test
    void theRuleRecognisesTheFormsItReplaced() {
        for (String line : List.of(
                "s.storePrice() == null ? s.price() : s.storePrice()",
                "storePrice.getOrDefault(sku.getSkuNo(), sku.getPrice())",
                "storePrice != null ? storePrice : sku.getPrice()",
                "COALESCE(ss.price, s.price) AS price_minor")) {
            assertThat(OWN_ORDER.matcher(line).find()).as(line).isTrue();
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

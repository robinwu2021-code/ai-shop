package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 商品域的状态取值只能写在常量类里（用户约定「状态取值一律由枚举或静态常量提供」；
 * docs/technical/泛零售-领域对象-商品域.md 差距 D07）。
 *
 * <p>常量类都在 {@code ai.neargo.shop.product.policy}：类目 {@code CategoryStates}、商品审核与 SKU
 * {@code GoodsKinds}、修订 {@code RevisionStates}、规格维度与规格值 {@code SpecDimRules}、规格用量
 * {@code SpecUsages}、标准品 {@code StandardGoodsStates}、销售目录阶段 {@code StoreCatalogStages}，
 * 以及对外的状态词 {@code GoodsViewStatuses}。服务定义的状态在端口 {@code ServiceDefinitionPort} 上。
 * 别处一律引用：Java 里写 {@code GoodsKinds.APPROVED}，注解 SQL 的文本块里写
 * {@code '${@ai.neargo.shop.product.policy.GoodsKinds@APPROVED}'}，拼接的 SQL 字符串里拼常量。
 * 这样一个取值要改时只改一处。
 *
 * <p>扫描面：{@code shop-core} 的 {@code product} 包，{@code shop-store-mybatis} 里商品表的实体与三个商品 Mapper 集合。
 * 不扫的：评价、专题、收藏三个子包（各有自己的实体常量），库存旧表 {@code legacy}；
 * 交易域、行业插件、{@code spi} 不归这条守卫。整行注释不算。
 */
@DisplayName("架构 · 商品域状态取值只在 product.policy 的常量类里写字面量")
class ProductStatusLiteralGuardTest {
    private static final Path ROOT = Paths.get(System.getProperty("user.dir")).getParent().getParent();

    private static final String PRODUCT = "backend/shop-core/src/main/java/ai/neargo/shop/product";
    private static final String STORE = "backend/shop-store-mybatis/src/main/java/ai/neargo/shop/store";

    /** 常量类所在的子包，以及不归这条守卫的子包。 */
    private static final List<String> SKIPPED = List.of("/policy/", "/review/", "/topic/", "/favorite/", "/legacy/");

    private static final Set<String> STORE_MAPPERS = Set.of("GoodsMappers.java", "CatalogMappers.java", "SpecMappers.java");

    /**
     * 守住的取值：各状态列在代码里用到的，加上对外的状态词。
     * 最后一行是设计注释里有、代码还没用到的（额度、销售目录）：第一次用到时先进常量类，不在服务里写字面量。
     */
    private static final Set<String> VALUES = Set.of(
            "ACTIVE", "ARCHIVED", "DISABLED", "INACTIVE", "MERGED",
            "DRAFT", "AUDITING", "APPROVED", "REJECTED",
            "EDITING", "SUBMITTED", "ONLINE", "SUPERSEDED", "DISCARDED",
            "PUBLISHED",
            "ON_SALE", "OFF_SALE", "PENDING", "OUT_OF_STOCK",
            "PREVIOUS", "ENABLED", "CLEARED", "EXPIRED");

    /** 同一个词在这些文件里是别的意思，不是商品域的状态列。只准变短：那一处收走了就删行。 */
    private static final Map<String, Set<String>> OTHER_MEANING = Map.of(
            // 专题 prd_topic.status：专题不在这次收拢的范围
            "TopicServiceImpl.java", Set.of("ACTIVE", "ARCHIVED"),
            // 库存处置的结果词，不是状态列
            "StockDispositionServiceImpl.java", Set.of("REJECTED"));

    @Test
    void literalsLiveOnlyInThePolicyConstants() throws IOException {
        List<String> violations = new ArrayList<>();
        Set<String> exemptionsUsed = new HashSet<>();
        int scanned = 0;
        for (Path file : sources()) {
            scanned++;
            String name = file.getFileName().toString();
            Set<String> exempt = OTHER_MEANING.getOrDefault(name, Set.of());
            List<String> lines = Files.readAllLines(file);
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                String head = line.strip();
                if (head.startsWith("*") || head.startsWith("/*") || head.startsWith("//")) {
                    continue;
                }
                for (String value : VALUES) {
                    if (!line.contains("\"" + value + "\"") && !line.contains("'" + value + "'")) {
                        continue;
                    }
                    if (exempt.contains(value)) {
                        exemptionsUsed.add(name + " " + value);
                    } else {
                        violations.add(ROOT.relativize(file) + ":" + (i + 1) + " " + value);
                    }
                }
            }
        }
        assertThat(scanned).as("扫到的文件太少 —— 路径错了").isGreaterThan(150);
        assertThat(violations).as("商品域状态取值请引用 product.policy 里的常量（见类注释）").isEmpty();

        List<String> stale = new ArrayList<>();
        OTHER_MEANING.forEach((name, values) -> values.forEach(value -> {
            if (!exemptionsUsed.contains(name + " " + value)) {
                stale.add(name + " " + value);
            }
        }));
        assertThat(stale).as("豁免名单里这些已经不再出现 —— 把它们从 OTHER_MEANING 删掉").isEmpty();
    }

    private static List<Path> sources() throws IOException {
        List<Path> out = new ArrayList<>();
        Path product = ROOT.resolve(PRODUCT);
        assertThat(product).as("源码目录不在了：%s —— 搬了就跟着改", PRODUCT).isDirectory();
        try (Stream<Path> files = Files.walk(product)) {
            files.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> SKIPPED.stream().noneMatch(p.toString().replace('\\', '/')::contains))
                    .forEach(out::add);
        }
        Path store = ROOT.resolve(STORE);
        assertThat(store).as("源码目录不在了：%s —— 搬了就跟着改", STORE).isDirectory();
        try (Stream<Path> files = Files.walk(store)) {
            files.filter(p -> {
                String path = p.toString().replace('\\', '/');
                String name = p.getFileName().toString();
                return path.contains("/entity/") && name.startsWith("Prd") && name.endsWith(".java")
                        || path.contains("/mapper/") && STORE_MAPPERS.contains(name);
            }).forEach(out::add);
        }
        return out;
    }
}

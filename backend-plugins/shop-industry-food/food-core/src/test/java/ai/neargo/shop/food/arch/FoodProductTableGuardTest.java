package ai.neargo.shop.food.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * F1（TDD-餐饮F1商品并入prd）：菜品、选配、套餐、菜单、估清、配方搬到宿主 {@code prd_*} 与库存库
 * {@code inv_recipe*}。插件只能经宿主端口，不得直接读写这些表，也不得用生成的设计实体与 Mapper
 * （交易开发清单 README §4.2）。另一条棘轮：F1 旧表 Mapper 只减不增，每搬完一簇就从名单里删掉。
 */
class FoodProductTableGuardTest {
    private static final List<Path> MAIN = List.of(Path.of("src/main/java"), Path.of("../food-web/src/main/java"));

    private static final Pattern DESIGN_ACCESS =
            Pattern.compile("ai\\.neargo\\.shop\\.store\\.|\\b(?:prd|inv)_[a-z_]+");

    /** 启动自检在交易句柄上只读确认宿主商品表存在，不读写数据。 */
    private static final Set<String> SCHEMA_CHECK = Set.of(
            "ai/neargo/shop/food/config/FoodSchemaValidator.java",
            "ai/neargo/shop/food/config/FoodPersistenceConfiguration.java");

    /** F1 尚未搬走的旧表 Mapper（{@code FoodMappers} 内部接口名）。搬完一簇删一簇，清空即 F1 完成。 */
    private static final Set<String> F1_REMAINING = Set.of(
            "BundleChoiceMapper", "BundleGroupMapper", "BundleMapper", "DishMapper", "DishOptionGroupMapper",
            "MenuCategoryMapper", "MenuChannelBindingMapper", "MenuContextMapper", "MenuExceptionMapper",
            "MenuItemMapper", "MenuItemOptionGroupMapper", "MenuItemSkuMapper", "MenuMapper",
            "MenuScheduleMapper", "MenuStoreMapper", "ModifierComponentMapper", "ModifierMapper",
            "OptionGroupItemMapper", "OptionGroupMapper", "RecipeAdjustmentMapper", "RecipeLineMapper",
            "RecipeMapper", "SalesQuotaClaimMapper", "SalesRestrictionMapper", "SkuStationMapper");

    private static final Pattern MAPPER_DECL = Pattern.compile("interface\\s+(\\w+Mapper)\\s+extends");

    @Test
    void foodMainCodeDoesNotTouchHostProductTables() throws IOException {
        List<String> offenders = javaFiles().filter(f -> !SCHEMA_CHECK.contains(f.relative()))
                .filter(f -> DESIGN_ACCESS.matcher(f.text()).find()).map(SourceFile::relative).sorted().toList();
        assertThat(offenders).isEmpty();
    }

    @Test
    void f1LegacyMappersOnlyShrink() throws IOException {
        Path foodMappers = Path.of("src/main/java/ai/neargo/shop/food/mapper/FoodMappers.java");
        Set<String> declared = new TreeSet<>();
        Matcher m = MAPPER_DECL.matcher(Files.readString(foodMappers));
        while (m.find()) {
            if (F1_REMAINING.contains(m.group(1))) {
                declared.add(m.group(1));
            }
        }
        assertThat(declared).containsExactlyInAnyOrderElementsOf(F1_REMAINING);
    }

    private static Stream<SourceFile> javaFiles() throws IOException {
        Stream<SourceFile> all = Stream.empty();
        for (Path root : MAIN) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            List<SourceFile> files;
            try (Stream<Path> walk = Files.walk(root)) {
                files = walk.filter(p -> p.toString().endsWith(".java"))
                        .map(p -> new SourceFile(root.relativize(p).toString(), read(p))).toList();
            }
            all = Stream.concat(all, files.stream());
        }
        return all;
    }

    private static String read(Path p) {
        try {
            return Files.readString(p);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private record SourceFile(String relative, String text) {
    }
}

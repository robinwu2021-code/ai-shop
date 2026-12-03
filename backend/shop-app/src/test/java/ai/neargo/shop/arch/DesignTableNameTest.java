package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 代码里用到的表名必须在设计库里（{@code docs/technical/design/schema/db-module-tables.csv}），否则登记在
 * {@code backend/known-legacy-table-names.txt}。名单只准变短。
 *
 * <p>起因：81 主库换成设计库 n_base 后，代码里写死的旧表名（{@code core_document_number}、{@code sys_role_member}、
 * 旧审计列）走到就 500，本机测试一条都没报 —— 测试库还是旧结构。这道闸让新代码不再加旧表名，存量逐个迁走时划掉。
 *
 * <p>认表名的两处：实体的 {@code @TableName}；字符串字面量里 SQL 的表位置（FROM/JOIN/INTO/UPDATE/TABLE 之后）。
 * 盲区：表名写成常量再拼进 SQL 的（如单据号登记表）、来自配置的，都看不到 —— 常量和 JSON 属性键、开关名长得一样，
 * 认它误报比收获多。这类写法要像 {@code JdbcDocumentNumberRepository} 那样把可用表名收成白名单常量。
 */
class DesignTableNameTest {

    private static final Path BACKEND = Paths.get(System.getProperty("user.dir")).getParent();
    private static final Path DESIGN = BACKEND.resolveSibling("docs/technical/design/schema/db-module-tables.csv");
    private static final Path KNOWN = BACKEND.resolve("known-legacy-table-names.txt");

    /** 已执行的历史迁移（冻结）与按表名登记数据域的类，提到表名不是访问。 */
    private static final List<String> NOT_ACCESS = List.of("/src/main/java/db/migration/",
            "shop-app/src/main/java/ai/neargo/shop/config/DataScopeRegistration.java");

    private static final Pattern LITERAL = Pattern.compile("(?s)\"\"\"(.*?)\"\"\"|\"((?:[^\"\\\\\\n]|\\\\.)*)\"");
    /** 表位置上的名字 */
    private static final Pattern TABLE_REF = Pattern.compile(
            "(?i)\\b(?:from|join|into|update|table(?:\\s+if\\s+(?:not\\s+)?exists)?)\\s+`?([a-z][a-z0-9]*_[a-z0-9_]+)");
    /** 认成表名、其实不是：SQL 函数、系统库 */
    private static final Set<String> NOT_TABLES = Set.of("json_table", "information_schema", "performance_schema");
    /** ON DUPLICATE KEY UPDATE 后面是列 */
    private static final Pattern KEY_UPDATE = Pattern.compile("(?i)\\bkey\\s+update\\b");
    private static final Pattern TABLE_NAME = Pattern.compile("@TableName\\(\\s*(?:value\\s*=\\s*)?\"(\\w+)\"");

    @Test
    @DisplayName("代码里的表名都在设计库里，旧表名只准变少")
    void tables_named_in_code_exist_in_the_design_or_are_known_legacy() throws IOException {
        Set<String> design = new TreeSet<>();
        List<String> rows = Files.readAllLines(DESIGN, StandardCharsets.UTF_8);
        for (String line : rows.subList(1, rows.size())) {   // 表头 module,usage,database_cn,database,table,name_cn
            String[] cols = line.split(",", -1);
            if (cols.length > 4 && !cols[4].isBlank()) {
                design.add(cols[4].trim());
            }
        }
        assertThat(design).as("设计表清单没读到 —— 路径变了？").hasSizeGreaterThan(300);

        Map<String, Set<String>> found = new TreeMap<>();
        for (Path file : sources()) {
            String path = BACKEND.relativize(file).toString();
            if (NOT_ACCESS.stream().anyMatch(path::contains)) {
                continue;
            }
            String code = Files.readString(file, StandardCharsets.UTF_8).replaceAll("(?s)/\\*.*?\\*/|//[^\\n]*", "");
            Set<String> names = new TreeSet<>();
            Matcher t = TABLE_NAME.matcher(code);
            while (t.find()) {
                names.add(t.group(1).toLowerCase());
            }
            // 每个字面量单独看：拼成一段会把前一段末尾的 FROM 和后一段开头的列名连起来，误认成表
            Matcher literal = LITERAL.matcher(code);
            while (literal.find()) {
                String sql = literal.group(1) != null ? literal.group(1) : literal.group(2);
                Matcher ref = TABLE_REF.matcher(KEY_UPDATE.matcher(sql).replaceAll(" "));
                while (ref.find()) {
                    String name = ref.group(1).toLowerCase();
                    if (!NOT_TABLES.contains(name)) {
                        names.add(name);
                    }
                }
            }
            for (String name : names) {
                if (!design.contains(name)) {
                    found.computeIfAbsent(name, k -> new TreeSet<>()).add(path);
                }
            }
        }
        assertThat(found).as("一个旧表名都没扫到 —— 扫描坏了？").isNotEmpty();

        // 当前结果落一份到 target/，划掉或重建名单时照抄
        Path out = BACKEND.resolve("shop-app/target/legacy-table-names.actual.txt");
        Files.createDirectories(out.getParent());
        Files.write(out, found.keySet(), StandardCharsets.UTF_8);

        Set<String> known = new TreeSet<>();
        for (String line : Files.readAllLines(KNOWN, StandardCharsets.UTF_8)) {
            if (!line.isBlank() && !line.startsWith("#")) {
                known.add(line.trim());
            }
        }
        List<String> added = new ArrayList<>();
        found.forEach((name, files) -> {
            if (!known.contains(name)) {
                added.add(name + "  ← " + String.join(", ", files));
            }
        });
        Set<String> gone = new TreeSet<>(known);
        gone.removeAll(found.keySet());
        assertThat(added).as("新出现的表名不在设计库（db-module-tables.csv）里。用设计表名；确属设计遗漏，先补设计：\n  %s",
                String.join("\n  ", added)).isEmpty();
        assertThat(gone).as("这些旧表名代码里已经没有了，从 known-legacy-table-names.txt 删掉：\n  %s",
                String.join("\n  ", gone)).isEmpty();
    }

    private static List<Path> sources() throws IOException {
        Set<Path> roots = new LinkedHashSet<>();
        for (Path base : List.of(BACKEND, BACKEND.resolveSibling("backend-plugins"))) {
            if (!Files.isDirectory(base)) {
                continue;
            }
            try (Stream<Path> top = Files.walk(base, 6)) {
                top.filter(p -> p.endsWith(Path.of("src", "main", "java")))
                        .filter(p -> !p.toString().contains("/target/")).forEach(roots::add);
            }
        }
        List<Path> files = new ArrayList<>();
        for (Path root : roots) {
            try (Stream<Path> all = Files.walk(root)) {
                all.filter(p -> p.toString().endsWith(".java")).sorted().forEach(files::add);
            }
        }
        return files;
    }
}

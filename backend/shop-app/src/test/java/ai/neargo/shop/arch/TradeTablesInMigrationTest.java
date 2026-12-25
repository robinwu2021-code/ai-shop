package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 交易库数据源下代码用到的表，都由交易库模块迁移（{@code db/n_trade}）建出（TDD-交易库迁移补齐在用表 §2.5）。
 *
 * <p>读源码，不起上下文、不连库。用到的表取自：标了交易或商品句柄的 Mapper（实体 {@code @TableName} 与注解 SQL），
 * 以及直接取交易库连接的类里的 SQL。没有建的必须登记在 {@code backend/known-trade-tables-not-migrated.txt} 并写明理由；
 * 已经建了、或没有代码再用的，要从名单里删掉。
 *
 * <p>守不住的：运行时拼出来的表名、由别处传进来的交易库连接（已知的几个写在 {@link #HANDED}）、列对不对得上。
 */
class TradeTablesInMigrationTest {

    private static final Path ROOT = Paths.get(System.getProperty("user.dir")).getParent().getParent();
    private static final Path MIGRATIONS = ROOT.resolve("backend/shop-core/src/main/resources/db/n_trade");
    private static final Path KNOWN = ROOT.resolve("backend/known-trade-tables-not-migrated.txt");

    private static final Pattern DDL = Pattern.compile(
            "(?i)\\bcreate\\s+table\\s+(?:if\\s+not\\s+exists\\s+)?`?(\\w+)`?"
                    + "|\\bdrop\\s+table\\s+(?:if\\s+exists\\s+)?`?(\\w+)`?"
                    + "|\\brename\\s+table\\s+`?(\\w+)`?\\s+to\\s+`?(\\w+)`?"
                    + "|\\balter\\s+table\\s+`?(\\w+)`?\\s+rename\\s+(?:to\\s+)?`?(\\w+)`?\\s*;");
    private static final Pattern SQL_COMMENT = Pattern.compile("(?s)/\\*.*?\\*/|(?m)^[ \\t]*(?:--|#)[^\\n]*");
    private static final Pattern JAVA_COMMENT = Pattern.compile("(?s)/\\*.*?\\*/|(?m)//[^\\n\"]*$");
    private static final Pattern INTERFACE = Pattern.compile("\\binterface\\s+\\w+\\s*(?:extends\\s+([^{]+))?\\{");
    private static final Pattern MARKER = Pattern.compile("\\b(?:TradeTableMapper|TradeSqlMapper|ProductTableMapper)\\b");
    private static final Pattern MAPPED = Pattern.compile("Mapper<\\s*(?:[\\w.]*\\.)?(\\w+)\\s*>");
    private static final Pattern ENTITY = Pattern.compile(
            "@TableName\\(\\s*(?:value\\s*=\\s*)?\"(\\w+)\"(?:(?!@TableName).)*?\\bclass\\s+(\\w+)", Pattern.DOTALL);
    private static final Pattern LITERAL = Pattern.compile("(?s)\"\"\"(.*?)\"\"\"|\"((?:[^\"\\\\\\n]|\\\\.)*)\"");
    private static final Pattern WORD = Pattern.compile("\\b[a-z]+_[a-z0-9_]+\\b");
    private static final Pattern AFTER_VERB = Pattern.compile("(?i)\\b(?:from|join|into|(?<!key )update)\\s+`?([a-z]+_[a-z0-9_]+)`?");
    private static final Pattern TRADE_CONNECTION = Pattern.compile(
            "\\b(?:TRADE|PRODUCT)_(?:DATA_SOURCE|JDBC_TEMPLATE|SQL_SESSION_FACTORY)\\b|\"trade(?:DataSource|JdbcTemplate)\"");
    /** 交易库连接由配置类传进来，自己的源码里看不出用的是哪个库 */
    private static final Pattern HANDED = Pattern.compile("\\bclass\\s+RetailSelection\\w*");

    @Test
    @DisplayName("交易库数据源下用到的表，迁移都建了或登记了理由")
    void everyTradeTableIsMigratedOrRegistered() throws IOException {
        var sources = javaSources();
        Set<String> built = built(migrations());
        Map<String, Set<String>> used = used(sources, everyTable());
        Map<String, String> known = known();

        assertThat(built).as("没读到迁移").contains("ord_store_order", "ord_pay_group");
        assertThat(used).as("没扫到 Mapper").containsKeys("ord_store_order", "prd_goods", "ord_create_intent");

        var missing = new TreeMap<>(used);
        missing.keySet().removeAll(built);
        var unregistered = new TreeMap<>(missing);
        unregistered.keySet().removeAll(known.keySet());
        assertThat(unregistered).as("交易库数据源下用到、迁移却没有建的表（表=使用方）。在 db/n_trade 补迁移，"
                + "或在 %s 登记不建的理由", KNOWN.getFileName()).isEmpty();
        var stale = new TreeSet<>(known.keySet());
        stale.removeAll(missing.keySet());
        assertThat(stale).as("迁移已经建了、或没有代码再用，从 %s 删掉", KNOWN.getFileName()).isEmpty();
        assertThat(known.values()).as("每一行都要写理由").noneMatch(String::isBlank);
    }

    @Test
    @DisplayName("下单、付款、取消、异常到账、自提核销用到的表由迁移建出")
    void orderRuntimeTablesAreMigrated() throws IOException {
        assertThat(built(migrations())).contains("ord_create_intent", "ord_status_log", "ord_industry_order_source",
                "ord_payment_resolution", "ful_verify_log");
    }

    @Test
    @DisplayName("餐饮结账与退菜 8 张表：V24 与已批准的建表稿逐字相同，只多 IF NOT EXISTS")
    void foodTablesMatchTheApprovedScript() {
        var approved = statements(read(ROOT.resolve("deploy/ume/food-tables/03-n_trade_full-create.sql")));
        approved.removeFirst(); // SET NAMES
        assertThat(approved).hasSize(8);
        assertThat(statements(read(MIGRATIONS.resolve("V24__food_settlement_and_return.sql"))))
                .containsExactlyElementsOf(approved.stream()
                        .map(s -> s.replaceFirst("^CREATE TABLE `", "CREATE TABLE IF NOT EXISTS `")).toList());
    }

    @Test
    @DisplayName("扫描认得出实体、注解 SQL、手写 SQL 里的表，不认别的句柄")
    void scannerFindsTablesInEveryPlace() {
        var sources = List.of(
                "@TableName(\"t_entity\") @Data public class Row {}",
                "interface A extends TradeTableMapper<Row> { @Select(\"SELECT 1 FROM t_never_created\") int x(); }",
                "interface B extends TradeSqlMapper { @Select(\"\"\"\n  UPDATE t_block SET a_b=1\"\"\") int x(); }",
                "class C { C(@Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) DataSource d) { q(\"JOIN t_jdbc\"); } }",
                "interface D extends PlatformTableMapper<Row> { @Select(\"SELECT 1 FROM t_platform\") int x(); }");
        assertThat(used(sources, Set.of()).keySet())
                .containsExactlyInAnyOrder("t_entity", "t_never_created", "t_block", "t_jdbc");
        assertThat(built(List.of("CREATE TABLE IF NOT EXISTS `a_1` (x int);\nCREATE TABLE b_1 (x int);",
                "-- CREATE TABLE c_1 (x int);\nRENAME TABLE `a_1` TO `a_2`;\nDROP TABLE IF EXISTS b_1;")))
                .containsExactly("a_2");
    }

    private static List<String> statements(String script) {
        return new ArrayList<>(Pattern.compile(";[ \\t]*(?:\\n|$)").splitAsStream(SQL_COMMENT.matcher(script).replaceAll(""))
                .map(String::strip).filter(s -> !s.isEmpty()).toList());
    }

    /** 按顺序重放建表、删表、改名，得到迁移跑完后有哪些表 */
    private static Set<String> built(Collection<String> scripts) {
        var tables = new TreeSet<String>();
        for (String script : scripts) {
            var m = DDL.matcher(SQL_COMMENT.matcher(script).replaceAll(""));
            while (m.find()) {
                if (m.group(1) != null) tables.add(m.group(1));
                else if (m.group(2) != null) tables.remove(m.group(2));
                else {
                    tables.remove(m.group(3) != null ? m.group(3) : m.group(5));
                    tables.add(m.group(4) != null ? m.group(4) : m.group(6));
                }
            }
        }
        return tables;
    }

    /** 表 → 使用方。字面量里的词要么是已知的表名，要么紧跟在 FROM / JOIN / INTO / UPDATE 后面 */
    private static Map<String, Set<String>> used(Collection<String> sources, Set<String> everyTable) {
        var entities = new HashMap<String, Set<String>>();
        var code = new ArrayList<String>();
        for (String source : sources) {
            String s = JAVA_COMMENT.matcher(source).replaceAll("");
            code.add(s);
            var e = ENTITY.matcher(s);
            while (e.find()) entities.computeIfAbsent(e.group(2), k -> new HashSet<>()).add(e.group(1));
        }
        var out = new TreeMap<String, Set<String>>();
        for (String s : code) {
            if (TRADE_CONNECTION.matcher(s).find() || HANDED.matcher(s).find()) {
                collect(out, s, everyTable, typeName(s));
            }
            if (!MARKER.matcher(s).find()) continue;
            var starts = new ArrayList<int[]>();
            var parents = new ArrayList<String>();
            var i = INTERFACE.matcher(s);
            while (i.find()) {
                starts.add(new int[]{i.start(), i.end()});
                parents.add(i.group(1) == null ? "" : i.group(1));
            }
            for (int n = 0; n < starts.size(); n++) {
                if (!MARKER.matcher(parents.get(n)).find()) continue;
                String body = s.substring(starts.get(n)[0], n + 1 < starts.size() ? starts.get(n + 1)[0] : s.length());
                String name = typeName(body);
                var mapped = MAPPED.matcher(parents.get(n));
                while (mapped.find()) {
                    for (String table : entities.getOrDefault(mapped.group(1), Set.of())) {
                        out.computeIfAbsent(table, k -> new TreeSet<>()).add(name);
                    }
                }
                collect(out, body, everyTable, name);
            }
        }
        return out;
    }

    private static void collect(Map<String, Set<String>> out, String body, Set<String> everyTable, String user) {
        var literal = LITERAL.matcher(body);
        while (literal.find()) {
            String text = literal.group(1) != null ? literal.group(1) : literal.group(2);
            var word = WORD.matcher(text);
            while (word.find()) {
                if (everyTable.contains(word.group())) out.computeIfAbsent(word.group(), k -> new TreeSet<>()).add(user);
            }
            var verb = AFTER_VERB.matcher(text);
            while (verb.find()) out.computeIfAbsent(verb.group(1), k -> new TreeSet<>()).add(user);
        }
    }

    private static String typeName(String source) {
        var m = Pattern.compile("\\b(?:class|interface|record)\\s+(\\w+)").matcher(source);
        return m.find() ? m.group(1) : "?";
    }

    private static List<String> migrations() throws IOException {
        try (var files = Files.list(MIGRATIONS)) {
            return files.filter(f -> f.getFileName().toString().matches("V\\d+__.*\\.sql"))
                    .sorted(Comparator.comparingInt(f -> Integer.parseInt(
                            f.getFileName().toString().substring(1).split("__")[0])))
                    .map(TradeTablesInMigrationTest::read).toList();
        }
    }

    /** 全部模块迁移建过的表名：用来认出拼成几段的 SQL 里的表 */
    private static Set<String> everyTable() throws IOException {
        var out = new HashSet<String>();
        for (Path file : files(".sql", "/src/main/resources/db/")) {
            var m = DDL.matcher(SQL_COMMENT.matcher(read(file)).replaceAll(""));
            while (m.find()) if (m.group(1) != null) out.add(m.group(1));
        }
        return out;
    }

    private static List<String> javaSources() throws IOException {
        return files(".java", "/src/main/java/").stream().map(TradeTablesInMigrationTest::read).toList();
    }

    private static List<Path> files(String suffix, String under) throws IOException {
        var out = new ArrayList<Path>();
        for (String root : List.of("backend", "backend-plugins")) {
            Files.walkFileTree(ROOT.resolve(root), new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    String name = dir.getFileName().toString();
                    return name.equals("target") || name.equals("node_modules")
                            ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String path = file.toString().replace('\\', '/');
                    if (path.endsWith(suffix) && path.contains(under)) out.add(file);
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        return out;
    }

    private static Map<String, String> known() {
        var out = new TreeMap<String, String>();
        for (String line : read(KNOWN).split("\n")) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] parts = line.split("\\|", 2);
            out.put(parts[0].trim(), parts.length > 1 ? parts[1].trim() : "");
        }
        return out;
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}

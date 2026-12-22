package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code mbr_member} 一行是一个人在一个范围（主体、品牌、门店）里的会员身份，查它必须先说清要哪个范围的行
 * （TDD-会员模型合并-范围会员并入 §2.4、§2.5）。漏一处，品牌行、门店行就混进主体的会员名单和人数里。
 *
 * <p>三条：条件只在 {@code MemberRows} 里起；手写 SQL 引到这张表的语句要带范围条件；
 * 不加范围条件的调用点逐个登记在 {@code member-every-scope-registry.txt}（文件、处数、为什么可以不加）。
 */
@DisplayName("架构 · 查会员表必须带范围条件")
class MemberScopeConditionTest {
    private static final Path ROOT = Paths.get(System.getProperty("user.dir")).getParent().getParent();
    private static final String ROWS = "backend/shop-core/src/main/java/ai/neargo/shop/member/mapper/MemberRows.java";
    private static final Path REGISTRY =
            ROOT.resolve("backend/shop-app/src/test/resources/member-every-scope-registry.txt");

    /** 文本块、字符串、字符、块注释、行注释 —— 按出现顺序切，注释里的引号和字符串里的斜杠都不会切错 */
    private static final Pattern TOKEN = Pattern.compile(
            "(?s)\"\"\"(.*?)\"\"\"|\"((?:[^\"\\\\\\n]|\\\\.)*)\"|'(?:[^'\\\\\\n]|\\\\.)+'|/\\*.*?\\*/|//[^\\n]*");
    /** 绕开 MemberRows 自己起会员条件的各种写法 */
    private static final Pattern DIRECT = Pattern.compile(
            "Wrappers\\s*\\.\\s*<\\s*MbrMember\\s*>|(?:Query|Update)Wrapper\\s*<\\s*MbrMember\\s*>\\s*\\("
                    + "|(?:Wrappers\\s*\\.\\s*\\w+|new\\s+\\w*Wrapper\\s*<\\s*>)\\s*\\(\\s*MbrMember\\.class");
    /** 表位置上的 mbr_member（不含 mbr_member_source 这类别的表） */
    private static final Pattern MEMBER_TABLE = Pattern.compile("(?i)\\b(?:from|join|update|into)\\s+`?mbr_member\\b");
    /** 一条语句里出现其中之一，就算说清了范围 */
    private static final List<String> SCOPED = List.of("scope_type", "MemberRows.", "memberWhere(");
    private static final Pattern EVERY_SCOPE = Pattern.compile("MemberRows\\s*\\.\\s*(?:everyScope|updateEveryScope)\\s*\\(");

    private record Source(String path, String code, String masked, List<int[]> literals) {}

    private static List<Source> sources;

    @BeforeAll
    static void read() throws IOException {
        sources = new ArrayList<>();
        for (String top : List.of("backend", "backend-plugins")) {
            Path base = ROOT.resolve(top);
            if (!Files.isDirectory(base)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(base)) {
                for (Path f : files.filter(p -> p.toString().endsWith(".java")
                        && p.toString().contains("/src/main/java/") && !p.toString().contains("/target/")).toList()) {
                    sources.add(lex(ROOT.relativize(f).toString().replace('\\', '/'),
                            Files.readString(f, StandardCharsets.UTF_8)));
                }
            }
        }
        assertThat(sources).as("没扫到源码 —— 路径变了？").hasSizeGreaterThan(1000);
    }

    /** code：注释抹成空格；masked：注释与字面量的内容都抹成空格（用来找语句边界、认调用点） */
    private static Source lex(String path, String raw) {
        StringBuilder code = new StringBuilder(raw);
        StringBuilder masked = new StringBuilder(raw);
        List<int[]> literals = new ArrayList<>();
        Matcher m = TOKEN.matcher(raw);
        while (m.find()) {
            boolean comment = raw.startsWith("/*", m.start()) || raw.startsWith("//", m.start());
            if (comment) {
                blank(code, m.start(), m.end());
            } else if (raw.charAt(m.start()) == '"') {
                literals.add(new int[] {m.start(), m.end()});
            }
            blank(masked, m.start(), m.end());
        }
        return new Source(path, code.toString(), masked.toString(), literals);
    }

    private static void blank(StringBuilder sb, int from, int to) {
        for (int i = from; i < to; i++) {
            if (sb.charAt(i) != '\n') {
                sb.setCharAt(i, ' ');
            }
        }
    }

    @Test
    @DisplayName("会员查询条件只在 MemberRows 里起")
    void memberConditionsAreBuiltOnlyInMemberRows() {
        List<String> found = new ArrayList<>();
        for (Source s : sources) {
            if (!s.path().equals(ROWS) && DIRECT.matcher(s.masked()).find()) {
                found.add(s.path());
            }
        }
        assertThat(found).as("直接起了 MbrMember 的查询条件：改用 MemberRows.ofEntity / entityRows / ofScope").isEmpty();
    }

    @Test
    @DisplayName("手写 SQL 引到 mbr_member 的语句带范围条件")
    void handWrittenSqlOnMemberTableNamesItsScope() {
        List<String> found = new ArrayList<>();
        int statements = 0;
        for (Source s : sources) {
            for (int[] lit : s.literals()) {
                if (!MEMBER_TABLE.matcher(s.code().substring(lit[0], lit[1])).find()) {
                    continue;
                }
                statements++;
                // 字面量所在的那条 Java 语句：往前到上一个 ; { }，往后到下一个 ;
                int from = lit[0];
                while (from > 0 && ";{}".indexOf(s.masked().charAt(from - 1)) < 0) {
                    from--;
                }
                int to = s.masked().indexOf(';', lit[1]);
                String statement = s.code().substring(from, to < 0 ? s.code().length() : to);
                if (SCOPED.stream().noneMatch(statement::contains)) {
                    found.add(s.path() + ":" + (1 + s.code().substring(0, lit[0]).chars().filter(c -> c == '\n').count()));
                }
            }
        }
        assertThat(statements).as("一条引到 mbr_member 的手写 SQL 都没扫到 —— 扫描坏了？").isGreaterThan(5);
        assertThat(found).as("这条 SQL 没说要哪个范围的会员：主体口径加 MemberRows.ENTITY_SQL").isEmpty();
    }

    @Test
    @DisplayName("不加范围条件的调用点都登记过")
    void everyScopeCallSitesAreRegistered() throws IOException {
        Map<String, Integer> actual = new TreeMap<>();
        for (Source s : sources) {
            Matcher m = EVERY_SCOPE.matcher(s.masked());
            int n = 0;
            while (m.find()) {
                n++;
            }
            if (n > 0 && !s.path().equals(ROWS)) {
                actual.put(s.path(), n);
            }
        }
        Map<String, Integer> registered = new TreeMap<>();
        for (String line : Files.readAllLines(REGISTRY, StandardCharsets.UTF_8)) {
            if (!line.isBlank() && !line.startsWith("#")) {
                String[] cols = line.split("\t", 3);
                assertThat(cols).as("登记行要有三栏（文件、处数、为什么可以不加范围）：" + line).hasSize(3);
                assertThat(cols[2]).as("没写原因：" + line).isNotBlank();
                registered.put(cols[0], Integer.parseInt(cols[1]));
            }
        }
        assertThat(actual).as("everyScope / updateEveryScope 的调用点与登记表对不上："
                + "新增的要写明为什么可以不加范围，收掉的要从 member-every-scope-registry.txt 删掉").isEqualTo(registered);
    }
}

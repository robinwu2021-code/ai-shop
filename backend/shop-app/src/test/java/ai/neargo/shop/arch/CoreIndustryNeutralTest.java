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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * shop-core 只放零售与基础，不放行业应用（TDD-主干挂接端口 §8）。
 *
 * <ul>
 *   <li>不得依赖行业插件：不 import {@code ai.neargo.shop.food|beauty}，pom 不引 food / beauty / shop-industry 构件。零容忍。</li>
 *   <li>不得写死行业：代码（去掉注释）与资源里的行业词（{@code BEAUTY*}、{@code FOOD*}、{@code Beauty…}、{@code dining…}、
 *       {@code BTY}、{@code FNB}，含 SQL 里的 {@code caller='BEAUTY'}）每个文件不得超过已知清单
 *       {@code core-industry-neutral-baseline.txt}；清单只许减少，收敛掉要同步删减。归属见 TDD §8.2。</li>
 * </ul>
 *
 * 重写清单（只在确认收敛后用）：{@code -Dcore.industry.record=true}，会保留每行 {@code #} 后的归属说明。
 */
@DisplayName("架构 · shop-core 与行业无关")
class CoreIndustryNeutralTest {
    private static final Path ROOT = Paths.get(System.getProperty("user.dir")).getParent().getParent();
    private static final Path CORE = ROOT.resolve("backend/shop-core");
    private static final Path BASELINE = ROOT.resolve("backend/shop-app/src/test/resources/core-industry-neutral-baseline.txt");
    private static final Pattern INDUSTRY_WORD = Pattern.compile("(?i)beauty|food|dining|\\bBTY\\b|\\bFNB\\b");
    private static final Pattern PLUGIN_IMPORT = Pattern.compile("(?m)^\\s*import\\s+(static\\s+)?ai\\.neargo\\.shop\\.(food|beauty)\\.");
    private static final Pattern PLUGIN_ARTIFACT = Pattern.compile("<artifactId>[^<]*(food|beauty|industry)[^<]*</artifactId>");
    /** 设计 DDL 的列名（{@code ord_visit_line.food_line_no} = 订单行号），改名是库表变更，不算写死行业。 */
    private static final Pattern DESIGN_COLUMN = Pattern.compile("food_line_no|FoodLineNo");
    private static final List<String> RESOURCE_SUFFIXES = List.of(".json", ".xml", ".sql", ".yml", ".yaml", ".properties");

    @Test
    void coreDoesNotDependOnIndustryPlugins() throws IOException {
        List<String> hits = new ArrayList<>();
        for (Path f : files(CORE.resolve("src/main/java"), List.of(".java"))) {
            if (PLUGIN_IMPORT.matcher(Files.readString(f, StandardCharsets.UTF_8)).find()) {
                hits.add(rel(f));
            }
        }
        Matcher pom = PLUGIN_ARTIFACT.matcher(Files.readString(CORE.resolve("pom.xml"), StandardCharsets.UTF_8));
        while (pom.find()) {
            hits.add("backend/shop-core/pom.xml " + pom.group());
        }
        assertThat(hits).as("shop-core 依赖了行业插件：行业逻辑放 backend-plugins/shop-industry-*，经端口调用").isEmpty();
    }

    @Test
    void industryWordsOnlyShrink() throws IOException {
        Map<String, Integer> actual = scan();
        Map<String, Integer> baseline = new TreeMap<>();
        Map<String, String> owners = new TreeMap<>();
        for (String line : Files.readAllLines(BASELINE, StandardCharsets.UTF_8)) {
            String body = line.contains("#") ? line.substring(0, line.indexOf('#')).trim() : line.trim();
            if (body.isEmpty()) {
                continue;
            }
            String[] parts = body.split("\\s+");
            baseline.put(parts[0], Integer.parseInt(parts[1]));
            owners.put(parts[0], line.contains("#") ? line.substring(line.indexOf('#')).trim() : "");
        }
        if (Boolean.getBoolean("core.industry.record")) {
            List<String> lines = new ArrayList<>();
            actual.forEach((file, n) -> lines.add(file + " " + n + (owners.getOrDefault(file, "").isEmpty() ? "" : "  " + owners.get(file))));
            Files.write(BASELINE, lines, StandardCharsets.UTF_8);
            return;
        }
        List<String> grown = new ArrayList<>();
        actual.forEach((file, n) -> {
            if (n > baseline.getOrDefault(file, 0)) {
                grown.add(file + " " + baseline.getOrDefault(file, 0) + " → " + n);
            }
        });
        List<String> stale = new ArrayList<>();
        baseline.forEach((file, n) -> {
            if (actual.getOrDefault(file, 0) < n) {
                stale.add(file + " 清单 " + n + "，实际 " + actual.getOrDefault(file, 0));
            }
        });
        assertThat(grown).as("shop-core 新写死了行业：行业码由调用方当数据传入，行业逻辑放插件").isEmpty();
        assertThat(stale).as("已经收敛的文件请同步减少已知清单（core-industry-neutral-baseline.txt）").isEmpty();
    }

    private static Map<String, Integer> scan() throws IOException {
        Map<String, Integer> out = new TreeMap<>();
        for (Path f : files(CORE.resolve("src/main/java"), List.of(".java"))) {
            count(out, f, stripComments(Files.readString(f, StandardCharsets.UTF_8)));
        }
        for (Path f : files(CORE.resolve("src/main/resources"), RESOURCE_SUFFIXES)) {
            count(out, f, Files.readString(f, StandardCharsets.UTF_8));
        }
        return out;
    }

    private static void count(Map<String, Integer> out, Path f, String text) {
        Matcher m = INDUSTRY_WORD.matcher(DESIGN_COLUMN.matcher(text).replaceAll(""));
        int n = 0;
        while (m.find()) {
            n++;
        }
        if (n > 0) {
            out.put(rel(f), n);
        }
    }

    /** 去掉 // 与 /* *&#47; 注释，字符串、字符与文本块原样保留（SQL 里的行业码也要数）。 */
    static String stripComments(String src) {
        StringBuilder out = new StringBuilder(src.length());
        int i = 0;
        int n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (src.startsWith("\"\"\"", i)) {
                int end = src.indexOf("\"\"\"", i + 3);
                end = end < 0 ? n : end + 3;
                out.append(src, i, end);
                i = end;
            } else if (c == '"' || c == '\'') {
                int j = i + 1;
                while (j < n && src.charAt(j) != c && src.charAt(j) != '\n') {
                    j += src.charAt(j) == '\\' ? 2 : 1;
                }
                j = Math.min(j + 1, n);
                out.append(src, i, j);
                i = j;
            } else if (src.startsWith("//", i)) {
                int end = src.indexOf('\n', i);
                i = end < 0 ? n : end;
            } else if (src.startsWith("/*", i)) {
                int end = src.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
                out.append(' ');
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static List<Path> files(Path base, List<String> suffixes) throws IOException {
        if (!Files.isDirectory(base)) {
            return List.of();
        }
        try (Stream<Path> s = Files.walk(base)) {
            return s.filter(Files::isRegularFile)
                    .filter(p -> suffixes.stream().anyMatch(x -> p.toString().endsWith(x)))
                    .sorted().toList();
        }
    }

    private static String rel(Path f) {
        return ROOT.relativize(f).toString().replace('\\', '/');
    }
}

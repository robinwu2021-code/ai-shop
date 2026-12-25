package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 「只减不增」基线的读、比、重写 —— {@code backend/known-*.txt} 那套棘轮在架构测试里的共用实现。
 *
 * <p>两种键：
 * <ul>
 *   <li>{@link #assertOnlyShrinks 逐行}：一行一处违反。新增的行红；基线里已经不存在的行也红（修好了不删，那处就永远免检）。</li>
 *   <li>{@link #assertCountsOnlyShrink 按文件计数}：{@code 路径 条数}。条数涨了、冒出新文件红；条数降了、文件清零了也红，
 *       要把基线跟着改小 —— 否则降下去的额度会被下一个人悄悄用掉。</li>
 * </ul>
 *
 * <p><b>重写基线</b>：{@code -Darch.baseline.record=true}。只在两种时候用 —— 第一次给一条规则立基线、
 * 确认收敛后把基线改小。它会保留文件头的说明（第一条数据行之前的注释），数据行整段重写。
 * <b>不要用它让一条红了的规则变绿</b>：那等于把刚写进来的违反登记成「已知」，棘轮就清零了。
 */
final class ArchBaseline {

    private ArchBaseline() {}

    private static boolean recording() {
        return Boolean.getBoolean("arch.baseline.record");
    }

    /** 数据行：去掉空行与 {@code #} 开头的注释行。文件不存在按空基线算。 */
    static List<String> read(Path file) {
        if (!Files.exists(file)) {
            return List.of();
        }
        try {
            return Files.readAllLines(file, StandardCharsets.UTF_8).stream()
                    .map(String::trim)
                    .filter(l -> !l.isEmpty() && !l.startsWith("#"))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * @param current 现在扫到的全部违反（一行一处）
     * @param what    这条规则挡的是什么、怎么修 —— 新增违反时给看的人
     */
    static void assertOnlyShrinks(Collection<String> current, Path file, String what) {
        List<String> now = current.stream().distinct().sorted().toList();
        if (recording()) {
            rewrite(file, now);
            return;
        }
        List<String> frozen = read(file);
        assertThat(now.stream().filter(x -> !frozen.contains(x)).toList())
                .as("**新增的违反**（基线 " + file.getFileName() + " 里没有）。" + what)
                .isEmpty();
        assertThat(frozen.stream().filter(x -> !now.contains(x)).toList())
                .as("基线 " + file.getFileName() + " 里这些行**已经不存在了，但没人删**。留着等于给那处发了一张"
                        + "永久免检的条子 —— 它下次以别的形式回来时不会有人知道。把这些行从基线里删掉。")
                .isEmpty();
    }

    /**
     * @param current 路径 → 条数（只含条数大于 0 的文件）
     * @param details 路径 → 命中的行，只用于报错时指给人看
     */
    static void assertCountsOnlyShrink(Map<String, Integer> current, Map<String, List<String>> details,
            Path file, String what) {
        if (recording()) {
            List<String> lines = new ArrayList<>();
            new TreeMap<>(current).forEach((path, n) -> lines.add(path + " " + n));
            rewrite(file, lines);
            return;
        }
        Map<String, Integer> frozen = new TreeMap<>();
        for (String line : read(file)) {
            int cut = line.lastIndexOf(' ');
            frozen.put(line.substring(0, cut).trim(), Integer.parseInt(line.substring(cut + 1)));
        }
        List<String> grown = new ArrayList<>();
        new TreeMap<>(current).forEach((path, n) -> {
            int known = frozen.getOrDefault(path, 0);
            if (n > known) {
                grown.add(path + "：基线 " + known + " 处，现在 " + n + " 处\n      "
                        + String.join("\n      ", details.getOrDefault(path, List.of())));
            }
        });
        assertThat(grown)
                .as("**新增的违反**（比基线 " + file.getFileName() + " 多）。" + what)
                .isEmpty();
        List<String> shrunk = new ArrayList<>();
        frozen.forEach((path, known) -> {
            int n = current.getOrDefault(path, 0);
            if (n < known) {
                shrunk.add(path + "：基线 " + known + " 处，现在 " + n + " 处");
            }
        });
        assertThat(shrunk)
                .as("这些文件已经改好了一部分，把基线 " + file.getFileName() + " 里的条数跟着改小（清零的删行）。"
                        + "不改的话，降下去的额度会被下一处新增悄悄用掉。")
                .isEmpty();
    }

    /**
     * 扫 {@code backend} 与 {@code backend-plugins} 的全部主代码，按文件数正则命中的处数，再与基线比。
     *
     * @param home 唯一允许这么写的文件（公共件自己），写包路径加文件名
     */
    static void assertMatchesOnlyShrink(Pattern direct, String home, Path file, String what) throws IOException {
        Path repo = Path.of("..", "..").toAbsolutePath().normalize();
        Map<String, Integer> counts = new TreeMap<>();
        Map<String, List<String>> hits = new TreeMap<>();
        for (String root : List.of("backend", "backend-plugins")) {
            try (var paths = Files.walk(repo.resolve(root))) {
                for (Path f : paths.filter(x -> x.toString().endsWith(".java"))
                        .filter(x -> x.toString().contains("/src/main/"))
                        .filter(x -> !x.endsWith(home)).toList()) {
                    String text = Files.readString(f, StandardCharsets.UTF_8);
                    String key = repo.relativize(f).toString();
                    direct.matcher(text).results().forEach(m -> {
                        counts.merge(key, 1, Integer::sum);
                        hits.computeIfAbsent(key, k -> new ArrayList<>())
                                .add("第 " + (text.substring(0, m.start()).lines().count()) + " 行");
                    });
                }
            }
        }
        assertCountsOnlyShrink(counts, hits, file, what);
    }

    private static void rewrite(Path file, List<String> data) {
        try {
            List<String> out = new ArrayList<>();
            if (Files.exists(file)) {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    String t = line.trim();
                    if (!t.isEmpty() && !t.startsWith("#")) {
                        break;
                    }
                    out.add(line);
                }
            }
            out.addAll(data);
            Files.write(file, out, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

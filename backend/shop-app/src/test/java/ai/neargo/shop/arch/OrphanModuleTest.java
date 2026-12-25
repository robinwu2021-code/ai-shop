package ai.neargo.shop.arch;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.LinkedHashSet;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.FileVisitResult;
import java.nio.file.attribute.BasicFileAttributes;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 不在构建里的 Java 源码目录 = <b>没人会发现它已经过时的代码</b>。
 *
 * <p>这条守卫来自仓库根目录那个 `shop-svc-fulfillment/`：6 个 Java 文件、
 * 没有 {@code pom.xml}、不在父 pom 的 {@code <modules>} 里，<b>从来没参与过构建</b>。
 * 它在那儿放了足够久，久到 {@code backend/shop-core/fulfillment/} 里的真身
 * 已经在 4 个文件上走到了前面，而那份副本一行都没动过。
 *
 * <p><b>危害不是占地方，是它看起来像代码。</b>
 * 搜索会命中它、IDE 会打开它、读的人会把它当成现状 ——
 * 而它既不会编译失败，也不会有任何测试变红。
 * 交接文档为它专门留了一节「一处需要你确认的遗留」，
 * 因为上一轮无法证明没人引用它。
 *
 * <p>顺带记下删它时的一个教训：那份副本在 {@code PickupOrderVO} 上有两行
 * <b>真身已经丢掉</b>的字段注释（为什么只给昵称、为什么只给手机后四位）。
 * 「是重复所以删掉」这个判断当时是错的 —— <b>先比对再删</b>。
 */
@DisplayName("孤儿模块")
class OrphanModuleTest {

    /** 仓库根（本测试的工作目录是 {@code backend/shop-app}） */
    private static final Path REPO = Paths.get("").toAbsolutePath().getParent().getParent();

    /**
     * 不参与 Maven 构建、但**允许**存在 Java 文件的地方。
     *
     * <p>{@code native-plugins}（2026-10-07）：B 端 App 的 Android 原生插件源码，与 {@code android-shell}
     * 同一类 —— 由 Gradle 编，不归 Maven。它曾经只是「留档」、要人记得放回仓库外的离线工程，
     * 正是本测试要防的副本；现在 {@code b-app/offline/build-apk.sh} 每次打包先从这里同步过去，
     * 仓库这份就是被编译的那份，不会再分叉。
     *
     * <p>{@code ops-navigation}（2026-11-11）：166 运营导航发布工具 {@code deploy/ume/ops-navigation}。
     * {@code MenuMigration}/{@code MenuSnapshot} 每次发布都从这个目录编译、在 ai-shop-ops 同镜像的一次性容器里执行
     * （见该目录 README），与 {@code native-plugins} 同理 —— 仓库这份就是被执行的那份，不是留档副本。
     */
    private static final List<String> ALLOWED = List.of(
            "node_modules", "target", ".git", "android-shell", "dist", "native-plugins", "ops-navigation");

    // 独立执行的发布、本地运行冒烟工具和固定种子素材生成器。
    private static final Set<Path> STANDALONE_TOOLS = Set.of(
            Path.of("deploy/ume/mitake/RuntimeSmoke.java"),
            // 发票 PDF 归档保留任务由部署说明指定的 javac 和宿主机脚本执行。
            Path.of("deploy/tencent/invoice-pdf-retention/InvoicePdfRetention.java"),
            // 首店演练的接口核对：api_check.py 用 java 直接跑这一个文件，读打好的包。
            Path.of("deploy/ume/food-release/api-check/Shapes.java"),
            Path.of("scripts/captcha/GenerateSliderImages.java"),
            Path.of("scripts/local-platform-runtime/LocalMysqlHistoricalSmoke.java"));

    @Test
    @DisplayName("★★ Maven 之外不得有 Java 源码目录 —— 不参与构建的代码不会有任何东西提醒你它已经过时")
    void noJavaOutsideTheMavenBuild() throws IOException {
        Set<Path> registered = declaredMavenModuleRoots();
        List<String> orphans = new ArrayList<>();
        for (Path top : Files.list(REPO).filter(Files::isDirectory).toList()) {
            String name = top.getFileName().toString();
            if (name.equals("backend") || name.startsWith(".") || ALLOWED.contains(name)) {
                continue;
            }
            try (var files = Files.walk(top)) {
                files.filter(f -> f.toString().endsWith(".java"))
                        .filter(f -> ALLOWED.stream().noneMatch(a -> f.toString().contains("/" + a + "/")))
                        .filter(f -> !STANDALONE_TOOLS.contains(REPO.relativize(f)))
                        .filter(f -> registered.stream().noneMatch(module ->
                                f.startsWith(module.resolve("src/main/java"))
                                        || f.startsWith(module.resolve("src/test/java"))))
                        .findFirst()
                        .ifPresent(f -> orphans.add(REPO.relativize(f).toString()));
            }
        }
        assertThat(orphans)
                .as("""
                        这些 Java 文件在 backend/ 之外，且没有实际 Maven module 登记：%s

                          不参与构建的代码**不会编译失败、不会有测试变红**，
                          于是它会静静地跟真身分叉 —— 而搜索会命中它、读的人会把它当成现状。

                          要么把它挪进 backend/ 的某个模块（并登记进父 pom 的 <modules>），
                          要么删掉。**删之前先与真身逐个比对**：
                          上一个孤儿副本里有两行真身已经丢掉的注释。""", orphans)
                .isEmpty();
    }

    /** Read actual module declarations, including profile modules and standalone plugin reactors. */
    private static Set<Path> declaredMavenModuleRoots() throws IOException {
        List<Path> poms = new ArrayList<>();
        Files.walkFileTree(REPO, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                String name = dir.getFileName().toString();
                return !dir.equals(REPO) && (name.startsWith(".") || ALLOWED.contains(name))
                        ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (file.getFileName().toString().equals("pom.xml")) poms.add(file);
                return FileVisitResult.CONTINUE;
            }
        });
        Set<Path> registered = new LinkedHashSet<>();
        try {
            var factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            for (Path pom : poms) {
                var document = factory.newDocumentBuilder().parse(pom.toFile());
                var modules = document.getElementsByTagNameNS("*", "module");
                for (int i = 0; i < modules.getLength(); i++) {
                    Path module = pom.getParent().resolve(modules.item(i).getTextContent().trim()).normalize();
                    if (module.startsWith(REPO) && Files.isRegularFile(module.resolve("pom.xml")))
                        registered.add(module);
                }
            }
        } catch (javax.xml.parsers.ParserConfigurationException | org.xml.sax.SAXException failure) {
            throw new IOException("Cannot verify Maven module declarations", failure);
        }
        return registered;
    }

    @Test
    @DisplayName("★★ backend/ 下每个有 Java 源码的目录都要在父 pom 的 <modules> 里")
    void everyBackendModuleIsInTheAggregator() throws IOException {
        String pom = Files.readString(REPO.resolve("backend/pom.xml"), StandardCharsets.UTF_8);
        List<String> unregistered = new ArrayList<>();
        for (Path dir : Files.list(REPO.resolve("backend")).filter(Files::isDirectory).toList()) {
            String name = dir.getFileName().toString();
            if (name.startsWith(".") || ALLOWED.contains(name)) {
                continue;
            }
            if (!Files.isDirectory(dir.resolve("src/main/java"))) {
                continue;
            }
            if (!pom.contains("<module>" + name + "</module>")) {
                unregistered.add(name);
            }
        }
        assertThat(unregistered)
                .as("这些目录有 Java 源码但不在 backend/pom.xml 的 <modules> 里：%s\n"
                        + "  同样是「看着像代码、实际不参与构建」—— 只是位置更隐蔽，\n"
                        + "  因为它就在 backend/ 下，和真模块并排。", unregistered)
                .isEmpty();
    }
}

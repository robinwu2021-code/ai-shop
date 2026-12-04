package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 到店单只有一个写入口（TDD-主干挂接端口 §2.2）：生产代码里只有 {@code VisitServiceImpl} 能用
 * {@code ord_visit*} 的 Mapper；行业插件经 {@code spi.trade.VisitPort}，不直写，也不另写 SQL。
 */
@DisplayName("架构 · 到店单状态只由 VisitService 写")
class VisitSingleWriterTest {
    private static final Path ROOT = Paths.get(System.getProperty("user.dir")).getParent().getParent();
    private static final String OWNER = "backend/shop-core/src/main/java/ai/neargo/shop/trade/visit/VisitServiceImpl.java";
    private static final Pattern ACCESS = Pattern.compile(
            "ai\\.neargo\\.shop\\.store\\.mapper\\.VisitMappers|\\bOrdVisit(Line|Attendee)?\\b|\\bord_visit(_line|_attendee)?\\b");

    @Test
    void onlyTheVisitServiceTouchesTheVisitTables() throws IOException {
        List<String> hits;
        try (Stream<Path> files = Stream.of("backend", "backend-plugins").map(ROOT::resolve).filter(Files::isDirectory)
                .flatMap(VisitSingleWriterTest::walk)) {
            hits = files.filter(p -> p.toString().endsWith(".java") && p.toString().contains("/src/main/java/")
                            && !p.toString().contains("/target/") && !p.toString().contains("/shop-store-mybatis/"))
                    .map(p -> ROOT.relativize(p).toString().replace('\\', '/'))
                    .filter(rel -> !rel.equals(OWNER))
                    .filter(rel -> ACCESS.matcher(CoreIndustryNeutralTest.stripComments(read(ROOT.resolve(rel)))).find())
                    .sorted().toList();
        }
        assertThat(hits).as("到店单表只经 VisitPort 访问").isEmpty();
    }

    private static Stream<Path> walk(Path base) {
        try {
            return Files.walk(base);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String read(Path p) {
        try {
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}

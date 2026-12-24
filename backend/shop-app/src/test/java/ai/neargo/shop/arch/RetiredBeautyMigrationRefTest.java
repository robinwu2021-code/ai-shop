package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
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
 * 美业私有迁移 2026-11-29 已退役（美业插件 README）：私有迁移的校验类、迁移脚本目录、迁移历史表都已删除。
 * {@code shop.beauty.migration.mode} 不在其内：现在的美业行业库迁移仍用它。
 * shop-app 测试源码不得再引用它们（TDD-交易域旧库配置清理 C1）。
 */
@DisplayName("架构 · shop-app 测试不引用已退役的美业私有迁移")
class RetiredBeautyMigrationRefTest {
    private static final Path TEST_SRC = Paths.get(System.getProperty("user.dir")).resolve("src/test/java");
    private static final Pattern RETIRED = Pattern.compile(
            String.join("|", "Beauty" + "SchemaValidator",
                    "db/industry/" + "beauty", "bty_flyway" + "_history"));

    @Test
    void noRetiredBeautyMigrationReference() throws IOException {
        try (Stream<Path> files = Files.walk(TEST_SRC)) {
            List<String> hits = files.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> RETIRED.matcher(read(p)).find())
                    .map(p -> TEST_SRC.relativize(p).toString())
                    .sorted()
                    .toList();
            assertThat(hits).as("引用已退役美业私有迁移的测试文件").isEmpty();
        }
    }

    private static String read(Path p) {
        try {
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

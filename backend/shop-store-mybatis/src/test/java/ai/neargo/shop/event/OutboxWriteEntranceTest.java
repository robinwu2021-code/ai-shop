package ai.neargo.shop.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 读源码的约束：业务代码只能经 {@link OutboxEventBus} 发事件，不能自己往发件箱表里写行（D33）。 */
@DisplayName("发件箱只有一个写入口")
class OutboxWriteEntranceTest {

    private static final Pattern RAW_SQL = Pattern.compile("(?i)insert\\s+(ignore\\s+)?into\\s+`?sys_outbox`?[\\s(]");
    private static final Pattern MAPPER_WRITE = Pattern.compile("\\.\\s*(insert|insertIfAbsent)\\s*\\(");

    @Test
    void onlyTheEventBusWritesTheOutbox() throws IOException {
        try (var files = Files.walk(Path.of("..").toAbsolutePath().normalize())) {
            List<String> writers = files
                    .filter(p -> p.toString().contains("/src/main/java/") && p.toString().endsWith(".java"))
                    .filter(OutboxWriteEntranceTest::writesOutbox)
                    .map(p -> p.getFileName().toString()).sorted().toList();
            // 旧格式的两处写法都在这里：表映射与它唯一的调用者。统一模式的写入在 JdbcOutboxStore（表名是拼出来的）
            assertThat(writers).containsExactly("OutboxEventBus.java", "SysOutboxMapper.java");
        }
    }

    private static boolean writesOutbox(Path file) {
        try {
            String source = Files.readString(file);
            return RAW_SQL.matcher(source).find()
                    || source.contains("SysOutboxMapper") && MAPPER_WRITE.matcher(source).find();
        } catch (IOException e) {
            throw new IllegalStateException(file.toString(), e);
        }
    }
}

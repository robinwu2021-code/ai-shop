package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** 余额只有储值模块能读写：ArchUnit 看不见 SQL 字符串，所以直接扫源码。 */
class StoredValueBoundaryArchTest {

    private static final Path BACKEND = Paths.get(System.getProperty("user.dir")).getParent();
    private static final Pattern TABLE = Pattern.compile(
            "\\bsv_(account|lot|recharge|voucher|entry|hold_allocation)\\b");
    private static final Pattern COMMENT = Pattern.compile("^\\s*(/\\*|\\*|//).*");

    @Test
    void only_storedvalue_touches_sv_tables() throws IOException {
        List<String> hits = new ArrayList<>();
        int own = 0;
        try (Stream<Path> files = Files.walk(BACKEND)) {
            for (Path file : files.filter(StoredValueBoundaryArchTest::production).toList()) {
                boolean inside = file.toString().contains("/ai/neargo/shop/storedvalue/");
                for (String line : Files.readAllLines(file)) {
                    if (COMMENT.matcher(line).matches() || !TABLE.matcher(line).find()) continue;
                    if (inside) own++;
                    else hits.add(BACKEND.relativize(file) + ": " + line.strip());
                }
            }
        }
        assertThat(own).as("扫描范围没有落空").isPositive();
        assertThat(hits).as("要余额走 spi.marketing 的储值端口，不要直接读写储值表").isEmpty();
    }

    private static boolean production(Path file) {
        String path = file.toString();
        return path.endsWith(".java") && path.contains("/src/main/java/");
    }
}

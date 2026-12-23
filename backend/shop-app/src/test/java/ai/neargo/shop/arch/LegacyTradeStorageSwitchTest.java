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
 * 旧库交易数据不迁移、旧库设置从代码里清掉（用户 2026-12-03）：门店单、活动事实、退款、线下收款只走设计表，
 * 生产代码不得再有切回旧表的开关（TDD-交易域旧库配置清理 C2）。
 */
@DisplayName("架构 · 交易存储没有切回旧表的开关")
class LegacyTradeStorageSwitchTest {
    private static final Path BACKEND = Paths.get(System.getProperty("user.dir")).getParent();
    private static final Pattern SWITCH = Pattern.compile(
            "shop\\.trade\\.canonical-(storage|offline-records)|canonical(Storage|OfflineRecords)\\b");
    /** 开关拿掉后仍直接读写旧表的 SQL —— 新数据只在设计表里，读旧表等于看不见它们。 */
    private static final Pattern LEGACY_SQL = Pattern.compile(
            "(?i)\\b(FROM|JOIN|INTO|UPDATE)\\s+(ord_refund_execution|ord_offline_record(_event)?|ord_store_collection"
            + "|ord_pos_activity_line)\\b");
    /** 实体挂着旧表名，等于随时能用通用 Mapper 去读写它（TDD-收款事实与异常收款统一 §3.5） */
    private static final Pattern LEGACY_ENTITY = Pattern.compile(
            "@TableName\\s*\\(\\s*(value\\s*=\\s*)?\"(ord_offline_record(_event)?|ord_store_collection)\"");

    @Test
    void noLegacyStorageSwitch() throws IOException {
        try (Stream<Path> files = Files.walk(BACKEND)) {
            List<String> hits = files
                    .filter(p -> p.toString().contains("/src/main/"))
                    .filter(p -> !p.toString().contains("/target/"))
                    .filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".yml")
                            || p.toString().endsWith(".properties"))
                    .filter(p -> SWITCH.matcher(read(p)).find())
                    .map(p -> BACKEND.relativize(p).toString())
                    .sorted()
                    .toList();
            assertThat(hits).as("仍读取 canonical-* 开关的生产文件").isEmpty();
        }
    }

    @Test
    void noSqlAgainstLegacyTradeTables() throws IOException {
        try (Stream<Path> files = Files.walk(BACKEND)) {
            List<String> hits = files
                    .filter(p -> p.toString().contains("/src/main/java/") && p.toString().endsWith(".java"))
                    .filter(p -> LEGACY_SQL.matcher(read(p)).find())
                    .map(p -> BACKEND.relativize(p).toString())
                    .sorted()
                    .toList();
            assertThat(hits).as("仍用 SQL 读写旧交易表的生产文件").isEmpty();
        }
    }

    @Test
    void noEntityMappedToLegacyReceiptTables() throws IOException {
        try (Stream<Path> files = Files.walk(BACKEND)) {
            List<String> hits = files
                    .filter(p -> p.toString().contains("/src/main/java/") && p.toString().endsWith(".java"))
                    .filter(p -> LEGACY_ENTITY.matcher(read(p)).find())
                    .map(p -> BACKEND.relativize(p).toString())
                    .sorted()
                    .toList();
            assertThat(hits).as("仍挂着旧收款表名的实体；收款只存 ord_payment").isEmpty();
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

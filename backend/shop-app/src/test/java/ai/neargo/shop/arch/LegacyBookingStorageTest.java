package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 资源预约只在行业库（TDD-美业预约收口行业库 AC1、AC5）：平台旧表、交易库预约表、读写开关与平台预约协议都不许回流。
 */
@DisplayName("架构 · 预约数据只在行业库")
class LegacyBookingStorageTest {
    private static final Path BACKEND = Paths.get(System.getProperty("user.dir")).getParent();
    private static final Path PLUGINS = BACKEND.getParent().resolve("backend-plugins");
    /** 主库旧预约表与交易库旧预约单表：SQL 或表名注解里出现即算。 */
    private static final Pattern LEGACY_TABLE = Pattern.compile("(?i)(\\b(FROM|JOIN|INTO|UPDATE|TABLE)\\s+`?|\")"
            + "(mch_resource\\w*|mch_booking_\\w+|mch_schedule_rule|mch_personnel_skill|ord_appointment\\w*"
            + "|bty_appointment_operation)\\b");
    /** 引擎表只能出现在字符串里给行业句柄用；库名前缀（`n_trade*.rsv_`）一律不许。 */
    private static final Pattern RSV_IN_STRING = Pattern.compile("\"[^\"\\n]*\\brsv_[a-z_]+");
    private static final Pattern RSV_QUALIFIED = Pattern.compile("(?i)`?\\w+`?\\.`?rsv_[a-z_]+");
    private static final Pattern SWITCH = Pattern.compile(
            "rsv-canonical|rsv-create|rsv-read|rsvCanonical|BookingReadTables");
    private static final String BEAUTY_CORE = "shop-industry-beauty/beauty-core/";

    @Test
    void noProductionSqlAgainstLegacyBookingTables() {
        assertThat(productionFiles(p -> p.toString().endsWith(".java"), LEGACY_TABLE))
                .as("仍读写平台旧预约表或交易库预约单表的生产文件").isEmpty();
    }

    @Test
    void bookingEngineTablesOnlyInBeautyCoreAndNeverQualifiedByDatabase() {
        List<String> outside = productionFiles(p -> p.toString().endsWith(".java"), RSV_IN_STRING).stream()
                .filter(file -> !file.contains(BEAUTY_CORE)).toList();
        assertThat(outside).as("美业 beauty-core 之外读写 rsv_* 的生产文件").isEmpty();
        assertThat(productionFiles(p -> p.toString().endsWith(".java"), RSV_QUALIFIED))
                .as("拼库名访问 rsv_* 的生产文件").isEmpty();
    }

    @Test
    void noBookingStorageSwitch() {
        assertThat(productionFiles(p -> p.toString().matches(".*\\.(java|yml|yaml|properties)$"), SWITCH))
                .as("仍读取 shop.booking.rsv-* 开关或 BookingReadTables 的生产文件").isEmpty();
    }

    @Test
    void platformBookingProtocolIsGone() {
        assertThat(BACKEND.resolve("shop-merchant/src/main/java/ai/neargo/shop/merchant/booking")).doesNotExist();
        for (String retired : List.of("ai.neargo.shop.spi.resource.ResourceBookingPort",
                "ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort",
                "ai.neargo.shop.spi.resource.ResourceCommandFactsPort",
                "ai.neargo.shop.spi.resource.ResourceBookingInternalApi",
                "ai.neargo.shop.spi.resource.ResourceRecoveryInternalApi",
                "ai.neargo.shop.spi.resource.ResourceCandidatesPort",
                "ai.neargo.shop.spi.resource.ResourceFactsPort",
                "ai.neargo.shop.spi.schedule.ScheduleWindowsPort",
                "ai.neargo.shop.spi.trade.AppointmentPostpaidAdmissionPort")) {
            assertThatThrownBy(() -> Class.forName(retired)).as(retired).isInstanceOf(ClassNotFoundException.class);
        }
    }

    private static List<String> productionFiles(Predicate<Path> type, Pattern pattern) {
        List<String> hits = new ArrayList<>();
        for (Path root : List.of(BACKEND, PLUGINS)) {
            if (!Files.isDirectory(root)) { continue; }
            try (Stream<Path> files = Files.walk(root)) {
                files.filter(p -> p.toString().contains("/src/main/") && !p.toString().contains("/target/"))
                        .filter(type)
                        .filter(p -> pattern.matcher(read(p)).find())
                        .map(p -> BACKEND.getParent().relativize(p).toString())
                        .forEach(hits::add);
            } catch (IOException e) { throw new UncheckedIOException(e); }
        }
        return hits.stream().sorted().toList();
    }

    private static String read(Path p) {
        try { return Files.readString(p, StandardCharsets.UTF_8); }
        catch (IOException e) { throw new UncheckedIOException(e); }
    }
}

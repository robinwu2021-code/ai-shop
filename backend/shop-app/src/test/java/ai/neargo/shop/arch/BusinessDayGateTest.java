package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 交易代码里「今天是哪天」「某一天从几点到几点」只从 {@code BusinessCalendar} / {@code StoreCalendars} 取
 * （TDD-汇总切日不随时区变 AC3）：各处自己换算，总有一处拿错时区。
 */
@DisplayName("架构 · 交易代码按日切只走业务日历")
class BusinessDayGateTest {

    private static final Path TRADE = Path.of(System.getProperty("user.dir")).getParent()
            .resolve("shop-core/src/main/java/ai/neargo/shop/trade");
    private static final Pattern OWN_DAY = Pattern.compile("\\b(?:LocalDate|YearMonth)\\s*\\.\\s*now\\s*\\("
            + "|\\.\\s*atStartOfDay\\s*\\(|\\bLocalDateTime\\s*\\.\\s*now\\s*\\([^)]*\\)\\s*\\.\\s*toLocalDate\\s*\\("
            + "|(?i:\\bCUR(?:RENT_)?DATE\\b)");
    /** 汇总、班次、日结连 JVM 默认时区都不该碰：要比较 JVM 时区的列，用 {@code DayRange} 给的边界 */
    private static final Pattern JVM_ZONE = Pattern.compile("\\bsystemDefault(?:Zone)?\\b|\\bTimeZone\\s*\\.\\s*getDefault\\b");
    private static final Pattern DAILY = Pattern.compile("(?:MoneySummary|CashShift|DayClose|BusinessDays).*\\.java");
    /** 注释换成空格；字符串留下，SQL 也要查 */
    private static final Pattern TOKEN = Pattern.compile(
            "/\\*.*?\\*/|//[^\\n]*|\"\"\".*?\"\"\"|\"(?:\\\\.|[^\"\\\\\\n])*\"", Pattern.DOTALL);

    @Test
    void tradeTakesDaysFromTheBusinessCalendar() throws IOException {
        assertThat(hits(OWN_DAY, p -> true)).as("自己算了某一天的边界，改用 BusinessCalendar.range 或 StoreCalendars").isEmpty();
    }

    @Test
    void dailyTotalsNeverReadTheJvmZone() throws IOException {
        assertThat(hits(JVM_ZONE, p -> DAILY.matcher(p.getFileName().toString()).matches()))
                .as("汇总、班次、日结取了 JVM 默认时区").isEmpty();
    }

    /** 规则真的认得出这些写法，免得正则写坏了一直是绿的 */
    @Test
    void theRulesRecogniseTheForbiddenForms() {
        assertThat(List.of("LocalDate.now()", "LocalDate.now(zone)", "d.atStartOfDay(zone)", "WHERE d = CURDATE()",
                "current_date", "LocalDateTime.now(clock).toLocalDate()")).allMatch(s -> OWN_DAY.matcher(s).find());
        assertThat(List.of("ZoneId.systemDefault()", "Clock.systemDefaultZone()", "TimeZone.getDefault()"))
                .allMatch(s -> JVM_ZONE.matcher(s).find());
        assertThat(List.of("LocalDateTime.now()", "calendar.today()", "currentDate")).noneMatch(
                s -> OWN_DAY.matcher(s).find());
    }

    private static List<String> hits(Pattern forbidden, Predicate<Path> scope) throws IOException {
        try (Stream<Path> files = Files.walk(TRADE)) {
            List<Path> sources = files.filter(p -> p.toString().endsWith(".java")).filter(scope).sorted().toList();
            assertThat(sources).as("没扫到源码").isNotEmpty();
            return sources.stream().flatMap(p -> forbidden.matcher(withoutComments(p)).results()
                    .map(m -> TRADE.relativize(p) + " " + m.group())).toList();
        }
    }

    private static String withoutComments(Path p) {
        try {
            return TOKEN.matcher(Files.readString(p, StandardCharsets.UTF_8))
                    .replaceAll(m -> m.group().startsWith("/") ? " " : Matcher.quoteReplacement(m.group()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

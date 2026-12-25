package ai.neargo.shop.common.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

class BusinessCalendarTest {

    /** UTC 12-03 16:30 = UTC+8 12-04 00:30：容器按 UTC 算会少一天，这正是要统一的原因 */
    private static final Instant LATE_UTC = Instant.parse("2026-12-03T16:30:00Z");

    @Test
    void todayFollowsTheBusinessZoneNotTheJvmZone() {
        var cal = BusinessCalendar.of("+08:00", Clock.fixed(LATE_UTC, ZoneOffset.UTC));
        assertThat(cal.today()).isEqualTo(LocalDate.of(2026, 12, 4));
    }

    @Test
    void dayBoundsAreHalfOpenInUtc() {
        var cal = BusinessCalendar.of("UTC+8", Clock.systemUTC());
        var day = LocalDate.of(2026, 12, 4);
        assertThat(cal.startUtc(day)).isEqualTo(LocalDateTime.of(2026, 12, 3, 16, 0));
        assertThat(cal.endUtc(day)).isEqualTo(LocalDateTime.of(2026, 12, 4, 16, 0));
        assertThat(cal.startOf(day)).isEqualTo(Instant.parse("2026-12-03T16:00:00Z"));
        assertThat(cal.dateOfUtc(LocalDateTime.of(2026, 12, 3, 16, 0))).isEqualTo(day);
        assertThat(cal.dateOfUtc(LocalDateTime.of(2026, 12, 3, 15, 59, 59))).isEqualTo(day.minusDays(1));
    }

    /** 门店时区换进来算；同一段时刻给出 UTC、存储时区、毫秒三种边界 */
    @Test
    void rangeOfAStoreDayInEveryStorageForm() {
        var store = new BusinessCalendar(ZoneOffset.UTC, Clock.fixed(LATE_UTC, ZoneOffset.UTC), ZoneOffset.ofHours(4))
                .in(ZoneId.of("Asia/Taipei"));
        var today = store.range(null, null);
        assertThat(today.first()).isEqualTo(LocalDate.of(2026, 12, 4)).isEqualTo(today.last());
        assertThat(today.startUtc()).isEqualTo(LocalDateTime.of(2026, 12, 3, 16, 0));
        assertThat(today.endUtc()).isEqualTo(LocalDateTime.of(2026, 12, 4, 16, 0));
        assertThat(today.startLocal()).isEqualTo(LocalDateTime.of(2026, 12, 3, 20, 0));
        assertThat(today.endLocal()).isEqualTo(LocalDateTime.of(2026, 12, 4, 20, 0));
        assertThat(today.startMillis()).isEqualTo(Instant.parse("2026-12-03T16:00:00Z").toEpochMilli());
        assertThat(today.endMillis()).isEqualTo(Instant.parse("2026-12-04T16:00:00Z").toEpochMilli());
        assertThat(store.range(LocalDate.of(2026, 12, 1), null).endUtc()).isEqualTo(today.endUtc());
    }

    /** 夏令时切换的那天不是 24 小时 */
    @Test
    void aDaylightSavingDayEndsAtTheNextLocalMidnight() {
        var day = LocalDate.of(2026, 3, 29);
        var range = BusinessCalendar.of("+08:00", Clock.systemUTC()).in(ZoneId.of("Europe/Berlin")).range(day, day);
        assertThat(range.endMillis() - range.startMillis()).isEqualTo(23 * 3600_000L);
    }

    /** 凌晨 4 点切日：3:59 还是昨天，4:00 才是今天；一天仍是首尾相接的半开区间 */
    @Test
    void aCutoverMovesTheDayBoundary() {
        var night = new BusinessCalendar(ZoneOffset.ofHours(8), Clock.fixed(LATE_UTC, ZoneOffset.UTC)).cutover(240);
        var day = LocalDate.of(2026, 12, 4);
        assertThat(night.startOf(day)).isEqualTo(Instant.parse("2026-12-03T20:00:00Z"));
        assertThat(night.startUtc(day.plusDays(1))).isEqualTo(night.endUtc(day));
        assertThat(night.dateOf(Instant.parse("2026-12-03T19:59:59.999Z"))).isEqualTo(day.minusDays(1));
        assertThat(night.dateOf(Instant.parse("2026-12-03T20:00:00Z"))).isEqualTo(day);
        assertThat(night.today()).isEqualTo(day.minusDays(1));
        assertThat(night.in(ZoneOffset.UTC).startOf(day)).isEqualTo(Instant.parse("2026-12-04T04:00:00Z"));
    }

    /**
     * 与各行业原来各写一份的公式逐点一致：起点是「当天零点加切日分钟再定时区」，归属是「墙上时间没到切日分钟算前一天」。
     * 覆盖春秋两次换时、零点换时（圣地亚哥、开罗）、半小时换时（豪勋爵岛）和整天跳过（阿皮亚 2011-12-30）。
     */
    @ParameterizedTest
    @CsvSource({"Asia/Taipei,2026-01-01", "Europe/Berlin,2026-03-27", "Europe/Berlin,2026-10-23",
            "America/Santiago,2026-09-03", "America/Santiago,2026-04-02", "Africa/Cairo,2026-04-22",
            "Australia/Lord_Howe,2026-04-03", "Pacific/Apia,2011-12-28"})
    void matchesTheFormulasItReplaces(String zoneId, LocalDate first) {
        var zone = ZoneId.of(zoneId);
        for (int cutover : new int[] {0, 1, 30, 119, 120, 150, 180, 240, 1439}) {
            var calendar = new BusinessCalendar(zone, Clock.systemUTC()).cutover(cutover);
            for (var day = first; day.isBefore(first.plusDays(5)); day = day.plusDays(1)) {
                assertThat(calendar.startOf(day))
                        .isEqualTo(day.atStartOfDay().plusMinutes(cutover).atZone(zone).toInstant());
                if (cutover == 0) assertThat(calendar.startOf(day)).isEqualTo(day.atStartOfDay(zone).toInstant());
            }
            var end = first.plusDays(5).atStartOfDay(zone).toInstant();
            for (var at = first.atStartOfDay(zone).toInstant(); at.isBefore(end); at = at.plusSeconds(599)) {
                var local = at.atZone(zone);
                var day = local.toLocalDate();
                if (local.getHour() * 60 + local.getMinute() < cutover) day = day.minusDays(1);
                assertThat(calendar.dateOf(at)).as("%s %s %s", zoneId, cutover, at).isEqualTo(day);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 1440})
    void rejectsACutoverOutsideTheDay(int minute) {
        assertThatThrownBy(() -> BusinessCalendar.current().cutover(minute)).isInstanceOf(DateTimeException.class);
    }

    @ParameterizedTest
    @CsvSource({"+08:00,+08:00", "UTC+8,+08:00", "GMT+05:30,+05:30", "+04,+04:00", "Z,Z", "UTC,Z"})
    void acceptsFixedOffsets(String text, String offset) {
        assertThat(BusinessCalendar.parse(text)).isEqualTo(ZoneOffset.of(offset));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Asia/Taipei", "Asia/Shanghai", "nonsense"})
    void rejectsRegionNamesAndGarbage(String text) {
        assertThatThrownBy(() -> BusinessCalendar.parse(text))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(BusinessCalendar.PROPERTY);
    }

    @Test
    void startupDefaultsToUtcPlus8AndReadsTheProperty() {
        var startup = new BusinessZoneEnvironment();
        var config = new BusinessCalendarAutoConfiguration();
        try {
            var env = new MockEnvironment();
            startup.postProcessEnvironment(env, null);
            assertThat(config.businessCalendar().zone()).isEqualTo(ZoneOffset.ofHours(8));
            assertThat(env.getProperty(BusinessCalendar.TIMEZONE_PROPERTY)).isEqualTo("GMT+08:00");

            var custom = new MockEnvironment().withProperty("shop.business-zone", "UTC+4");
            startup.postProcessEnvironment(custom, null);
            assertThat(BusinessCalendar.current().zone()).isEqualTo(ZoneOffset.ofHours(4));
            assertThat(custom.getProperty(BusinessCalendar.TIMEZONE_PROPERTY)).isEqualTo("GMT+04:00");
            assertThat(java.util.TimeZone.getTimeZone(custom.getProperty(BusinessCalendar.TIMEZONE_PROPERTY))
                    .getRawOffset()).isEqualTo(4 * 3600_000);

            assertThatThrownBy(() -> startup.postProcessEnvironment(
                    new MockEnvironment().withProperty("shop.business-zone", "Asia/Taipei"), null))
                    .hasMessageContaining(BusinessCalendar.PROPERTY);
        } finally {
            BusinessCalendar.install(BusinessCalendar.of(BusinessCalendar.DEFAULT_ZONE, Clock.systemUTC()));
        }
    }

    @Test
    void jvmLocalColumnsAreComparedAtTheBusinessMidnight() {
        var original = java.util.TimeZone.getDefault();
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
            var cal = BusinessCalendar.of("+08:00", Clock.fixed(LATE_UTC, ZoneOffset.UTC));
            assertThat(cal.dayStartLocal(cal.today())).isEqualTo(LocalDateTime.of(2026, 12, 3, 16, 0));
            assertThat(cal.dateOfLocal(LocalDateTime.of(2026, 12, 3, 16, 30))).isEqualTo(LocalDate.of(2026, 12, 4));
            assertThat(cal.startMillis(LocalDate.of(2026, 12, 4))).isEqualTo(Instant.parse("2026-12-03T16:00:00Z").toEpochMilli());
            assertThat(cal.dateOfMillis(LATE_UTC.toEpochMilli())).isEqualTo(LocalDate.of(2026, 12, 4));
        } finally {
            java.util.TimeZone.setDefault(original);
        }
    }

    /** 起止由调用方定，不对齐零点也照给的时刻；每种列各用各的时区 */
    @Test
    void aGivenSpanKeepsItsOwnBoundaries() {
        var cal = new BusinessCalendar(ZoneOffset.ofHours(8), Clock.fixed(LATE_UTC, ZoneOffset.UTC),
                ZoneOffset.ofHours(4));
        Instant from = Instant.parse("2026-12-03T20:00:00Z"), to = Instant.parse("2026-12-04T20:00:00Z");
        assertThat(cal.between(from, to)).isEqualTo(new DayRange(LocalDate.of(2026, 12, 4), LocalDate.of(2026, 12, 5),
                LocalDateTime.of(2026, 12, 3, 20, 0), LocalDateTime.of(2026, 12, 4, 20, 0),
                LocalDateTime.of(2026, 12, 4, 0, 0), LocalDateTime.of(2026, 12, 5, 0, 0),
                from.toEpochMilli(), to.toEpochMilli()));
        assertThat(cal.between(from, Instant.parse("2026-12-04T16:00:00Z")).last()).as("止不含，零点整算前一天")
                .isEqualTo(LocalDate.of(2026, 12, 4));
    }
}

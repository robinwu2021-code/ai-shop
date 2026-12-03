package ai.neargo.shop.common.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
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
    void beanDefaultsToUtcPlus8AndReadsTheProperty() {
        var config = new BusinessCalendarAutoConfiguration();
        assertThat(config.businessCalendar(new MockEnvironment()).zone()).isEqualTo(ZoneOffset.ofHours(8));
        assertThat(config.businessCalendar(new MockEnvironment().withProperty("shop.business-zone", "+04:00")).zone())
                .isEqualTo(ZoneOffset.ofHours(4));
    }
}

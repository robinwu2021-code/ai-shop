package ai.neargo.shop.promotion.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 两场活动会不会同时生效（TDD-会员营销走查后补齐 §2.2）。2027-01-04 是周一。 */
class ActivityPeriodTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Taipei");
    private static final long NOW = at("2027-01-01T12:00");

    private static final String WED = "{\"weekdays\":[3]}";
    private static final String WED_MORNING = "{\"weekdays\":[3],\"from\":\"08:00\",\"to\":\"12:00\"}";
    private static final String WED_AFTERNOON = "{\"weekdays\":[3],\"from\":\"12:00\",\"to\":\"20:00\"}";
    private static final String DAILY_NOON = "{\"weekdays\":[],\"from\":\"11:00\",\"to\":\"13:00\"}";

    private static long at(String local) {
        return LocalDateTime.parse(local).atZone(ZONE).toInstant().toEpochMilli();
    }

    private static ActivityPeriod period(String from, String to, String rule) {
        return ActivityPeriod.of(from == null ? null : at(from), to == null ? null : at(to), rule);
    }

    private static boolean overlap(ActivityPeriod a, ActivityPeriod b) {
        boolean result = a.overlaps(b, NOW, ZONE);
        assertThat(b.overlaps(a, NOW, ZONE)).as("换个方向问，答案一样").isEqualTo(result);
        return result;
    }

    @Test
    @DisplayName("只有日期：有一段重合就算；一场结束正好另一场开始不算；没有起止的当一直有效")
    void dates() {
        var first = period("2027-01-04T00:00", "2027-01-10T00:00", null);
        assertThat(overlap(first, period("2027-01-09T00:00", "2027-01-20T00:00", null))).isTrue();
        assertThat(overlap(first, period("2027-01-10T00:00", "2027-01-20T00:00", null))).isFalse();
        assertThat(overlap(first, period(null, null, null))).isTrue();
        assertThat(overlap(first, period("2027-01-12T00:00", null, null))).isFalse();
    }

    @Test
    @DisplayName("日期重叠，但星期或时段碰不到：不算")
    void weekdaysAndHours() {
        String from = "2027-01-04T00:00";
        String to = "2027-02-04T00:00";
        assertThat(overlap(period(from, to, WED), period(from, to, "{\"weekdays\":[4,5]}"))).isFalse();
        assertThat(overlap(period(from, to, WED_MORNING), period(from, to, WED_AFTERNOON))).isFalse();
        assertThat(overlap(period(from, to, WED_MORNING), period(from, to, DAILY_NOON))).isTrue();
        assertThat(overlap(period(from, to, WED), period(from, to, null))).isTrue();
    }

    @Test
    @DisplayName("重合的那几天里没有轮到周三，或轮到了但时段已过：不算")
    void shortOverlapMustContainTheWeekday() {
        var wednesdays = period(null, null, WED_MORNING);
        assertThat(overlap(wednesdays, period("2027-01-07T00:00", "2027-01-13T00:00", null))).isFalse();
        assertThat(overlap(wednesdays, period("2027-01-06T12:00", "2027-01-13T08:00", null))).isFalse();
        assertThat(overlap(wednesdays, period("2027-01-06T12:00", "2027-01-13T08:01", null))).isTrue();
    }

    @Test
    @DisplayName("已经过去的重叠不算")
    void pastDoesNotCount() {
        var over = period("2026-12-01T00:00", "2026-12-31T00:00", null);
        assertThat(overlap(over, period("2026-12-15T00:00", "2027-03-01T00:00", null))).isFalse();
    }
}

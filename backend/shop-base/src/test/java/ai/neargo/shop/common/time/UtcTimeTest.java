package ai.neargo.shop.common.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 锁住替换前各处自写方法的输出：截断与不截断、空值、毫秒以下精度、1970 年以前。 */
class UtcTimeTest {

    private static final Instant AT = Instant.parse("2026-12-25T03:04:05.123456789Z");
    /** 1970 年以前：时间戳为负，毫秒以下仍向更早的一毫秒舍去 */
    private static final Instant BEFORE_EPOCH = Instant.parse("1969-12-31T23:59:59.998765432Z");

    @Test
    void nowKeepsSubMillis() {
        assertThat(UtcTime.now(Clock.fixed(AT, ZoneOffset.UTC)))
                .isEqualTo(LocalDateTime.of(2026, 12, 25, 3, 4, 5, 123_456_789));
    }

    @Test
    void nowTruncatedDropsSubMillis() {
        assertThat(UtcTime.nowTruncatedToMillis(Clock.fixed(AT, ZoneOffset.UTC)))
                .isEqualTo(LocalDateTime.of(2026, 12, 25, 3, 4, 5, 123_000_000));
    }

    @Test
    void clockZoneDoesNotLeakIn() {
        Clock taipei = Clock.fixed(AT, ZoneId.of("Asia/Taipei"));
        assertThat(UtcTime.now(taipei)).isEqualTo(LocalDateTime.of(2026, 12, 25, 3, 4, 5, 123_456_789));
        assertThat(UtcTime.nowTruncatedToMillis(taipei))
                .isEqualTo(LocalDateTime.of(2026, 12, 25, 3, 4, 5, 123_000_000));
    }

    @Test
    void systemNowIsUtc() {
        LocalDateTime before = LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime now = UtcTime.now();
        LocalDateTime truncated = UtcTime.nowTruncatedToMillis();
        LocalDateTime after = LocalDateTime.now(ZoneOffset.UTC);
        assertThat(now).isBetween(before, after);
        assertThat(truncated).isBetween(before.truncatedTo(ChronoUnit.MILLIS), after);
        assertThat(truncated.getNano() % 1_000_000).isZero();
    }

    @Test
    void instantToUtc() {
        assertThat(UtcTime.of(AT)).isEqualTo(LocalDateTime.of(2026, 12, 25, 3, 4, 5, 123_456_789));
        assertThat(UtcTime.ofTruncatedToMillis(AT)).isEqualTo(LocalDateTime.of(2026, 12, 25, 3, 4, 5, 123_000_000));
        assertThat(UtcTime.of(BEFORE_EPOCH)).isEqualTo(LocalDateTime.of(1969, 12, 31, 23, 59, 59, 998_765_432));
        assertThat(UtcTime.ofTruncatedToMillis(BEFORE_EPOCH))
                .isEqualTo(LocalDateTime.of(1969, 12, 31, 23, 59, 59, 998_000_000));
    }

    @Test
    void millisToUtc() {
        assertThat(UtcTime.of(1_798_167_845_123L)).isEqualTo(LocalDateTime.of(2026, 12, 25, 3, 4, 5, 123_000_000));
        assertThat(UtcTime.of(0L)).isEqualTo(LocalDateTime.of(1970, 1, 1, 0, 0));
        assertThat(UtcTime.of(-1L)).isEqualTo(LocalDateTime.of(1969, 12, 31, 23, 59, 59, 999_000_000));
    }

    @Test
    void utcToInstantAndMillis() {
        LocalDateTime utc = LocalDateTime.of(2026, 12, 25, 3, 4, 5, 123_456_789);
        assertThat(UtcTime.instant(utc)).isEqualTo(AT);
        assertThat(UtcTime.millis(utc)).isEqualTo(1_798_167_845_123L);
        LocalDateTime old = LocalDateTime.of(1969, 12, 31, 23, 59, 59, 998_765_432);
        assertThat(UtcTime.instant(old)).isEqualTo(BEFORE_EPOCH);
        assertThat(UtcTime.millis(old)).isEqualTo(-2L);
    }

    /** 秒以下为零时不带小数，有几位带几位：接口已经这么出，不能补齐也不能截 */
    @Test
    void isoTextKeepsPrecision() {
        assertThat(UtcTime.iso(LocalDateTime.of(2026, 3, 8, 1, 2, 3))).isEqualTo("2026-03-08T01:02:03Z");
        assertThat(UtcTime.iso(LocalDateTime.of(2026, 3, 8, 1, 2, 3, 120_000_000))).isEqualTo("2026-03-08T01:02:03.120Z");
        assertThat(UtcTime.iso(LocalDateTime.of(2026, 3, 8, 1, 2, 3, 123_456_789)))
                .isEqualTo("2026-03-08T01:02:03.123456789Z");
    }

    @Test
    void nullInNullOut() {
        assertThat(UtcTime.of((Long) null)).isNull();
        assertThat(UtcTime.of((Instant) null)).isNull();
        assertThat(UtcTime.ofTruncatedToMillis(null)).isNull();
        assertThat(UtcTime.instant(null)).isNull();
        assertThat(UtcTime.millis(null)).isNull();
        assertThat(UtcTime.iso(null)).isNull();
        assertThatThrownBy(() -> UtcTime.now(null)).isInstanceOf(NullPointerException.class);
    }

    /** 替换前的几种写法与现在逐纳秒相同：先截时刻再换、先换再截、直接用时区取 */
    @Test
    void sameAsTheFormerCopies() {
        for (Instant at : List.of(AT, BEFORE_EPOCH, Instant.EPOCH, Instant.ofEpochMilli(-1), Instant.ofEpochSecond(0, 999_999))) {
            Clock clock = Clock.fixed(at, ZoneOffset.UTC);
            assertThat(UtcTime.now(clock)).isEqualTo(LocalDateTime.now(clock));
            assertThat(UtcTime.nowTruncatedToMillis(clock))
                    .isEqualTo(LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS))
                    .isEqualTo(LocalDateTime.ofInstant(clock.instant().truncatedTo(ChronoUnit.MILLIS), ZoneOffset.UTC));
            assertThat(UtcTime.ofTruncatedToMillis(at))
                    .isEqualTo(LocalDateTime.ofInstant(at.truncatedTo(ChronoUnit.MILLIS), ZoneOffset.UTC));
            assertThat(UtcTime.millis(UtcTime.of(at))).isEqualTo(at.toEpochMilli());
        }
    }
}

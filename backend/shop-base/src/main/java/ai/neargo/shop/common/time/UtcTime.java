package ai.neargo.shop.common.time;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

/**
 * 时刻、毫秒时间戳与库里按 UTC 存的 {@code datetime} 之间的换算，以及 UTC 的「现在」。
 * 都从这里换，不要各写一份，也不要用 JVM 默认时区换。
 *
 * <p>精度看方法名：带 {@code TruncatedToMillis} 的舍去毫秒以下，其余原样保留（系统时钟是微秒或纳秒）。
 * 两者不能随手互换：列精确到毫秒时，只有截断过的值才保证与读回来的相等。
 */
public final class UtcTime {

    private UtcTime() {
    }

    /** 系统时钟的现在，不截断 */
    public static LocalDateTime now() {
        return now(Clock.systemUTC());
    }

    /** 给定时钟的现在，不截断。只取它的时刻，不管它带的时区，结果总是 UTC */
    public static LocalDateTime now(Clock clock) {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    /** 系统时钟的现在，截断到毫秒 */
    public static LocalDateTime nowTruncatedToMillis() {
        return nowTruncatedToMillis(Clock.systemUTC());
    }

    /** 给定时钟的现在，截断到毫秒。只取它的时刻，不管它带的时区，结果总是 UTC */
    public static LocalDateTime nowTruncatedToMillis(Clock clock) {
        return now(clock).truncatedTo(ChronoUnit.MILLIS);
    }

    /** 毫秒时间戳 → 库里的 UTC 时间；空进空出 */
    public static LocalDateTime of(Long epochMilli) {
        return epochMilli == null ? null : of(Instant.ofEpochMilli(epochMilli));
    }

    /** 时刻 → 库里的 UTC 时间，不截断；空进空出 */
    public static LocalDateTime of(Instant at) {
        return at == null ? null : LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    /** 时刻 → 库里的 UTC 时间，截断到毫秒；空进空出 */
    public static LocalDateTime ofTruncatedToMillis(Instant at) {
        return at == null ? null : of(at).truncatedTo(ChronoUnit.MILLIS);
    }

    /** 库里的 UTC 时间 → 时刻，精度不变；空进空出 */
    public static Instant instant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }

    /** 库里的 UTC 时间 → 毫秒时间戳，毫秒以下舍去；空进空出 */
    public static Long millis(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    /** 库里的 UTC 时间 → 带 {@code Z} 的 ISO-8601 文本；空进空出 */
    public static String iso(LocalDateTime utc) {
        return utc == null ? null : instant(utc).toString();
    }
}

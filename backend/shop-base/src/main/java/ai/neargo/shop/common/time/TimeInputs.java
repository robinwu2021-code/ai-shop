package ai.neargo.shop.common.time;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * 请求里用文本传的时刻，只在这里解析：
 * <ul>
 *   <li>带时区（{@code 2027-01-01T02:00:00Z}、{@code …+08:00}）按它自己的时区；</li>
 *   <li>不带时区（{@code 2027-01-01T10:00}）是输入框原值，按业务时区，不按 JVM 时区（部署的 JVM 是 UTC）；</li>
 *   <li>只有日期（{@code 2027-01-01}）取那个业务日开始的时刻；</li>
 *   <li>空、空白返回 null，由调用方决定能不能不填；<b>填错一律报「请求参数有误」</b>，不返回 null ——
 *       返回 null 会被当成没填，条件悄悄失效。</li>
 * </ul>
 *
 * <p>取哪个方法看列的存法。纯日期参数不用这里，直接声明成
 * {@code @DateTimeFormat(iso = ISO.DATE) LocalDate}，边界用 {@link BusinessCalendar#range}。
 */
public final class TimeInputs {

    private TimeInputs() {
    }

    public static Instant instant(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String text = raw.trim();
        BusinessCalendar calendar = BusinessCalendar.current();
        try {
            if (text.length() == 10) {
                return calendar.startOf(LocalDate.parse(text));
            }
            var at = DateTimeFormatter.ISO_DATE_TIME.parseBest(text, OffsetDateTime::from, LocalDateTime::from);
            return at instanceof OffsetDateTime zoned ? zoned.toInstant()
                    : ((LocalDateTime) at).atZone(calendar.zone()).toInstant();
        } catch (DateTimeParseException e) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    /** 写进按 UTC 存的列 */
    public static LocalDateTime utc(String raw) {
        return UtcTime.of(instant(raw));
    }

    /** 写进按 JVM 时区存的列（拿 {@code LocalDateTime.now()} 比较的那些） */
    public static LocalDateTime jvmLocal(String raw) {
        Instant at = instant(raw);
        return at == null ? null : LocalDateTime.ofInstant(at, ZoneId.systemDefault());
    }
}

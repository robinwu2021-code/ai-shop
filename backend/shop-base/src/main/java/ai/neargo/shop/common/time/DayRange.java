package ai.neargo.shop.common.time;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 连续几天对应的一段时刻，左闭右开。由 {@link BusinessCalendar#range} 算出，同一段时刻给三种写法，按列的存法选：
 *
 * @param first      第一天
 * @param last       最后一天（含）
 * @param startUtc   与按 UTC 存的 DATETIME 列比较
 * @param startLocal 与按 JVM 时区存的 DATETIME 列比较（{@code LocalDateTime.now()} 写的、审计列）
 * @param startMillis 与毫秒时间戳列比较
 */
public record DayRange(LocalDate first, LocalDate last, LocalDateTime startUtc, LocalDateTime endUtc,
                       LocalDateTime startLocal, LocalDateTime endLocal, long startMillis, long endMillis) {
}

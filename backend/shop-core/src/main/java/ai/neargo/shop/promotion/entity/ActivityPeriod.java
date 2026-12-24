package ai.neargo.shop.promotion.entity;

import ai.neargo.shop.common.time.UtcTime;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;

/**
 * 一场活动占哪段时间：起止日期，再加每周哪几天、每天哪个时段。只用来判断两场活动会不会同时生效；
 * 某一刻生不生效看 {@link PmtActivity#isActiveAt}。
 *
 * @param startAt 开始时刻（毫秒），空 = 没有开始限制
 * @param endAt   结束时刻（毫秒），空 = 不结束
 */
public record ActivityPeriod(Long startAt, Long endAt, RecurringRule rule) {

    /** 每周规则七天一轮，从起始那天看到下周同一天就够了 */
    private static final int WEEK = 7;

    /** @param scheduleRule 只有每周活动才有，格式见 {@link RecurringRule}；空 = 每天全天 */
    public static ActivityPeriod of(Long startAt, Long endAt, String scheduleRule) {
        return new ActivityPeriod(startAt, endAt, RecurringRule.parse(scheduleRule));
    }

    static ActivityPeriod of(PmtActivity a) {
        return of(UtcTime.millis(a.getStartAt()), UtcTime.millis(a.getEndAt()),
                PmtActivity.RECURRING.equals(a.getScheduleType()) ? a.getScheduleRule() : null);
    }

    /**
     * 从 {@code now} 往后，有没有一刻两边都生效。已经过去的重叠不算；一场结束正好另一场开始也不算。
     *
     * @param zone 每周几、几点按哪个时区算
     */
    public boolean overlaps(ActivityPeriod other, long now, ZoneId zone) {
        long from = Math.max(now, Math.max(orElse(startAt, Long.MIN_VALUE), orElse(other.startAt, Long.MIN_VALUE)));
        long to = Math.min(orElse(endAt, Long.MAX_VALUE), orElse(other.endAt, Long.MAX_VALUE));
        LocalDate first = Instant.ofEpochMilli(from).atZone(zone).toLocalDate();
        for (int i = 0; i <= WEEK; i++) {
            LocalDate day = first.plusDays(i);
            if (!rule.onDay(day) || !other.rule.onDay(day)) {
                continue;
            }
            LocalTime opens = later(rule.from(), other.rule.from());
            LocalTime closes = earlier(rule.to(), other.rule.to());
            long opensAt = day.atTime(opens == null ? LocalTime.MIN : opens).atZone(zone).toInstant().toEpochMilli();
            long closesAt = (closes == null ? day.plusDays(1).atStartOfDay(zone) : day.atTime(closes).atZone(zone))
                    .toInstant().toEpochMilli();
            if (Math.max(opensAt, from) < Math.min(closesAt, to)) {
                return true;
            }
        }
        return false;
    }

    private static long orElse(Long value, long fallback) {
        return value == null ? fallback : value;
    }

    private static LocalTime later(LocalTime a, LocalTime b) {
        return a == null || b != null && b.isAfter(a) ? b : a;
    }

    private static LocalTime earlier(LocalTime a, LocalTime b) {
        return a == null || b != null && b.isBefore(a) ? b : a;
    }
}

package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.BusinessCalendar;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/** 门店当地的一天 {@code [from, to)}；只许看此刻前后各 31 天。 */
record StoreDay(LocalDate date, String zoneId, Instant from, Instant to, Instant now) {
    private static final int DAYS = 31;

    /** {@code date} 为空就是今天。 */
    static StoreDay of(LocalDate date, String zoneId, Instant now) {
        var calendar = BusinessCalendar.current().in(ZoneId.of(zoneId));
        var today = calendar.dateOf(now);
        var wanted = date == null ? today : date;
        if (Math.abs(ChronoUnit.DAYS.between(today, wanted)) > DAYS) throw BizException.of(ErrorCode.BAD_REQUEST);
        return new StoreDay(wanted, zoneId, calendar.startOf(wanted), calendar.startOf(wanted.plusDays(1)), now);
    }

    boolean touches(Instant startAt, Instant endAt) {
        return startAt.isBefore(to) && endAt.isAfter(from);
    }

    Instant clipStart(Instant at) {
        return at.isBefore(from) ? from : at;
    }

    Instant clipEnd(Instant at) {
        return at.isAfter(to) ? to : at;
    }
}

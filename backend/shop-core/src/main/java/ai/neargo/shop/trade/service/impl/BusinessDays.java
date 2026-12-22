package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.trade.mapper.CashShiftMapper;
import ai.neargo.shop.trade.mapper.CashShiftMapper.DayRow;
import ai.neargo.shop.trade.service.CashShiftService.Counter;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * 零售的营业日：门店时区的自然日（TDD-班次钱箱日结上服务端 §2.1）。开班和日结都从这里拿当天的营业日行，
 * 规则只写这一处。门店当天已有行（比如餐饮按切日规则开的）就沿用它的起止，不另建。
 */
final class BusinessDays {
    private BusinessDays() {
    }

    /** 没有就建，然后锁住返回；同一事务里开班与日结因此串行。 */
    static DayRow lock(CashShiftMapper mapper, Counter c, LocalDate date, ZoneId zone) {
        mapper.insertDay(c, BizKey.next(BizKey.BUSINESS_DAY), date, utc(date, zone), utc(date.plusDays(1), zone));
        return mapper.lockDay(c, date);
    }

    private static LocalDateTime utc(LocalDate date, ZoneId zone) {
        return LocalDateTime.ofInstant(date.atStartOfDay(zone).toInstant(), ZoneOffset.UTC);
    }
}

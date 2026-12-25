package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.dto.DayOverviewVO;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.service.DayOverviewService;
import ai.neargo.shop.common.time.UtcTime;

import java.time.Clock;
import java.time.LocalDate;

public final class DayOverviewServiceImpl implements DayOverviewService {
    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final StorePrices market;
    private final Clock clock;

    public DayOverviewServiceImpl(AppointmentPersistence db, AppointmentAccess access, StorePrices market,
            Clock clock) {
        this.db = db;
        this.access = access;
        this.market = market;
        this.clock = clock;
    }

    @Override
    public DayOverviewVO get(String entity, String store, String actor, LocalDate date) {
        access.merchant(entity, store, actor, false);
        var day = StoreDay.of(date, market.timeZone(entity), clock.instant());
        var counts = db.read(() -> db.roots.selectDayCounts(entity, store, UtcTime.of(day.from()),
                UtcTime.of(day.to())));
        return new DayOverviewVO(day.date(), day.zoneId(), counts.booked(), counts.expected(), counts.visitors(),
                counts.waiting(), counts.inService(), counts.finished());
    }
}

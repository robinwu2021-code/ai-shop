package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.booking.mapper.BookingMappers;
import ai.neargo.shop.beauty.booking.mapper.HeldSpanRow;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 到点才知道要发的三种通知（TDD-美业通知提醒与单据打印）：到店提醒、做超时、收退款异常。各店一起扫，由任务系统定时调。
 * 发没发过不另存，重复扫到的由通知号挡住；窗口都比间隔宽，漏跑一两次能补上。
 */
public final class BeautyNoticeScan {
    private static final Logger LOG = LoggerFactory.getLogger(BeautyNoticeScan.class);
    /** 开始前多久提醒，以及停机多久之内还补得上。 */
    private static final Duration REMIND_AHEAD = Duration.ofHours(24);
    private static final Duration REMIND_CATCH_UP = Duration.ofHours(2);
    /** 过了预计结束多久之内提醒技师。 */
    private static final Duration OVERDUE_CATCH_UP = Duration.ofMinutes(10);
    /** 拖过点的，往回看这么久找它压到了谁；下一位开始多久之内提醒前台。 */
    private static final Duration OVERRUN_LOOK_BACK = Duration.ofHours(12);
    private static final Duration OVERLAP_CATCH_UP = Duration.ofMinutes(30);
    /** 刚核对过的收退款可能正在收尾，先不算。 */
    private static final Duration SETTLING = Duration.ofMinutes(1);
    private static final int LIMIT = 500;

    private final AppointmentPersistence db;
    private final BookingMappers.SegmentMapper segments;
    private final OverrunReader overruns;
    private final TradeExceptionServiceImpl exceptions;
    private final BeautyNotices notices;
    private final Clock clock;

    public BeautyNoticeScan(AppointmentPersistence db, BookingMappers.SegmentMapper segments, OverrunReader overruns,
            TradeExceptionServiceImpl exceptions, BeautyNotices notices, Clock clock) {
        this.db = db;
        this.segments = segments;
        this.overruns = overruns;
        this.exceptions = exceptions;
        this.notices = notices;
        this.clock = clock;
    }

    /** @return 扫到几张该提醒的预约，含之前已提醒过的 */
    public int appointments() {
        var now = clock.instant();
        var due = db.read(() -> db.roots.selectStarting(utc(now.plus(REMIND_AHEAD).minus(REMIND_CATCH_UP)),
                utc(now.plus(REMIND_AHEAD)), utc(now.minus(REMIND_CATCH_UP)), LIMIT));
        due.forEach(notices::appointmentDue);
        return due.size();
    }

    /** @return 扫到几段还没做完、已经过点的 */
    public int overdue() {
        var now = clock.instant();
        var spans = db.read(() -> segments.selectOverdueSpans(BeautyTenant.NO, utc(now.minus(OVERRUN_LOOK_BACK)),
                utc(now), LIMIT));
        var recent = utc(now.minus(OVERDUE_CATCH_UP));
        var stores = new LinkedHashSet<Store>();
        for (var span : spans) {
            stores.add(new Store(span.entityNo(), span.storeNo()));
            if (!span.expectedEndAt().isAfter(recent)) continue;
            notices.overdue(db.root(span.entityNo(), span.storeNo(), span.appointmentNo()), span.itemNo(),
                    span.goodsNo(), span.personnelNo(), span.expectedEndAt());
        }
        for (var store : stores) {
            try {
                overlapped(store, now);
            } catch (RuntimeException failure) {
                LOG.warn("[beauty-notice] 门店 {} 被压到的预约没查成，下次再来：{}", store.storeNo(), failure.toString());
            }
        }
        return spans.size();
    }

    /** 还没到开始时间就会被压到的，是有人延长并确认过的，到了开始时间再提醒。 */
    private void overlapped(Store store, Instant now) {
        LocalDateTime from = utc(now.minus(OVERLAP_CATCH_UP)), to = utc(now);
        overruns.overlapped(store.entityNo(), store.storeNo(), now).stream()
                .filter(row -> row.startAt().isAfter(from) && !row.startAt().isAfter(to))
                .map(HeldSpanRow::appointmentNo).distinct()
                .forEach(number -> notices.overlapped(store.entityNo(), store.storeNo(), number));
    }

    /** @return 现在有几条没处理的收退款异常 */
    public int tradeExceptions() {
        var found = exceptions.unhandled(utc(clock.instant().minus(SETTLING)));
        found.forEach(each -> notices.tradeException(each.row(), each.unused()));
        return found.size();
    }

    private record Store(String entityNo, String storeNo) { }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }
}

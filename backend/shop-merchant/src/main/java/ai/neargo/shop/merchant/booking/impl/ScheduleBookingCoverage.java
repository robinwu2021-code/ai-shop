package ai.neargo.shop.merchant.booking.impl;

import ai.neargo.shop.spi.schedule.ScheduleWindowsPort;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Which future bookings would fall outside the working windows after a schedule edit. */
final class ScheduleBookingCoverage {
    private ScheduleBookingCoverage() {}

    /** Bookings (by hold) having any slot not fully inside the union of the windows; unknown times count as outside. */
    static Set<String> outside(List<RsvResourceCreateStore.BookedUnit> units,
            List<ScheduleWindowsPort.Window> windows) {
        var merged = merge(windows);
        var holds = new LinkedHashSet<String>();
        for (var unit : units) {
            if (unit.startAt() == null || unit.endAt() == null
                    || !covered(merged, unit.startAt().toInstant(ZoneOffset.UTC),
                            unit.endAt().toInstant(ZoneOffset.UTC))) {
                holds.add(unit.holdNo());
            }
        }
        return holds;
    }

    private static boolean covered(List<Instant[]> merged, Instant start, Instant end) {
        for (var range : merged) {
            if (!range[0].isAfter(start) && !range[1].isBefore(end)) {
                return true;
            }
        }
        return false;
    }

    /** Adjacent windows (store handoff, chunk boundaries, distinct assignments) join into one working range. */
    private static List<Instant[]> merge(List<ScheduleWindowsPort.Window> windows) {
        var sorted = windows.stream().sorted(Comparator.comparing(ScheduleWindowsPort.Window::startAt)).toList();
        var merged = new ArrayList<Instant[]>();
        for (var window : sorted) {
            var last = merged.isEmpty() ? null : merged.getLast();
            if (last != null && !window.startAt().isAfter(last[1])) {
                if (window.endAt().isAfter(last[1])) {
                    last[1] = window.endAt();
                }
            } else {
                merged.add(new Instant[] {window.startAt(), window.endAt()});
            }
        }
        return merged;
    }
}

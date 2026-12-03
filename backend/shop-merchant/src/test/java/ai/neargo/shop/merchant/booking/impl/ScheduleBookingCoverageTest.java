package ai.neargo.shop.merchant.booking.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ai.neargo.shop.spi.schedule.ScheduleWindowsPort;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ScheduleBookingCoverageTest {
    private static ScheduleWindowsPort.Window window(String from, String until) {
        return new ScheduleWindowsPort.Window("R", "S", "A", Instant.parse(from), Instant.parse(until), List.of("MSR"));
    }

    private static RsvResourceCreateStore.BookedUnit unit(String hold, String start) {
        var at = LocalDateTime.parse(start);
        return new RsvResourceCreateStore.BookedUnit(hold, at, at.plusMinutes(5));
    }

    @Test
    void onlyBookingsLeftOutsideTheNewWindowsAreReported() {
        var windows = List.of(window("2026-12-04T06:00:00Z", "2026-12-04T09:00:00Z"),
                window("2026-12-04T02:00:00Z", "2026-12-04T06:00:00Z"));
        var units = List.of(
                unit("INSIDE", "2026-12-04T03:00"),
                // 跨两个相邻窗口的接缝仍算班内
                unit("SEAM", "2026-12-04T05:58"),
                unit("AFTER", "2026-12-04T09:00"),
                unit("PARTLY", "2026-12-04T01:58"),
                new RsvResourceCreateStore.BookedUnit("UNKNOWN", null, null));
        assertEquals(Set.of("AFTER", "PARTLY", "UNKNOWN"), ScheduleBookingCoverage.outside(units, windows));
        assertEquals(Set.of("INSIDE"),
                ScheduleBookingCoverage.outside(List.of(unit("INSIDE", "2026-12-04T03:00")), List.of()));
    }
}

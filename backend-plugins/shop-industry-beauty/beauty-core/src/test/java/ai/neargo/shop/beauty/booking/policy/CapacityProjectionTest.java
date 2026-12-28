package ai.neargo.shop.beauty.booking.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import ai.neargo.shop.beauty.booking.BeautyBooking.Fact;
import ai.neargo.shop.beauty.booking.BeautyBooking.Type;
import ai.neargo.shop.beauty.booking.entity.RsvResourceBucket;
import ai.neargo.shop.beauty.booking.mapper.SegmentUsageRow;
import ai.neargo.shop.beauty.booking.mapper.UnitUsageRow;
import ai.neargo.shop.common.BizException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 容量计算（自平台 RsvResourceCapacityReadTest 迁来：原来用 H2 表，这里直接给行）。 */
class CapacityProjectionTest {
    private static final LocalDateTime START = LocalDateTime.parse("2026-12-01T02:00:00");
    private static final Fact STAFF = new Fact("R", Type.STAFF, null, "P", "Staff", 6, false, 0);

    private final Map<String, String> bookings = new HashMap<>();
    private final List<UnitRow> units = new ArrayList<>();
    private final List<RsvResourceBucket> buckets = new ArrayList<>();
    private final List<SegmentRow> segments = new ArrayList<>();
    private LocalDateTime expectedEnd = START.plusHours(1);

    @Test
    void heldAndConfirmedFromAnotherStoreAndLiveSegmentsShareStaffCapacity() {
        booking("H", "HELD");
        booking("C", "CONFIRMED");
        booking("U", "IN_USE");
        booking("F", "FINISHED");
        unit("H", "HELD");
        unit("C", "CONFIRMED");
        bucket(1, 1, 1, 1, "OPEN");
        segments.add(new SegmentRow("U", 1, START.minusHours(2), null, null, null));
        segments.add(new SegmentRow("F", 1, START.minusHours(2), START.minusHours(1), START.minusHours(1), null));
        assertEquals(4, used());
        assertEquals(2L, CapacityProjection.actualUsed(segmentRows(), START, START).get("R"));
    }

    @Test
    void unresolvedCleaningDoesNotBecomeFreeWhenNoBucketWasProjected() {
        booking("F", "FINISHED");
        segments.add(new SegmentRow("F", 2, START.minusHours(2), START.minusHours(1), START.minusHours(1), null));
        assertEquals(2, used());
        segments.set(0, new SegmentRow("F", 2, START.minusHours(2), START.minusHours(1), START.minusHours(1), START));
        assertEquals(0, used());
    }

    /** 没结束的段占到预计结束；超时了占到此刻所在的一格（此刻是 START），不占更晚的时段。 */
    @Test
    void openSegmentOccupiesUntilItsExpectedEndOrNow() {
        booking("U", "IN_USE");
        segments.add(new SegmentRow("U", 1, START.minusHours(1), null, null, null));
        expectedEnd = START.plusMinutes(10);
        assertEquals(List.of(1, 1, 0), usedFrom(START, 3));
        expectedEnd = START.minusMinutes(20);
        assertEquals(List.of(1, 0, 0), usedFrom(START, 3));
        assertEquals(Map.of("R", 1L), CapacityProjection.inUse(segmentRows(), START));
    }

    /** 刚结束的段还算在它那一格里，但此刻已经不占资源。 */
    @Test
    void endedSegmentNoLongerUsesTheResourceNow() {
        booking("U", "IN_USE");
        segments.add(new SegmentRow("U", 1, START.minusHours(1), START.plusMinutes(2), null, null));
        assertEquals(1, used());
        assertEquals(Map.of("R", 1L), CapacityProjection.inUse(segmentRows(), START.plusMinutes(1)));
        assertEquals(Map.of(), CapacityProjection.inUse(segmentRows(), START.plusMinutes(2)));
    }

    @Test
    void partialWindowCoversWholeBucketWithoutDoubleCountingSameSegment() {
        booking("F", "FINISHED");
        segments.add(new SegmentRow("F", 2, START.plusMinutes(2), START.plusMinutes(3), START.plusMinutes(3), null));
        bucket(0, 0, 2, 2, "OPEN");
        var window = CapacityProjection.window(START.toInstant(ZoneOffset.UTC),
                START.plusMinutes(1).toInstant(ZoneOffset.UTC), 1);
        var capacity = CapacityProjection.project(List.of(STAFF), window, buckets, unitRows(), segmentRows(), null, START)
                .getFirst();
        assertEquals(2, capacity.used());
        assertEquals(START.plusMinutes(5).toInstant(ZoneOffset.UTC), capacity.to());
    }

    @Test
    void orphanedUnitsAndUnexplainedCountersFailClosed() {
        unit("missing", "HELD");
        bucket(1, 0, 0, 0, "OPEN");
        assertThrows(BizException.class, this::used);
        units.clear();
        buckets.clear();
        bucket(0, 0, 1, 0, "OPEN");
        assertThrows(BizException.class, this::used);
    }

    @Test
    void inactiveUnitWithoutItsTerminalEvidenceDoesNotFreeCapacity() {
        booking("H", "RELEASED");
        units.add(new UnitRow("H", "RELEASED", null));
        bucket(0, 0, 0, 0, "OPEN");
        assertThrows(BizException.class, this::used);
        units.set(0, new UnitRow("H", "RELEASED", START));
        assertEquals(0, used());
    }

    @Test
    void closedBucketDoesNotAdvertiseCapacity() {
        bucket(0, 0, 0, 0, "CLOSED");
        assertEquals(6, used());
    }

    @Test
    void creditedHoldReturnsOnlyItsOwnConfirmationAndCannotReopenAClosedBucket() {
        booking("OWN", "CONFIRMED");
        booking("OTHER_HOLD", "CONFIRMED");
        unit("OWN", "CONFIRMED");
        unit("OTHER_HOLD", "CONFIRMED");
        bucket(0, 2, 0, 0, "OPEN");
        assertEquals(2, used(null));
        assertEquals(1, used("OWN"));
        buckets.getFirst().setStatus("CLOSED");
        assertEquals(6, used("OWN"));
    }

    @Test
    void openOccupationFillsTheResource() {
        var occupied = new Fact("R", Type.STAFF, null, "P", "Staff", 6, true, 0);
        var window = CapacityProjection.window(START.toInstant(ZoneOffset.UTC),
                START.plusMinutes(10).toInstant(ZoneOffset.UTC), 1);
        var rows = CapacityProjection.project(List.of(occupied), window, buckets, unitRows(), segmentRows(), null, START);
        assertEquals(List.of(6, 6), rows.stream().map(r -> r.used()).toList());
    }

    private void booking(String hold, String status) {
        bookings.put(hold, status);
    }

    private void unit(String hold, String status) {
        units.add(new UnitRow(hold, status, null));
    }

    private void bucket(int held, int confirmed, int occupied, int cleaning, String status) {
        var bucket = new RsvResourceBucket();
        bucket.setResourceNo("R");
        bucket.setBucketNo("B");
        bucket.setStartAt(START);
        bucket.setEndAt(START.plusMinutes(5));
        bucket.setCapacity(6);
        bucket.setHeldQty(held);
        bucket.setConfirmedQty(confirmed);
        bucket.setOccupiedQty(occupied);
        bucket.setCleaningQty(cleaning);
        bucket.setStatus(status);
        buckets.add(bucket);
    }

    private List<UnitUsageRow> unitRows() {
        return units.stream().map(u -> new UnitUsageRow("R", "B", START, START.plusMinutes(5), u.status(), 1,
                u.hold(), "RELEASED".equals(u.status()) ? u.releasedAt() : null, null, bookings.get(u.hold()), "S", "L"))
                .toList();
    }

    private List<SegmentUsageRow> segmentRows() {
        return segments.stream().map(s -> new SegmentUsageRow("R", s.qty(), s.start(), s.end(), expectedEnd, s.cleaning(),
                s.cleaned(), s.hold(), bookings.get(s.hold()))).toList();
    }

    private List<Integer> usedFrom(LocalDateTime from, int slots) {
        var window = CapacityProjection.window(from.toInstant(ZoneOffset.UTC),
                from.plusMinutes(slots * 5L).toInstant(ZoneOffset.UTC), 1);
        return CapacityProjection.project(List.of(STAFF), window, buckets, unitRows(), segmentRows(), null, START)
                .stream().map(r -> r.used()).toList();
    }

    private int used() {
        return used(null);
    }

    private int used(String credited) {
        var window = CapacityProjection.window(START.toInstant(ZoneOffset.UTC),
                START.plusMinutes(5).toInstant(ZoneOffset.UTC), 1);
        return CapacityProjection.project(List.of(STAFF), window, buckets, unitRows(), segmentRows(), credited, START)
                .getFirst().used();
    }

    private record UnitRow(String hold, String status, LocalDateTime releasedAt) {}

    private record SegmentRow(String hold, int qty, LocalDateTime start, LocalDateTime end, LocalDateTime cleaning,
            LocalDateTime cleaned) {}
}

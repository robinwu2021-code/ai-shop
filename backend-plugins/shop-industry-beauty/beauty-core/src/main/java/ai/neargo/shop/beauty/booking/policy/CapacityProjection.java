package ai.neargo.shop.beauty.booking.policy;

import ai.neargo.shop.beauty.booking.BeautyBooking.Capacity;
import ai.neargo.shop.beauty.booking.BeautyBooking.Fact;
import ai.neargo.shop.beauty.booking.entity.RsvBooking;
import ai.neargo.shop.beauty.booking.entity.RsvBookingUnit;
import ai.neargo.shop.beauty.booking.entity.RsvResourceBucket;
import ai.neargo.shop.beauty.booking.mapper.SegmentUsageRow;
import ai.neargo.shop.beauty.booking.mapper.UnitUsageRow;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 五分钟一格的容量投影（照搬平台 {@code RsvResourceCapacityRead} 的计算部分，读表另由引擎做）。
 *
 * <p>已用 = 桶内 HELD/CONFIRMED 单元 + 实际使用段（含未完成的清洁）；桶关闭或资源有未结束占用时按满。
 * 没结束的段占到预计结束时间，超时了占到此刻所在的一格，不占更晚的时段。
 * 桶计数与单元合计对不上、单元找不到占用、段的时间自相矛盾，一律抛 {@code RESOURCE_DEPENDENCY_UNAVAILABLE}。
 */
public final class CapacityProjection {
    public static final int MAX_ROWS = 10000;

    private CapacityProjection() {
    }

    /** 查询窗口：起点向下取整到五分钟，终点向上补满整格。 */
    public record Window(LocalDateTime start, LocalDateTime end) {
    }

    public static Window window(Instant from, Instant to, int resources) {
        if (!fits(from, to, resources)) {
            throw new IllegalArgumentException("capacity window too large");
        }
        var start = floor(LocalDateTime.ofInstant(from, ZoneOffset.UTC));
        return new Window(start, start.plusMinutes(slots(from, to) * 5));
    }

    /** 「格数 × 资源数」不超过 {@link #MAX_ROWS}：调用方先问，超了按搜索不完整处理而不是撞上参数错。 */
    public static boolean fits(Instant from, Instant to, int resources) {
        return slots(from, to) * resources <= MAX_ROWS;
    }

    private static long slots(Instant from, Instant to) {
        var start = floor(LocalDateTime.ofInstant(from, ZoneOffset.UTC));
        var end = LocalDateTime.ofInstant(to, ZoneOffset.UTC);
        return ChronoUnit.MINUTES.between(start, end.minusNanos(1)) / 5 + 1;
    }

    public static List<Capacity> project(List<Fact> resources, Window window, List<RsvResourceBucket> bucketRows,
            List<UnitUsageRow> unitRows, List<SegmentUsageRow> segmentRows, String creditedHold, LocalDateTime now) {
        Map<Slot, Bucket> buckets = buckets(bucketRows);
        Map<Slot, Reserved> reserved = reserved(unitRows, buckets, creditedHold);
        var segments = segments(segmentRows).stream().collect(Collectors.groupingBy(Segment::resource));
        List<Capacity> result = new ArrayList<>();
        for (var resource : resources) {
            for (var at = window.start(); at.isBefore(window.end()); at = at.plusMinutes(5)) {
                var next = at.plusMinutes(5);
                var slot = new Slot(resource.resourceNo(), at);
                var booking = reserved.getOrDefault(slot, Reserved.EMPTY);
                Bucket bucket = buckets.get(slot);
                Usage use = Usage.EMPTY;
                for (var segment : segments.getOrDefault(resource.resourceNo(), List.of())) {
                    use = use.plus(segment.usage(at, next, now));
                }
                long used = Math.addExact(booking.total() - booking.credit(), use.total());
                if (bucket != null) {
                    bucket.verify(resource, booking, use);
                    if (RsvResourceBucket.CLOSED.equals(bucket.status())) {
                        used = Math.max(used, resource.capacity());
                    }
                }
                if (resource.openOccupied()) {
                    used = Math.max(used, resource.capacity());
                }
                if (result.size() == MAX_ROWS || used > Integer.MAX_VALUE) {
                    throw unavailable();
                }
                result.add(new Capacity(resource.resourceNo(), at.toInstant(ZoneOffset.UTC),
                        next.toInstant(ZoneOffset.UTC), resource.capacity(), (int) used));
            }
        }
        return List.copyOf(result);
    }

    /** {@code at} 所在那一格里各资源的实际使用（含清洁）；{@code now} 是此刻，没结束的段据此判断占到哪里。 */
    public static Map<String, Long> actualUsed(Collection<SegmentUsageRow> rows, LocalDateTime at,
            LocalDateTime now) {
        var start = floor(at);
        Map<String, Long> result = new HashMap<>();
        for (var segment : segments(rows)) {
            result.merge(segment.resource(), segment.usage(start, start.plusMinutes(5), now).total(), Math::addExact);
        }
        return result;
    }

    /** 此刻各资源正在使用的份数（含没完成的清洁）：按时刻判断，刚结束的段不再占着它那一格。 */
    public static Map<String, Long> inUse(Collection<SegmentUsageRow> rows, LocalDateTime now) {
        Map<String, Long> result = new HashMap<>();
        for (var segment : segments(rows)) {
            if (covers(segment.start(), segment.end(), now) || covers(segment.cleaning(), segment.cleaned(), now)) {
                result.merge(segment.resource(), (long) segment.quantity(), Math::addExact);
            }
        }
        return result;
    }

    private static boolean covers(LocalDateTime begin, LocalDateTime finish, LocalDateTime now) {
        return begin != null && !begin.isAfter(now) && (finish == null || finish.isAfter(now));
    }

    public static LocalDateTime floor(LocalDateTime at) {
        return at.truncatedTo(ChronoUnit.MINUTES).minusMinutes(at.getMinute() % 5);
    }

    public static <T> List<T> bounded(List<T> rows) {
        if (rows.size() > MAX_ROWS) {
            throw unavailable();
        }
        return rows;
    }

    private static Map<Slot, Bucket> buckets(List<RsvResourceBucket> rows) {
        Map<Slot, Bucket> result = new HashMap<>();
        for (var row : bounded(rows)) {
            var bucket = new Bucket(new Slot(row.getResourceNo(), row.getStartAt()), row.getBucketNo(), row.getEndAt(),
                    value(row.getCapacity()), value(row.getHeldQty()), value(row.getConfirmedQty()),
                    value(row.getOccupiedQty()), value(row.getCleaningQty()), row.getStatus());
            if (bucket.number() == null || bucket.slot().start() == null
                    || !bucket.slot().start().equals(floor(bucket.slot().start()))
                    || !bucket.slot().start().plusMinutes(5).equals(bucket.end())
                    || result.put(bucket.slot(), bucket) != null) {
                throw unavailable();
            }
        }
        return result;
    }

    private static Map<Slot, Reserved> reserved(List<UnitUsageRow> rows, Map<Slot, Bucket> buckets,
            String creditedHold) {
        Map<Slot, Reserved> result = new HashMap<>();
        for (var unit : bounded(rows)) {
            var slot = new Slot(unit.resourceNo(), unit.startAt());
            var bucket = buckets.get(slot);
            boolean released = unit.releasedAt() != null;
            boolean consumed = unit.consumedAt() != null;
            if (bucket == null || !Objects.equals(bucket.number(), unit.bucketNo())
                    || !Objects.equals(bucket.end(), unit.endAt()) || unit.bookingStatus() == null || unit.qty() <= 0) {
                throw unavailable();
            }
            if (RsvBookingUnit.RELEASED.equals(unit.status()) || RsvBookingUnit.CONSUMED.equals(unit.status())) {
                if (released != RsvBookingUnit.RELEASED.equals(unit.status()) || consumed != RsvBookingUnit.CONSUMED.equals(unit.status())) {
                    throw unavailable();
                }
                continue;
            }
            if (released || consumed) {
                throw unavailable();
            }
            boolean held = RsvBookingUnit.HELD.equals(unit.status()) && RsvBooking.HELD.equals(unit.bookingStatus());
            boolean confirmed = RsvBookingUnit.CONFIRMED.equals(unit.status())
                    && (RsvBooking.CONFIRMED.equals(unit.bookingStatus()) || RsvBooking.IN_USE.equals(unit.bookingStatus()));
            if (!held && !confirmed) {
                throw unavailable();
            }
            long credit = confirmed && creditedHold != null && creditedHold.equals(unit.holdNo()) ? unit.qty() : 0;
            result.merge(slot, new Reserved(held ? unit.qty() : 0, confirmed ? unit.qty() : 0, credit),
                    Reserved::plus);
        }
        return result;
    }

    private static List<Segment> segments(Collection<SegmentUsageRow> rows) {
        if (rows.size() > MAX_ROWS) {
            throw unavailable();
        }
        List<Segment> result = new ArrayList<>();
        for (var row : rows) {
            String status = row.bookingStatus();
            var start = row.actualStartAt();
            var end = row.actualEndAt();
            var cleaning = row.cleaningFrom();
            var cleaned = row.cleaningCompletedAt();
            if (row.qty() <= 0 || start == null || row.expectedEndAt() == null
                    || (!RsvBooking.IN_USE.equals(status) && !RsvBooking.FINISHED.equals(status))
                    || (end == null && (!RsvBooking.IN_USE.equals(status) || cleaning != null))
                    || (end != null && end.isBefore(start))
                    || (cleaning != null && cleaning.isBefore(end))
                    || (cleaned != null && (cleaning == null || cleaned.isBefore(cleaning)))) {
                throw unavailable();
            }
            result.add(new Segment(row.resourceNo(), row.qty(), start, end, row.expectedEndAt(), cleaning, cleaned));
        }
        return result;
    }

    private static int value(Integer number) {
        return number == null ? 0 : number;
    }

    private static BizException unavailable() {
        return BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
    }

    private record Slot(String resource, LocalDateTime start) {}

    private record Bucket(Slot slot, String number, LocalDateTime end, int capacity, int held, int confirmed,
            int occupied, int cleaning, String status) {
        void verify(Fact fact, Reserved reserved, Usage use) {
            if (capacity != fact.capacity() || reserved.held() != held || reserved.confirmed() != confirmed
                    || occupied < 0 || occupied > use.occupied() || cleaning < 0 || cleaning > use.cleaning()
                    || (!RsvResourceBucket.OPEN.equals(status) && !RsvResourceBucket.CLOSED.equals(status))) {
                throw unavailable();
            }
        }
    }

    private record Reserved(long held, long confirmed, long credit) {
        private static final Reserved EMPTY = new Reserved(0, 0, 0);

        Reserved plus(Reserved other) {
            return new Reserved(Math.addExact(held, other.held), Math.addExact(confirmed, other.confirmed),
                    Math.addExact(credit, other.credit));
        }

        long total() {
            return Math.addExact(held, confirmed);
        }
    }

    private record Usage(long occupied, long cleaning, long total) {
        private static final Usage EMPTY = new Usage(0, 0, 0);

        Usage plus(Usage other) {
            return new Usage(Math.addExact(occupied, other.occupied), Math.addExact(cleaning, other.cleaning),
                    Math.addExact(total, other.total));
        }
    }

    private record Segment(String resource, int quantity, LocalDateTime start, LocalDateTime end,
            LocalDateTime expected, LocalDateTime cleaning, LocalDateTime cleaned) {
        Usage usage(LocalDateTime from, LocalDateTime to, LocalDateTime now) {
            // 一段在一格内进入清洁，只占一份容量，不占两份
            boolean using = end == null
                    ? start.isBefore(to) && (expected.isAfter(from) || !now.isBefore(from))
                    : overlaps(start, end, from, to);
            long actual = using ? quantity : 0;
            long cleaningQuantity = overlaps(cleaning, cleaned, from, to) ? quantity : 0;
            return new Usage(actual, cleaningQuantity, Math.max(actual, cleaningQuantity));
        }

        private static boolean overlaps(LocalDateTime begin, LocalDateTime finish, LocalDateTime from,
                LocalDateTime to) {
            return begin != null && begin.isBefore(to) && (finish == null
                    || (begin.isBefore(finish) && finish.isAfter(from)));
        }
    }
}

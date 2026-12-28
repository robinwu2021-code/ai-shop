package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.booking.BeautyBooking.InUse;
import ai.neargo.shop.beauty.booking.entity.RsvResource;
import ai.neargo.shop.beauty.booking.mapper.BookingMappers;
import ai.neargo.shop.beauty.booking.mapper.HeldSpanRow;
import ai.neargo.shop.beauty.booking.policy.OverrunProjection;
import ai.neargo.shop.beauty.booking.policy.OverrunProjection.Use;
import ai.neargo.shop.common.time.UtcTime;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/** 本店正在做的，与后面约好的对在一起看（TDD-美业全店排程与超时）；怎样算压到在 {@link OverrunProjection}。 */
public final class OverrunReader {
    /** 一次最多延到此刻之后多久；下一位也只往后看这么久。 */
    static final Duration MAX_EXTENSION = Duration.ofHours(4);

    private final AppointmentPersistence db;
    private final BookingMappers.ResourceMapper resources;
    private final BookingMappers.UnitMapper units;
    private final BookingMappers.SegmentMapper segments;

    public OverrunReader(AppointmentPersistence db, BookingMappers.ResourceMapper resources,
            BookingMappers.UnitMapper units, BookingMappers.SegmentMapper segments) {
        this.db = db;
        this.resources = resources;
        this.units = units;
        this.segments = segments;
    }

    /** 拖到此刻，或预计还要做到更晚，已经压到的。 */
    List<HeldSpanRow> overlapped(String entity, String store, Instant now) {
        return overlapped(entity, store, now, use -> use);
    }

    /** {@code mine} 是 {@code appointmentNo} 正在做的一项占着的各段：一直做下去，先压到的那位几点开始。 */
    Optional<Instant> nextBooked(String entity, String store, String appointmentNo, List<InUse> mine, Instant now) {
        var since = mine.stream().collect(Collectors.toMap(InUse::resourceNo, InUse::startAt,
                (one, two) -> one.isBefore(two) ? one : two));
        return overlapped(entity, store, now, use -> use.visit().equals(appointmentNo)
                && since.containsKey(use.resourceNo())
                        ? new Use(use.visit(), use.resourceNo(), use.quantity(), use.from(), now.plus(MAX_EXTENSION))
                        : use).stream()
                .filter(row -> !row.appointmentNo().equals(appointmentNo) && since.containsKey(row.resourceNo())
                        && !UtcTime.instant(row.startAt()).isBefore(since.get(row.resourceNo())))
                // 占用含服务前的准备时间，店里说的是预约的开始
                .map(row -> row.appointmentStartAt().isAfter(row.startAt()) ? row.appointmentStartAt() : row.startAt())
                .min(Comparator.naturalOrder()).map(UtcTime::instant);
    }

    private List<HeldSpanRow> overlapped(String entity, String store, Instant now, UnaryOperator<Use> reach) {
        return db.read(() -> {
            var available = resources.selectAllOfStore(BeautyTenant.NO, entity, store);
            Map<String, Integer> capacities = available.stream()
                    .collect(Collectors.toMap(RsvResource::getResourceNo, RsvResource::getCapacity));
            if (capacities.isEmpty()) return List.<HeldSpanRow>of();
            var running = segments.selectRunning(BeautyTenant.NO, entity, store, capacities.keySet(),
                    UtcTime.of(now)).stream().map(used -> {
                        Instant expected = UtcTime.instant(used.expectedEndAt());
                        return reach.apply(new Use(used.appointmentNo(), used.resourceNo(), used.qty(),
                                UtcTime.instant(used.actualStartAt()), expected.isAfter(now) ? expected : now));
                    }).toList();
            if (running.isEmpty()) return List.<HeldSpanRow>of();
            var busy = running.stream().map(Use::resourceNo).collect(Collectors.toSet());
            var staff = new HashMap<String, String>();
            for (var row : available) {
                // 房间、设备也有容量，允许人员号为空。
                if (busy.contains(row.getResourceNo())) staff.put(row.getResourceNo(), row.getPersonnelNo());
            }
            var held = units.selectHeldForOverrun(BeautyTenant.NO, entity, store, staff,
                    UtcTime.of(running.stream().map(Use::from).min(Comparator.naturalOrder()).orElseThrow()),
                    UtcTime.of(running.stream().map(Use::to).max(Comparator.naturalOrder()).orElseThrow()));
            var hit = new HashSet<>(OverrunProjection.overlapped(running, held.stream().map(OverrunReader::use)
                    .toList(), capacities));
            return held.stream().filter(row -> hit.contains(use(row))).toList();
        });
    }

    private static Use use(HeldSpanRow row) {
        return new Use(row.appointmentNo(), row.resourceNo(), row.qty(), UtcTime.instant(row.startAt()),
                UtcTime.instant(row.endAt()));
    }
}

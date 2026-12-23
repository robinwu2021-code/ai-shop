package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.booking.entity.RsvResource;
import ai.neargo.shop.beauty.booking.entity.RsvScheduleRule;
import ai.neargo.shop.beauty.booking.mapper.BookingMappers;
import ai.neargo.shop.beauty.booking.mapper.HeldSpanRow;
import ai.neargo.shop.beauty.booking.mapper.UsedSpanRow;
import ai.neargo.shop.beauty.booking.policy.ScheduleWindowAssembler;
import ai.neargo.shop.beauty.dto.ScheduleBoardVO;
import ai.neargo.shop.beauty.dto.ScheduleBoardVO.Occupancy;
import ai.neargo.shop.beauty.dto.ScheduleBoardVO.Off;
import ai.neargo.shop.beauty.dto.ScheduleBoardVO.Span;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.service.ScheduleBoardService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 排程不存，由班表、占用单元与使用段现拼；空闲直接问预约引擎的班次与容量，与查可约同一口径。 */
public final class ScheduleBoardServiceImpl implements ScheduleBoardService {
    private static final int DAYS = 31;
    /** 引擎一次最多算一万格；一天 288 格，夏令时多出一小时也够。 */
    private static final int BATCH = 30;
    private static final long SLOT_SECONDS = 300;
    private static final List<String> TYPES = List.of(BeautyBooking.Type.STAFF.name(), BeautyBooking.Type.ROOM.name(),
            BeautyBooking.Type.SEAT.name(), BeautyBooking.Type.DEVICE.name());

    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final BookingMappers.ResourceMapper resources;
    private final BookingMappers.ScheduleRuleMapper rules;
    private final BookingMappers.UnitMapper units;
    private final BookingMappers.SegmentMapper segments;
    private final StorePrices market;
    private final Clock clock;

    public ScheduleBoardServiceImpl(AppointmentPersistence db, AppointmentAccess access,
            BookingMappers.ResourceMapper resources, BookingMappers.ScheduleRuleMapper rules,
            BookingMappers.UnitMapper units, BookingMappers.SegmentMapper segments, StorePrices market, Clock clock) {
        this.db = db;
        this.access = access;
        this.resources = resources;
        this.rules = rules;
        this.units = units;
        this.segments = segments;
        this.market = market;
        this.clock = clock;
    }

    /** 要看的一天与此刻。 */
    private record Day(Instant from, Instant to, Instant now) {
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

    @Override
    public ScheduleBoardVO board(String entity, String store, String actor, LocalDate date) {
        access.merchant(entity, store, actor, false);
        String zoneId = market.timeZone(entity);
        var zone = ZoneId.of(zoneId);
        var now = clock.instant();
        var today = LocalDate.ofInstant(now, zone);
        var wanted = date == null ? today : date;
        if (Math.abs(ChronoUnit.DAYS.between(today, wanted)) > DAYS) throw BizException.of(ErrorCode.BAD_REQUEST);
        var day = new Day(wanted.atStartOfDay(zone).toInstant(), wanted.plusDays(1).atStartOfDay(zone).toInstant(), now);

        var rows = db.read(() -> resources.selectAllOfStore(BeautyTenant.NO, entity, store));
        var offs = db.read(() -> rules.selectExceptions(BeautyTenant.NO, entity, store,
                utc(day.from).toLocalDate().minusDays(2), utc(day.to).toLocalDate().plusDays(2)));
        var scope = new BeautyBooking.Scope(BeautyTenant.NO, entity, store);
        List<ScheduleBoardVO.Resource> result = new ArrayList<>();
        for (int i = 0; i < rows.size(); i += BATCH) {
            result.addAll(batch(scope, rows.subList(i, Math.min(rows.size(), i + BATCH)), offs, day));
        }
        result.sort(Comparator.comparingInt((ScheduleBoardVO.Resource value) -> TYPES.indexOf(value.resourceType()))
                .thenComparing(ScheduleBoardVO.Resource::name).thenComparing(ScheduleBoardVO.Resource::resourceNo));
        return new ScheduleBoardVO(wanted, zoneId, now, List.copyOf(result));
    }

    private List<ScheduleBoardVO.Resource> batch(BeautyBooking.Scope scope, List<RsvResource> rows,
            List<RsvScheduleRule> offs, Day day) {
        var numbers = rows.stream().map(RsvResource::getResourceNo).collect(Collectors.toSet());
        var shifts = db.booking.rosterWindows(scope, numbers, day.from, day.to).stream()
                .collect(Collectors.groupingBy(BeautyBooking.Window::resourceNo));
        var occupancies = occupancies(scope, numbers, day);
        var working = shifts.keySet();
        var active = working.isEmpty() ? Map.<String, BeautyBooking.Fact>of() : db.booking.facts(scope, working,
                day.clipStart(day.now)).stream().collect(Collectors.toMap(BeautyBooking.Fact::resourceNo,
                        Function.identity()));
        var idle = idle(scope, active.keySet(), day);
        return rows.stream().filter(row -> working.contains(row.getResourceNo())
                        || occupancies.containsKey(row.getResourceNo()))
                .map(row -> new ScheduleBoardVO.Resource(row.getResourceNo(), row.getResourceType(), row.getName(),
                        row.getPersonnelNo(), working.contains(row.getResourceNo()), row.getCapacity(),
                        shifts.getOrDefault(row.getResourceNo(), List.of()).stream()
                                .map(shift -> new Span(shift.startAt(), shift.endAt())).toList(),
                        offs(row, offs, day), occupancies.getOrDefault(row.getResourceNo(), List.of()),
                        idle.getOrDefault(row.getResourceNo(), List.of()))).toList();
    }

    private static List<Off> offs(RsvResource row, List<RsvScheduleRule> rules, Day day) {
        return rules.stream()
                .filter(rule -> rule.getResourceNo() == null || rule.getResourceNo().equals(row.getResourceNo()))
                .flatMap(rule -> ScheduleWindowAssembler.blocked(rule, day.from, day.to).stream()
                        .map(span -> new Off(RsvScheduleRule.LEAVE.equals(rule.getRuleType()) ? ScheduleBoardVO.LEAVE
                                : ScheduleBoardVO.CLOSED, span.startAt(), span.endAt())))
                .sorted(Comparator.comparing(Off::startAt)).toList();
    }

    private Map<String, List<Occupancy>> occupancies(BeautyBooking.Scope scope, Set<String> numbers, Day day) {
        Map<String, List<Occupancy>> result = new HashMap<>();
        for (HeldSpanRow held : db.read(() -> units.selectHeldSpans(scope.tenantNo(), scope.entityNo(),
                scope.storeNo(), numbers, utc(day.from), utc(day.to)))) {
            add(result, held.resourceNo(), new Occupancy(held.appointmentNo(), held.workOrderNo(), held.skuNo(),
                    ScheduleBoardVO.BOOKED, instant(held.startAt()), instant(held.endAt()), false), day);
        }
        for (UsedSpanRow used : db.read(() -> segments.selectUsedSpans(scope.tenantNo(), scope.entityNo(),
                scope.storeNo(), numbers, utc(day.from), utc(day.to)))) {
            boolean open = used.actualEndAt() == null;
            var expected = instant(used.expectedEndAt());
            boolean overrun = open && expected.isBefore(day.now);
            var end = !open ? instant(used.actualEndAt()) : overrun ? day.now : expected;
            add(result, used.resourceNo(), new Occupancy(used.appointmentNo(), used.workOrderNo(), used.skuNo(),
                    open ? ScheduleBoardVO.IN_USE : ScheduleBoardVO.DONE, instant(used.actualStartAt()), end, overrun),
                    day);
        }
        result.values().forEach(list -> list.sort(Comparator.comparing(Occupancy::startAt)
                .thenComparing(Occupancy::endAt)));
        return result;
    }

    private static void add(Map<String, List<Occupancy>> result, String resource, Occupancy value, Day day) {
        if (!day.touches(value.startAt(), value.endAt())) return;
        result.computeIfAbsent(resource, key -> new ArrayList<>()).add(new Occupancy(value.appointmentNo(),
                value.workOrderNo(), value.skuNo(), value.state(), day.clipStart(value.startAt()),
                day.clipEnd(value.endAt()), value.overrun()));
    }

    /** 整格落在可约班次里、容量没满的五分钟格，连着的合成一段。 */
    private Map<String, List<Span>> idle(BeautyBooking.Scope scope, Set<String> numbers, Day day) {
        var from = Instant.ofEpochSecond(Math.ceilDiv(day.clipStart(day.now).toEpochMilli(), SLOT_SECONDS * 1000)
                * SLOT_SECONDS);
        if (numbers.isEmpty() || !from.isBefore(day.to)) return Map.of();
        var open = db.booking.windows(scope, numbers, from, day.to).stream()
                .collect(Collectors.groupingBy(BeautyBooking.Window::resourceNo));
        if (open.isEmpty()) return Map.of();
        Map<String, List<Span>> result = new HashMap<>();
        for (var slot : db.booking.capacity(scope, open.keySet(), from, day.to, null)) {
            if (slot.used() >= slot.capacity() || open.get(slot.resourceNo()).stream().noneMatch(window ->
                    !window.startAt().isAfter(slot.from()) && !window.endAt().isBefore(slot.to()))) continue;
            var spans = result.computeIfAbsent(slot.resourceNo(), key -> new ArrayList<>());
            if (!spans.isEmpty() && spans.getLast().endAt().equals(slot.from())) {
                spans.set(spans.size() - 1, new Span(spans.getLast().startAt(), slot.to()));
            } else {
                spans.add(new Span(slot.from(), slot.to()));
            }
        }
        return result;
    }

    private static Instant instant(LocalDateTime utc) {
        return utc.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }
}

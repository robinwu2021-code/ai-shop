package ai.neargo.shop.beauty.booking.policy;

import ai.neargo.shop.beauty.booking.BeautyBooking.Window;
import ai.neargo.shop.beauty.booking.entity.RsvScheduleRule;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;

/**
 * Expands weekly local rules without guessing DST offsets or duplicating shared personnel capacity. Leave and store
 * closures share the same per-day expansion and are taken out of the expanded windows afterwards.
 */
public final class ScheduleWindowAssembler {
    private ScheduleWindowAssembler() {
    }

    /** Validate the complete related-store snapshot before exposing only the requested canonical store. */
    public static List<Window> expand(List<ScheduleRuleFactRow> rows, Instant startAt, Instant endAt) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Window> raw = new ArrayList<>();
        for (var row : rows) {
            ScheduleWindowAssembler.expandRule(row, startAt, endAt, raw);
        }
        raw.sort(Comparator.comparing(Window::resourceNo).thenComparing(Window::startAt)
                .thenComparing(Window::storeNo).thenComparing(Window::assignmentNo,
                        Comparator.nullsFirst(Comparator.naturalOrder())));
        List<Window> merged = new ArrayList<>();
        for (var next : raw) {
            if (merged.isEmpty()) {
                merged.add(next);
                continue;
            }
            var previous = merged.getLast();
            boolean sameResource = previous.resourceNo().equals(next.resourceNo());
            boolean overlap = sameResource && next.startAt().isBefore(previous.endAt());
            boolean sameStore = previous.storeNo().equals(next.storeNo());
            boolean sameAssignment = Objects.equals(previous.assignmentNo(), next.assignmentNo());
            if (overlap && !sameStore) {
                throw new IllegalStateException("cross-store schedule overlap");
            }
            if (overlap && sameStore && !sameAssignment) {
                throw new IllegalStateException("ambiguous schedule employment");
            }
            if (sameResource && sameStore && sameAssignment && !next.startAt().isAfter(previous.endAt())) {
                var provenance = new TreeSet<>(previous.ruleNos());
                provenance.addAll(next.ruleNos());
                merged.set(merged.size() - 1, new Window(previous.resourceNo(), previous.storeNo(),
                        previous.assignmentNo(), previous.startAt(), ScheduleWindowAssembler.max(previous.endAt(),
                                next.endAt()), new ArrayList<>(provenance)));
            } else {
                merged.add(next);
            }
        }
        String canonicalStore = rows.getFirst().requestedStoreNo();
        return merged.stream().filter(window -> window.storeNo().equals(canonicalStore)).toList();
    }

    /** 从本店的可约时段里扣掉请假（只扣那一位）与停约（资源号为空，全扣）；一段可能被切成几段。 */
    public static List<Window> subtract(List<Window> windows, List<RsvScheduleRule> exceptions, Instant startAt,
            Instant endAt) {
        List<Window> open = windows;
        for (var exception : exceptions) {
            for (var blocked : ScheduleWindowAssembler.blocked(exception, startAt, endAt)) {
                List<Window> next = new ArrayList<>();
                for (var window : open) {
                    if (exception.getResourceNo() != null
                            && !exception.getResourceNo().equals(window.resourceNo())
                            || !blocked.startAt().isBefore(window.endAt())
                            || !blocked.endAt().isAfter(window.startAt())) {
                        next.add(window);
                        continue;
                    }
                    if (window.startAt().isBefore(blocked.startAt())) {
                        next.add(ScheduleWindowAssembler.part(window, window.startAt(), blocked.startAt()));
                    }
                    if (blocked.endAt().isBefore(window.endAt())) {
                        next.add(ScheduleWindowAssembler.part(window, blocked.endAt(), window.endAt()));
                    }
                }
                open = next;
            }
        }
        return open;
    }

    /** 请假或停约落在 {@code [startAt, endAt)} 里的各段，按先后；连着的几个全天合成一段。遇到夏令时切换取较宽的一段。 */
    public static List<Span> blocked(RsvScheduleRule exception, Instant startAt, Instant endAt) {
        List<Span> spans = new ArrayList<>();
        for (var day : ScheduleWindowAssembler.occurrences(exception.getTimezone(), exception.getValidFrom(),
                exception.getValidTo(), exception.getStartMinute(), exception.getEndMinute(),
                exception.getEndDayOffset(), startAt, endAt)) {
            Instant from = ScheduleWindowAssembler.max(day.start().earliest(), startAt);
            Instant to = ScheduleWindowAssembler.min(day.end().latest(), endAt);
            if (!spans.isEmpty() && !from.isAfter(spans.getLast().endAt())) {
                spans.set(spans.size() - 1, new Span(spans.getLast().startAt(), to));
            } else {
                spans.add(new Span(from, to));
            }
        }
        return spans;
    }

    private static Window part(Window window, Instant startAt, Instant endAt) {
        return new Window(window.resourceNo(), window.storeNo(), window.assignmentNo(), startAt, endAt,
                window.ruleNos());
    }

    private static void expandRule(ScheduleRuleFactRow row, Instant startAt, Instant endAt, List<Window> output) {
        Instant from = startAt;
        Instant until = endAt;
        if (row.staff()) {
            from = ScheduleWindowAssembler.max(from, row.employmentFrom().toInstant(ZoneOffset.UTC));
            if (row.employmentTo() != null) {
                until = ScheduleWindowAssembler.min(until, row.employmentTo().toInstant(ZoneOffset.UTC));
            }
        }
        if (!until.isAfter(from)) {
            return;
        }
        for (var day : ScheduleWindowAssembler.occurrences(row.timezone(), row.validFrom(), row.validTo(),
                row.startMinute(), row.endMinute(), row.endDayOffset(), from, until)) {
            if ((row.weekdayMask() & (1 << (day.date().getDayOfWeek().getValue() - 1))) == 0) {
                continue;
            }
            if (!day.start().unique() || !day.end().unique()) {
                throw new IllegalStateException("DST endpoint is missing or ambiguous");
            }
            Instant clippedStart = ScheduleWindowAssembler.max(day.start().earliest(), from);
            Instant clippedEnd = ScheduleWindowAssembler.min(day.end().earliest(), until);
            if (!clippedEnd.isAfter(clippedStart)) {
                continue;
            }
            output.add(new Window(row.resourceNo(), row.storeNo(), row.assignmentNo(), clippedStart, clippedEnd,
                    List.of(row.ruleNo())));
            if (output.size() > 10000) {
                throw new IllegalStateException("too many expanded schedule windows");
            }
        }
    }

    /** 一条规则落在 {@code [from, until)} 附近的每一天；起止各给出可能的时刻，要不要唯一由调用方决定。 */
    private static List<Occurrence> occurrences(String timezone, LocalDate validFrom, LocalDate validTo,
            int startMinute, int endMinute, int endDayOffset, Instant from, Instant until) {
        ZoneId zone;
        try {
            zone = ZoneId.of(timezone);
        } catch (DateTimeException ex) {
            throw new IllegalStateException("invalid schedule timezone", ex);
        }
        // UTC candidate dates also cover skipped local dates: shifts are <=24h and offsets are within +/-18h.
        var first = from.atOffset(ZoneOffset.UTC).toLocalDate().minusDays(2);
        var last = until.atOffset(ZoneOffset.UTC).toLocalDate().plusDays(2);
        if (first.isBefore(validFrom)) {
            first = validFrom;
        }
        if (validTo != null && validTo.isBefore(last)) {
            last = validTo;
        }
        List<Occurrence> result = new ArrayList<>();
        for (var day = first; !day.isAfter(last); day = day.plusDays(1)) {
            var start = ScheduleWindowAssembler.endpoint(day.atStartOfDay().plusMinutes(startMinute), zone);
            var end = ScheduleWindowAssembler.endpoint(
                    day.plusDays(endDayOffset).atStartOfDay().plusMinutes(endMinute), zone);
            // Offset ranges only exclude irrelevant occurrences; they never choose a missing/repeated local time.
            if (end.latest().isAfter(from) && start.earliest().isBefore(until)) {
                result.add(new Occurrence(day, start, end));
            }
        }
        return result;
    }

    private static Endpoint endpoint(LocalDateTime local, ZoneId zone) {
        var offsets = zone.getRules().getValidOffsets(local);
        boolean unique = offsets.size() == 1;
        if (offsets.isEmpty()) {
            var transition = zone.getRules().getTransition(local);
            offsets = List.of(transition.getOffsetBefore(), transition.getOffsetAfter());
        }
        Instant earliest = local.toInstant(offsets.getFirst());
        Instant latest = earliest;
        for (var offset : offsets) {
            Instant candidate = local.toInstant(offset);
            earliest = ScheduleWindowAssembler.min(earliest, candidate);
            latest = ScheduleWindowAssembler.max(latest, candidate);
        }
        return new Endpoint(earliest, latest, unique);
    }

    private static Instant min(Instant first, Instant second) {
        return first.isBefore(second) ? first : second;
    }

    private static Instant max(Instant first, Instant second) {
        return first.isAfter(second) ? first : second;
    }

    /** 不可约的一段。 */
    public record Span(Instant startAt, Instant endAt) {
    }

    private record Occurrence(LocalDate date, Endpoint start, Endpoint end) {
    }

    private record Endpoint(Instant earliest, Instant latest, boolean unique) {
    }
}

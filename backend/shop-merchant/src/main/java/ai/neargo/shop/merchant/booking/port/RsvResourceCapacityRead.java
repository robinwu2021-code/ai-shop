package ai.neargo.shop.merchant.booking.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.resource.ResourceCandidatesPort.Capacity;
import ai.neargo.shop.spi.resource.ResourceCandidatesPort.Replacement;
import ai.neargo.shop.spi.resource.ResourceFactsPort.ResourceFact;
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
import java.util.function.Supplier;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Advisory capacity from the canonical reservation records on the trade connection. */
@Component
@ConditionalOnProperty(name = "shop.booking.rsv-canonical.enabled", havingValue = "true")
public final class RsvResourceCapacityRead {
    private static final int MAX_ROWS = 10000;
    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate snapshot;
    private final DataSource source;
    private final String prefix;

    @Autowired
    RsvResourceCapacityRead(@Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) DataSource dataSource,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager transactionManager) {
        this(dataSource, "", readTransaction(transactionManager));
    }

    private RsvResourceCapacityRead(DataSource source, String prefix, TransactionTemplate snapshot) {
        this.jdbc = new NamedParameterJdbcTemplate(source);
        this.source = source;
        this.prefix = prefix;
        this.snapshot = snapshot;
    }

    private static TransactionTemplate readTransaction(PlatformTransactionManager manager) {
        var snapshot = new TransactionTemplate(manager);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return snapshot;
    }

    /** Writes use the same capacity proof after locking the roots, on the connection that will write. */
    public static RsvResourceCapacityRead forLockedWrite(DataSource source, String schema) {
        if (!schema.matches("[A-Za-z0-9_]+")) {
            throw new IllegalArgumentException("Invalid reservation schema");
        }
        return new RsvResourceCapacityRead(source, "`" + schema + "`.", null);
    }

    public List<Capacity> underResourceLocks(String tenant, String entity, List<ResourceFact> resources,
            Instant from, Instant to) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.hasResource(source)) {
            throw new IllegalStateException("reservation capacity must use the resource write connection");
        }
        return capacity(tenant, entity, resources, from, to);
    }

    <T> T snapshot(Supplier<T> action) {
        return snapshot.execute(status -> action.get());
    }

    Map<String, Long> actualUsed(String tenant, String entity, Collection<String> resources, LocalDateTime at) {
        if (resources.isEmpty()) {
            return Map.of();
        }
        var start = floor(at);
        Map<String, Long> result = new HashMap<>();
        for (var segment : segments(params(tenant, entity, resources, start, start.plusMinutes(5)))) {
            var actual = segment.usage(start, start.plusMinutes(5));
            result.merge(segment.resource(), actual.total(), Math::addExact);
        }
        return result;
    }

    List<Capacity> capacity(String tenant, String entity, List<ResourceFact> resources, Instant from, Instant to) {
        return capacity(tenant, entity, resources, from, to, null);
    }

    List<Capacity> capacity(String tenant, String entity, List<ResourceFact> resources, Instant from, Instant to,
            Replacement replacement) {
        var start = floor(LocalDateTime.ofInstant(from, ZoneOffset.UTC));
        var end = LocalDateTime.ofInstant(to, ZoneOffset.UTC);
        long slots = ChronoUnit.MINUTES.between(start, end.minusNanos(1)) / 5 + 1;
        if (slots * resources.size() > MAX_ROWS) {
            throw new IllegalArgumentException("capacity window too large");
        }
        var stop = start.plusMinutes(slots * 5);
        return snapshot == null ? load(tenant, entity, resources, start, stop, replacement)
                : snapshot(() -> load(tenant, entity, resources, start, stop, replacement));
    }

    private List<Capacity> load(String tenant, String entity, List<ResourceFact> resources, LocalDateTime start,
            LocalDateTime end, Replacement replacement) {
        if (resources.isEmpty()) {
            return List.of();
        }
        var params = params(tenant, entity, resources.stream().map(ResourceFact::resourceNo).toList(), start, end);
        Map<Slot, Bucket> buckets = buckets(params);
        String creditedHold = replacement == null ? null : requireCurrent(replacement);
        Map<Slot, Reserved> reserved = reserved(params, buckets, creditedHold);
        var segments = segments(params).stream().collect(Collectors.groupingBy(Segment::resource));
        List<Capacity> result = new ArrayList<>();
        for (var resource : resources) {
            for (var at = start; at.isBefore(end); at = at.plusMinutes(5)) {
                var next = at.plusMinutes(5);
                var slot = new Slot(resource.resourceNo(), at);
                var booking = reserved.getOrDefault(slot, Reserved.EMPTY);
                Bucket bucket = buckets.get(slot);
                Usage use = Usage.EMPTY;
                for (var segment : segments.getOrDefault(resource.resourceNo(), List.of())) {
                    use = use.plus(segment.usage(at, next));
                }
                long used = Math.addExact(booking.total() - booking.credit(), use.total());
                if (bucket != null) {
                    bucket.verify(resource, booking, use);
                    if ("CLOSED".equals(bucket.status())) {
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

    private Map<Slot, Bucket> buckets(Map<String, ?> scope) {
        var rows = jdbc.query("""
                SELECT resource_no, bucket_no, start_at, end_at, capacity, held_qty, confirmed_qty,
                       occupied_qty, cleaning_qty, status
                FROM %1$srsv_resource_bucket WHERE tenant_no=:tenant AND entity_no=:entity
                   AND resource_no IN (:resources) AND deleted=0 AND start_at<:end AND end_at>:start
                LIMIT 10001
                """.formatted(prefix), scope, (rs, n) -> new Bucket(
                new Slot(rs.getString("resource_no"), rs.getObject("start_at", LocalDateTime.class)),
                rs.getString("bucket_no"), rs.getObject("end_at", LocalDateTime.class), rs.getInt("capacity"),
                rs.getInt("held_qty"), rs.getInt("confirmed_qty"), rs.getInt("occupied_qty"),
                rs.getInt("cleaning_qty"), rs.getString("status")));
        Map<Slot, Bucket> result = new HashMap<>();
        for (var bucket : bounded(rows)) {
            if (bucket.number() == null || !bucket.slot().start().equals(floor(bucket.slot().start()))
                    || !bucket.slot().start().plusMinutes(5).equals(bucket.end())
                    || result.put(bucket.slot(), bucket) != null) {
                throw unavailable();
            }
        }
        return result;
    }

    private String requireCurrent(Replacement replacement) {
        var binding = replacement.binding();
        var target = replacement.target();
        var current = jdbc.queryForList("""
                SELECT hold_no FROM %srsv_booking
                WHERE tenant_no=:tenant AND entity_no=:entity AND store_no=:store AND source_type=:type
                  AND source_no=:number AND hold_no=:hold AND version=:version AND is_current=1
                  AND status='CONFIRMED' AND execution_started_at IS NULL AND deleted=0
                """.formatted(prefix), Map.of("tenant", binding.tenantNo(), "entity", binding.entityNo(),
                "store", binding.storeNo(), "type", binding.sourceType(), "number", binding.sourceNo(),
                "hold", target.holdNo(), "version", target.holdVersion()), String.class);
        if (!current.equals(List.of(target.holdNo()))) {
            throw unavailable();
        }
        return current.getFirst();
    }

    private Map<Slot, Reserved> reserved(Map<String, ?> scope, Map<Slot, Bucket> buckets, String creditedHold) {
        var units = jdbc.query("""
                SELECT u.resource_no,u.bucket_no,u.start_at,u.end_at,u.status,u.qty,u.hold_no,
                       u.released_at,u.consumed_at,h.status AS booking_status
                FROM %1$srsv_booking_unit u LEFT JOIN %1$srsv_booking h
                  ON h.tenant_no=u.tenant_no AND h.entity_no=u.entity_no AND h.hold_no=u.hold_no
                  AND h.store_no=u.store_no AND h.deleted=0
                WHERE u.tenant_no=:tenant AND u.entity_no=:entity AND u.resource_no IN (:resources)
                  AND u.deleted=0 AND u.start_at<:end AND u.end_at>:start
                LIMIT 10001
                """.formatted(prefix), scope, (rs, n) -> new Unit(
                new Slot(rs.getString("resource_no"), rs.getObject("start_at", LocalDateTime.class)),
                rs.getString("bucket_no"), rs.getObject("end_at", LocalDateTime.class), rs.getInt("qty"),
                rs.getString("status"), rs.getString("booking_status"), rs.getString("hold_no"),
                rs.getTimestamp("released_at") != null, rs.getTimestamp("consumed_at") != null));
        Map<Slot, Reserved> result = new HashMap<>();
        for (var unit : bounded(units)) {
            var bucket = buckets.get(unit.slot());
            if (bucket == null || !Objects.equals(bucket.number(), unit.bucket())
                    || !Objects.equals(bucket.end(), unit.end()) || unit.booking() == null || unit.quantity() <= 0) {
                throw unavailable();
            }
            if ("RELEASED".equals(unit.status()) || "CONSUMED".equals(unit.status())) {
                if (unit.released() != "RELEASED".equals(unit.status())
                        || unit.consumed() != "CONSUMED".equals(unit.status())) {
                    throw unavailable();
                }
                continue;
            }
            if (unit.released() || unit.consumed()) {
                throw unavailable();
            }
            boolean held = "HELD".equals(unit.status()) && "HELD".equals(unit.booking());
            boolean confirmed = "CONFIRMED".equals(unit.status())
                    && ("CONFIRMED".equals(unit.booking()) || "IN_USE".equals(unit.booking()));
            if (!held && !confirmed) {
                throw unavailable();
            }
            long credit = confirmed && creditedHold != null && creditedHold.equals(unit.hold()) ? unit.quantity() : 0;
            result.merge(unit.slot(), new Reserved(held ? unit.quantity() : 0, confirmed ? unit.quantity() : 0,
                    credit), Reserved::plus);
        }
        return result;
    }

    private List<Segment> segments(Map<String, ?> scope) {
        return bounded(jdbc.query("""
                SELECT s.resource_no,s.qty,s.actual_start_at,s.actual_end_at,s.cleaning_from,
                       s.cleaning_completed_at,h.status
                FROM %1$srsv_booking_segment s LEFT JOIN %1$srsv_booking h
                  ON h.tenant_no=s.tenant_no AND h.entity_no=s.entity_no
                  AND h.hold_no=s.occupation_no AND h.deleted=0
                WHERE s.tenant_no=:tenant AND s.entity_no=:entity AND s.resource_no IN (:resources)
                  AND s.deleted=0 AND
                   ((s.actual_start_at<:end AND (s.actual_end_at IS NULL OR s.actual_end_at>:start))
                    OR (s.cleaning_from<:end AND
                        (s.cleaning_completed_at IS NULL OR s.cleaning_completed_at>:start)))
                LIMIT 10001
                """.formatted(prefix), scope, (rs, n) -> {
                    String status = rs.getString("status");
                    var start = rs.getObject("actual_start_at", LocalDateTime.class);
                    var end = rs.getObject("actual_end_at", LocalDateTime.class);
                    var cleaning = rs.getObject("cleaning_from", LocalDateTime.class);
                    var cleaned = rs.getObject("cleaning_completed_at", LocalDateTime.class);
                    int qty = rs.getInt("qty");
                    if (qty <= 0 || start == null
                            || (!"IN_USE".equals(status) && !"FINISHED".equals(status))
                            || (end == null && (!"IN_USE".equals(status) || cleaning != null))
                            || (end != null && end.isBefore(start))
                            || (cleaning != null && cleaning.isBefore(end))
                            || (cleaned != null && (cleaning == null || cleaned.isBefore(cleaning)))) {
                        throw unavailable();
                    }
                    return new Segment(rs.getString("resource_no"), qty, start, end, cleaning, cleaned);
                }));
    }

    private static Map<String, ?> params(String tenant, String entity, Collection<String> resources,
            LocalDateTime start, LocalDateTime end) {
        return Map.of("tenant", tenant, "entity", entity, "resources", resources, "start", start, "end", end);
    }

    private static LocalDateTime floor(LocalDateTime at) {
        return at.truncatedTo(ChronoUnit.MINUTES).minusMinutes(at.getMinute() % 5);
    }

    private static <T> List<T> bounded(List<T> rows) {
        if (rows.size() > MAX_ROWS) {
            throw unavailable();
        }
        return rows;
    }

    private static BizException unavailable() {
        return BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
    }

    private record Slot(String resource, LocalDateTime start) {}

    private record Unit(Slot slot, String bucket, LocalDateTime end, int quantity, String status,
            String booking, String hold, boolean released, boolean consumed) {}

    private record Bucket(Slot slot, String number, LocalDateTime end, int capacity, int held, int confirmed,
            int occupied, int cleaning, String status) {
        void verify(ResourceFact fact, Reserved reserved, Usage use) {
            if (capacity != fact.capacity() || reserved.held() != held || reserved.confirmed() != confirmed
                    || occupied < 0 || occupied > use.occupied() || cleaning < 0 || cleaning > use.cleaning()
                    || (!"OPEN".equals(status) && !"CLOSED".equals(status))) {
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
            LocalDateTime cleaning, LocalDateTime cleaned) {
        Usage usage(LocalDateTime from, LocalDateTime to) {
            // A segment entering cleaning inside a bucket blocks one share of capacity, never two.
            long actual = overlaps(start, end, from, to) ? quantity : 0;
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

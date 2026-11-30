package ai.neargo.shop.merchant.booking.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Hold;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Receipt;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort.Binding;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort.Decision;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Releases a current reservation proven by the exact original hold receipt and source permit. */
@Component
@ConditionalOnProperty(name = "shop.booking.rsv-canonical.enabled", havingValue = "true")
public final class RsvHoldRelease {
    private final NamedParameterJdbcTemplate jdbc;
    private final RsvCommandCompletion completion;
    private final RsvHoldLookup holds;
    private final ObjectMapper json;
    private final Clock clock;
    private final String schema;

    @Autowired
    public RsvHoldRelease(@Qualifier("dataSource") DataSource source, RsvCommandCompletion completion,
            RsvHoldLookup holds, ObjectMapper json, ObjectProvider<Clock> clocks,
            @Value("${shop.booking.rsv-read.trade-schema}") String schema) {
        this(source, completion, holds, json, clocks.getIfAvailable(Clock::systemUTC), schema);
    }

    RsvHoldRelease(DataSource source, RsvCommandCompletion completion, RsvHoldLookup holds,
            ObjectMapper json, Clock clock, String schema) {
        if (!schema.matches("[A-Za-z0-9_]+")) {
            throw new IllegalArgumentException("Invalid reservation schema");
        }
        this.jdbc = new NamedParameterJdbcTemplate(source);
        this.completion = completion;
        this.holds = holds;
        this.json = json;
        this.clock = clock;
        this.schema = "`" + schema + "`.";
    }

    /** The resource service supplies a permit obtained from the registered source authority. */
    public Receipt execute(Receipt accepted, Receipt prior, Decision permission) {
        var binding = accepted.binding();
        if (!"RELEASE".equals(binding.action()) || accepted.target() == null) {
            throw new IllegalArgumentException("bound release command and target required");
        }
        return completion.completeAuthorized(accepted, permission, clock, () -> {
            var hold = release(accepted, prior, Set.of(), null);
            String result = json.writeValueAsString(Map.of("holdNo", hold.holdNo(), "status", "RELEASED",
                    "holdVersion", Math.incrementExact(hold.version()), "leaseRevision", hold.leaseRevision(),
                    "ownerRevision", Math.incrementExact(hold.ownerVersion())));
            return new Receipt(binding, accepted.ownerNo(), "SUCCEEDED", Math.incrementExact(accepted.revision()),
                    accepted.expectedOwnerVersion(), accepted.target(), accepted.frozenPayload(), result, null);
        });
    }

    /** Runs inside the caller's completion transaction, with one deterministic order for all resource locks. */
    Hold release(Receipt accepted, Receipt prior, Set<String> additionalResources, String successor) {
        var binding = accepted.binding();
        var target = accepted.target();
        if (prior == null || !sameSource(binding, prior.binding())
                || (successor == null && !binding.planHash().equals(prior.binding().planHash()))
                || !accepted.ownerNo().equals(prior.ownerNo())
                || binding.sourceRevision() < prior.binding().sourceRevision()) {
            throw unavailable();
        }
        var hold = holds.find(prior, target.holdNo());
        if ((successor == null ? !List.of("HELD", "CONFIRMED").contains(hold.status())
                : !"CONFIRMED".equals(hold.status())) || hold.version() != target.holdVersion()
                || hold.leaseRevision() != target.leaseRevision()
                || hold.ownerVersion() != accepted.expectedOwnerVersion()) {
            throw unavailable();
        }
        var now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        var version = Math.incrementExact(hold.version());
        var params = new HashMap<String, Object>(Map.of(
                "tenant", binding.tenantNo(), "entity", binding.entityNo(), "store", binding.storeNo(),
                "sourceType", binding.sourceType(), "sourceNo", binding.sourceNo(), "hold", hold.holdNo(),
                "status", hold.status(), "version", hold.version(), "nextVersion", version, "at", now));
        lockHold(params);
        var units = units(params);
        var originalResources = units.stream().map(Unit::resource).collect(Collectors.toSet());
        var resources = new TreeSet<>(originalResources);
        resources.addAll(additionalResources);
        for (String resource : resources) {
            params.put("resource", resource);
            var roots = jdbc.queryForList(("""
                    SELECT resource_no FROM %srsv_resource
                    WHERE tenant_no=:tenant AND entity_no=:entity AND resource_no=:resource AND deleted=0
                       AND (resource_type='STAFF' OR store_no=:store)
                    FOR UPDATE
                    """).formatted(schema), params, String.class);
            if (originalResources.contains(resource) && !roots.equals(List.of(resource))) {
                throw unavailable();
            }
        }
        var buckets = new TreeMap<BucketKey, Long>(Comparator.comparing(BucketKey::resource)
                .thenComparing(BucketKey::number));
        for (var unit : units) {
            buckets.merge(new BucketKey(unit.resource(), unit.bucket()), (long) unit.quantity(), Math::addExact);
        }
        for (var bucket : buckets.entrySet()) {
            params.put("resource", bucket.getKey().resource());
            params.put("bucket", bucket.getKey().number());
            params.put("quantity", bucket.getValue());
            releaseBucket(params, "HELD".equals(hold.status()));
        }
        int released = jdbc.update(("""
                UPDATE %srsv_booking_unit SET status='RELEASED', released_at=:at, version=version+1
                WHERE tenant_no=:tenant AND entity_no=:entity AND store_no=:store AND hold_no=:hold
                    AND status=:status AND released_at IS NULL AND consumed_at IS NULL AND deleted=0
                """).formatted(schema), params);
        if (released != units.size()) {
            throw unavailable();
        }
        params.put("reason", successor == null ? "RELEASED" : "RESCHEDULED");
        params.put("successor", successor);
        if (jdbc.update(("""
                UPDATE %srsv_booking SET status='RELEASED',is_current=0,version=:nextVersion,
                    termination_reason=:reason,terminated_at=:at,replaced_by_hold_no=:successor
                WHERE tenant_no=:tenant AND entity_no=:entity AND store_no=:store AND source_type=:sourceType
                    AND source_no=:sourceNo AND hold_no=:hold AND status=:status
                    AND is_current=1 AND execution_started_at IS NULL AND version=:version AND deleted=0
                """).formatted(schema), params) != 1) {
            throw unavailable();
        }
        return hold;
    }

    private void lockHold(Map<String, Object> params) {
        var rows = jdbc.queryForList(("""
                SELECT hold_no FROM %srsv_booking WHERE tenant_no=:tenant AND entity_no=:entity AND store_no=:store
                   AND source_type=:sourceType AND source_no=:sourceNo AND hold_no=:hold
                   AND status=:status AND is_current=1 AND version=:version
                   AND execution_started_at IS NULL AND deleted=0
                FOR UPDATE
                """).formatted(schema), params, String.class);
        if (rows.size() != 1) {
            throw unavailable();
        }
    }

    private List<Unit> units(Map<String, Object> params) {
        var rows = jdbc.query(("""
                SELECT resource_no,bucket_no,qty,status,released_at,consumed_at FROM %srsv_booking_unit
                WHERE tenant_no=:tenant AND entity_no=:entity AND store_no=:store AND hold_no=:hold AND deleted=0
                LIMIT 10001
                """).formatted(schema), params, (rs, n) -> {
                    if (!params.get("status").equals(rs.getString("status")) || rs.getTimestamp("released_at") != null
                            || rs.getTimestamp("consumed_at") != null || rs.getInt("qty") <= 0
                            || rs.getString("resource_no") == null || rs.getString("bucket_no") == null) {
                        throw unavailable();
                    }
                    return new Unit(rs.getString("resource_no"), rs.getString("bucket_no"), rs.getInt("qty"));
                });
        if (rows.isEmpty() || rows.size() > 10000) {
            throw unavailable();
        }
        return rows;
    }

    private void releaseBucket(Map<String, Object> params, boolean held) {
        String counter = held ? "held_qty" : "confirmed_qty";
        int changed = jdbc.update(("""
                UPDATE %1$srsv_resource_bucket b SET %2$s=%2$s-:quantity,version=version+1
                WHERE b.tenant_no=:tenant AND b.entity_no=:entity AND b.resource_no=:resource AND b.bucket_no=:bucket
                  AND b.deleted=0 AND b.%2$s>=:quantity
                  AND b.%2$s=(SELECT COALESCE(SUM(u.qty),0) FROM %1$srsv_booking_unit u
                     JOIN %1$srsv_booking h ON h.tenant_no=u.tenant_no AND h.entity_no=u.entity_no
                       AND h.store_no=u.store_no AND h.hold_no=u.hold_no AND h.deleted=0
                     WHERE u.tenant_no=b.tenant_no AND u.entity_no=b.entity_no AND u.resource_no=b.resource_no
                       AND u.bucket_no=b.bucket_no AND u.deleted=0 AND u.status=:status AND h.status=:status
                       AND u.released_at IS NULL AND u.consumed_at IS NULL AND u.qty>0)
                """).formatted(schema, counter), params);
        if (changed != 1) {
            throw unavailable();
        }
    }

    private static boolean sameSource(Binding first, Binding second) {
        return first.tenantNo().equals(second.tenantNo()) && first.entityNo().equals(second.entityNo())
                && first.storeNo().equals(second.storeNo()) && first.sourceType().equals(second.sourceType())
                && first.sourceNo().equals(second.sourceNo());
    }

    private static BizException unavailable() {
        return BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
    }

    private record Unit(String resource, String bucket, int quantity) {}

    private record BucketKey(String resource, String number) {}
}

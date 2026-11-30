package ai.neargo.shop.merchant.booking.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.booking.policy.ResourceDemandNormalizer;
import ai.neargo.shop.merchant.booking.policy.ResourceDemandNormalizer.Plan;
import ai.neargo.shop.merchant.booking.policy.ResourceDemandNormalizer.Unit;
import ai.neargo.shop.merchant.booking.policy.ResourcePlanCodec;
import ai.neargo.shop.merchant.booking.port.RsvResourceCapacityRead;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Hold;
import ai.neargo.shop.spi.resource.ResourceBookingPort.Receipt;
import ai.neargo.shop.spi.resource.ResourceFactsPort.ResourceFact;
import ai.neargo.shop.spi.resource.ResourceFactsPort.Type;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort.Decision;
import ai.neargo.shop.spi.schedule.ScheduleWindowsPort;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Resource-owner reservation and confirmation under canonical roots and a committed source permit. */
@Component
@ConditionalOnProperty(name = "shop.booking.rsv-canonical.enabled", havingValue = "true")
public final class RsvCreateOrConfirm {
    private final NamedParameterJdbcTemplate jdbc;
    private final RsvResourceCapacityRead capacity;
    private final RsvCommandCompletion completion;
    private final RsvHoldLookup lookup;
    private final RsvHoldRelease releases;
    private final ScheduleWindowsPort schedules;
    private final ObjectMapper json;
    private final Clock clock;
    private final String schema;

    @Autowired
    public RsvCreateOrConfirm(@Qualifier("dataSource") DataSource source, RsvCommandCompletion completion,
            RsvHoldLookup lookup, RsvHoldRelease releases, ScheduleWindowsPort schedules, ObjectMapper json,
            ObjectProvider<Clock> clocks,
            @Value("${shop.booking.rsv-read.trade-schema}") String schema) {
        this(source, completion, lookup, releases, schedules, json, clocks.getIfAvailable(Clock::systemUTC), schema);
    }

    RsvCreateOrConfirm(DataSource source, RsvCommandCompletion completion, RsvHoldLookup lookup,
            RsvHoldRelease releases, ScheduleWindowsPort schedules, ObjectMapper json, Clock clock, String schema) {
        this.capacity = RsvResourceCapacityRead.forLockedWrite(source, schema);
        this.schema = "`" + schema + "`.";
        this.jdbc = new NamedParameterJdbcTemplate(source);
        this.completion = completion;
        this.lookup = lookup;
        this.releases = releases;
        this.schedules = schedules;
        this.json = json;
        this.clock = clock;
    }

    public Receipt execute(Receipt accepted, Receipt previous, Decision permit) {
        String action = accepted.binding().action();
        if ("RESERVE".equals(action) ? accepted.target() != null || accepted.expectedOwnerVersion() != 0
                : !List.of("CONFIRM", "REPLACE").contains(action) || accepted.target() == null) {
            throw new IllegalArgumentException("bound reservation, confirmation or replacement required");
        }
        return completion.completeAuthorized(accepted, permit, clock, () -> {
            try {
                return mutate(accepted, previous);
            } catch (Rejected rejected) {
                return outcome(accepted, "REJECTED", Map.of("code", rejected.code), rejected.code);
            }
        });
    }

    private Receipt mutate(Receipt accepted, Receipt previous) {
        var binding = accepted.binding();
        var params = new HashMap<String, Object>(Map.of("tenant", binding.tenantNo(), "entity", binding.entityNo(),
                "store", binding.storeNo(), "sourceType", binding.sourceType(), "sourceNo", binding.sourceNo()));
        boolean replacing = "REPLACE".equals(binding.action());
        boolean newHold = replacing || "RESERVE".equals(binding.action());
        var frozen = ResourcePlanCodec.decode(accepted.frozenPayload());
        Instant now = clock.instant();
        if (newHold && frozen.demands().stream().flatMap(d -> d.intervals().stream())
                .anyMatch(interval -> interval.startAt().isBefore(now))) {
            throw new Rejected("PLAN_START_IN_PAST");
        }
        String number = "BH" + binding.commandHash().substring(0, 30);
        Set<String> resources = frozen.demands().stream().map(ResourceDemandNormalizer.Demand::resourceNo)
                .collect(Collectors.toSet());
        Hold held = newHold ? null : lockOriginal(accepted, previous, params, now);
        // Release first so shared buckets in the new arrangement see the exact available capacity.
        // The completion savepoint restores the old allocation if admission rejects the new one.
        String predecessor = replacing ? releases.release(accepted, previous, resources, number).holdNo() : null;
        var facts = lockResources(params, resources);
        var plan = ResourceDemandNormalizer.normalize(frozen.demands(), List.copyOf(facts.values()));
        var start = plan.buckets().stream().map(ResourceDemandNormalizer.BucketDemand::startAt)
                .min(Instant::compareTo).orElseThrow();
        var end = plan.buckets().stream().map(ResourceDemandNormalizer.BucketDemand::endAt)
                .max(Instant::compareTo).orElseThrow();
        qualify(params, frozen, plan, facts, start, end);
        var capacityBySlot = capacity.underResourceLocks(binding.tenantNo(), binding.entityNo(),
                List.copyOf(facts.values()), start, end).stream().collect(Collectors.toMap(
                        slot -> new Slot(slot.resourceNo(), slot.from()), slot -> slot));
        for (var demand : plan.buckets()) {
            var proof = capacityBySlot.get(new Slot(demand.resourceNo(), demand.startAt()));
            if (proof == null || !proof.to().equals(demand.endAt())) {
                throw unavailable();
            }
            if ((long) proof.used() + (newHold ? demand.quantity() : 0) > proof.capacity()) {
                throw new Rejected("CAPACITY_UNAVAILABLE");
            }
            if (!newHold && proof.used() == proof.capacity()
                    && !isOpen(params, demand.resourceNo(), utc(demand.startAt()))) {
                throw new Rejected("CAPACITY_UNAVAILABLE");
            }
        }
        String holdNo;
        long version;
        long leaseRevision;
        String status;
        if (newHold) {
            holdNo = number;
            version = 1;
            leaseRevision = 1;
            status = replacing ? "CONFIRMED" : "HELD";
            insertHold(params, facts, plan, now, holdNo, status, predecessor);
        } else {
            holdNo = held.holdNo();
            version = Math.incrementExact(held.version());
            leaseRevision = held.leaseRevision();
            confirm(params, plan, version);
            status = "CONFIRMED";
        }
        return outcome(accepted, "SUCCEEDED", Map.of("holdNo", holdNo, "status", status,
                "holdVersion", version, "leaseRevision", leaseRevision,
                "ownerRevision", Math.incrementExact(accepted.expectedOwnerVersion())), null);
    }

    private Map<String, ResourceFact> lockResources(Map<String, Object> params, Set<String> resources) {
        Map<String, ResourceFact> rows = new TreeMap<>();
        for (String resource : resources.stream().sorted().toList()) {
            params.put("resource", resource);
            var matches = jdbc.query(sql("""
                    SELECT resource_no,resource_type,store_no,personnel_no,name,capacity FROM %1$srsv_resource
                    WHERE tenant_no=:tenant AND entity_no=:entity AND resource_no=:resource AND deleted=0
                      AND status='ACTIVE' AND open_occupation_no IS NULL
                      AND (resource_type='STAFF' OR store_no=:store)
                    FOR UPDATE
                    """), params, (rs, n) -> new ResourceFact(rs.getString("resource_no"),
                    Type.valueOf(rs.getString("resource_type")), rs.getString("store_no"),
                    rs.getString("personnel_no"), rs.getString("name"), rs.getInt("capacity"), false));
            if (matches.size() != 1 || !resource.equals(matches.getFirst().resourceNo())) {
                throw new Rejected("RESOURCE_UNAVAILABLE");
            }
            rows.put(resource, matches.getFirst());
        }
        return rows;
    }

    private void qualify(Map<String, Object> params, ResourcePlanCodec.FrozenPlan frozen, Plan plan,
            Map<String, ResourceFact> facts, Instant start, Instant end) {
        var windows = schedules.getBatch(new ScheduleWindowsPort.Query((String) params.get("tenant"),
                (String) params.get("entity"), (String) params.get("store"), facts.keySet(), start, end));
        var requirements = frozen.qualifications().stream().collect(Collectors.groupingBy(
                fact -> new Group(fact.resourceNo(), fact.sourceLineRef())));
        for (var unit : plan.units()) {
            var fact = facts.get(unit.resourceNo());
            if (windows.stream().noneMatch(window -> unit.resourceNo().equals(window.resourceNo())
                    && params.get("store").equals(window.storeNo())
                    && (fact.resourceType() != Type.STAFF || window.assignmentNo() != null)
                    && !window.startAt().isAfter(unit.startAt()) && !window.endAt().isBefore(unit.endAt()))) {
                throw new Rejected("RESOURCE_UNAVAILABLE");
            }
            var qualifiers = requirements.getOrDefault(new Group(unit.resourceNo(), unit.sourceLineRef()), List.of());
            if (fact.resourceType() != Type.STAFF ? !qualifiers.isEmpty()
                    : qualifiers.isEmpty() || fact.personnelNo() == null) {
                throw unavailable();
            }
            for (var qualifier : qualifiers) {
                if (!qualifier.required()) {
                    continue;
                }
                params.put("personnel", fact.personnelNo());
                params.put("goods", qualifier.goodsNo());
                params.put("sku", qualifier.skuNo());
                params.put("from", utc(unit.startAt()));
                params.put("until", utc(unit.endAt()));
                Integer found = jdbc.queryForObject(sql("""
                        SELECT COUNT(*) FROM %1$srsv_personnel_skill
                        WHERE tenant_no=:tenant AND entity_no=:entity AND personnel_no=:personnel
                          AND status='VERIFIED' AND deleted=0 AND (store_no IS NULL OR store_no=:store)
                          AND goods_no=:goods AND (sku_no IS NULL OR sku_no=:sku)
                          AND valid_from<=:from AND (valid_to IS NULL OR valid_to>=:until)
                        """), params, Integer.class);
                if (found == null || found == 0) {
                    throw new Rejected("RESOURCE_UNAVAILABLE");
                }
            }
        }
    }

    private Hold lockOriginal(Receipt accepted, Receipt previous, Map<String, Object> params, Instant now) {
        var a = accepted.binding();
        if (previous == null || !"RESERVE".equals(previous.binding().action()) || !a.planHash().equals(
                previous.binding().planHash()) || !a.tenantNo().equals(previous.binding().tenantNo())
                || !a.entityNo().equals(previous.binding().entityNo()) || !a.storeNo().equals(previous.binding().storeNo())
                || !a.sourceType().equals(previous.binding().sourceType()) || !a.sourceNo().equals(previous.binding().sourceNo())
                || a.sourceRevision() < previous.binding().sourceRevision() || !accepted.ownerNo().equals(previous.ownerNo())) {
            throw unavailable();
        }
        var target = accepted.target();
        var held = lookup.find(previous, target.holdNo());
        if (!"HELD".equals(held.status()) || target.holdVersion() != held.version()
                || target.leaseRevision() != held.leaseRevision() || held.ownerVersion() != accepted.expectedOwnerVersion()) {
            throw unavailable();
        }
        params.put("hold", held.holdNo());
        params.put("version", held.version());
        var expiries = jdbc.query(sql("""
                SELECT expires_at FROM %1$srsv_booking
                WHERE tenant_no=:tenant AND entity_no=:entity AND store_no=:store AND hold_no=:hold
                  AND source_type=:sourceType AND source_no=:sourceNo AND is_current=1 AND status='HELD'
                  AND version=:version AND deleted=0 AND execution_started_at IS NULL
                FOR UPDATE
                """), params, (rs, n) -> rs.getObject("expires_at", LocalDateTime.class));
        if (expiries.size() != 1 || expiries.getFirst() == null) {
            throw unavailable();
        }
        if (!expiries.getFirst().isAfter(utc(now))) {
            throw new Rejected("HOLD_NOT_LIVE");
        }
        return held;
    }

    private void insertHold(Map<String, Object> params, Map<String, ResourceFact> facts,
            Plan plan, Instant now, String hold, String status, String predecessor) {
        params.put("hold", hold);
        params.put("status", status);
        params.put("predecessor", predecessor);
        params.put("expires", predecessor == null ? utc(now.plusSeconds(900)) : null);
        try {
            one(jdbc.update(sql("""
                    INSERT INTO %1$srsv_booking (tenant_no,entity_no,store_no,source_type,source_no,hold_no,
                        is_current,status,version,expires_at,expiration_policy,replaces_hold_no,deleted)
                    VALUES (:tenant,:entity,:store,:sourceType,:sourceNo,:hold,1,:status,1,:expires,
                        'SOURCE_COORDINATED',:predecessor,0)
                    """), params));
        } catch (DuplicateKeyException duplicate) {
            var current = jdbc.queryForList(sql("""
                    SELECT hold_no FROM %1$srsv_booking WHERE tenant_no=:tenant AND entity_no=:entity AND store_no=:store
                      AND source_type=:sourceType AND source_no=:sourceNo AND is_current=1 AND deleted=0
                    """), params, String.class);
            if (current.size() == 1 && !hold.equals(current.getFirst())) {
                throw new Rejected("CURRENT_HOLD_EXISTS");
            }
            throw duplicate;
        }
        Map<Slot, String> bucketNos = new HashMap<>();
        for (var demand : plan.buckets()) {
            var slot = new Slot(demand.resourceNo(), demand.startAt());
            params.put("resource", slot.resource());
            params.put("from", utc(slot.start()));
            params.put("until", utc(demand.endAt()));
            params.put("roomStore", facts.get(slot.resource()).storeNo());
            params.put("capacity", facts.get(slot.resource()).capacity());
            var existing = bucketNos(params);
            if (existing.isEmpty()) {
                String bucket = BizKey.next("RBB");
                params.put("bucket", bucket);
                one(jdbc.update(sql("""
                        INSERT INTO %1$srsv_resource_bucket (
                            tenant_no,entity_no,store_no,resource_no,bucket_no,start_at,end_at,capacity,status,unit)
                        VALUES (:tenant,:entity,:roomStore,:resource,:bucket,:from,:until,:capacity,'OPEN','SLOT')
                        """), params));
            } else {
                one(existing.size());
                params.put("bucket", existing.getFirst());
            }
            bucketNos.put(slot, (String) params.get("bucket"));
            params.put("quantity", demand.quantity());
            String counter = "HELD".equals(status) ? "held_qty" : "confirmed_qty";
            one(jdbc.update("""
                    UPDATE %1$srsv_resource_bucket SET %2$s=%2$s+:quantity,version=version+1
                    WHERE tenant_no=:tenant AND entity_no=:entity AND resource_no=:resource AND bucket_no=:bucket
                      AND status='OPEN' AND deleted=0
                    """.formatted(schema, counter), params));
        }
        for (var unit : plan.units()) {
            params.put("resource", unit.resourceNo());
            params.put("bucket", bucketNos.get(new Slot(unit.resourceNo(), unit.startAt())));
            params.put("unit", BizKey.next("RBU"));
            params.put("from", utc(unit.startAt()));
            params.put("until", utc(unit.endAt()));
            params.put("quantity", unit.quantity());
            params.put("group", unit.sourceLineRef());
            one(jdbc.update(sql("""
                    INSERT INTO %1$srsv_booking_unit (tenant_no,entity_no,store_no,resource_no,bucket_no,hold_no,
                         unit_no,start_at,end_at,qty,status,source_line_ref)
                    VALUES (:tenant,:entity,:store,:resource,:bucket,:hold,:unit,:from,:until,:quantity,:status,:group)
                    """), params));
        }
    }

    private void confirm(Map<String, Object> params, Plan plan, long version) {
        var original = jdbc.query(sql("""
                SELECT resource_no,source_line_ref,start_at,end_at,qty FROM %1$srsv_booking_unit
                WHERE tenant_no=:tenant AND entity_no=:entity AND store_no=:store AND hold_no=:hold
                   AND status='HELD' AND released_at IS NULL AND consumed_at IS NULL AND deleted=0
                LIMIT 10001
                """), params, (rs, n) -> new Unit(rs.getString("resource_no"), rs.getString("source_line_ref"),
                rs.getObject("start_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                rs.getObject("end_at", LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getInt("qty")));
        if (original.size() != plan.units().size() || !new HashSet<>(original).equals(new HashSet<>(plan.units()))) {
            throw unavailable();
        }
        for (var demand : plan.buckets()) {
            params.put("resource", demand.resourceNo());
            params.put("from", utc(demand.startAt()));
            var existing = bucketNos(params);
            one(existing.size());
            params.put("bucket", existing.getFirst());
            params.put("quantity", demand.quantity());
            one(jdbc.update(sql("""
                    UPDATE %1$srsv_resource_bucket SET held_qty=held_qty-:quantity,
                        confirmed_qty=confirmed_qty+:quantity,version=version+1
                    WHERE tenant_no=:tenant AND entity_no=:entity AND resource_no=:resource AND bucket_no=:bucket
                      AND held_qty>=:quantity AND status='OPEN' AND deleted=0
                    """), params));
        }
        int updated = jdbc.update(sql("""
                UPDATE %1$srsv_booking_unit SET status='CONFIRMED',version=version+1
                WHERE tenant_no=:tenant AND entity_no=:entity AND store_no=:store AND hold_no=:hold
                   AND status='HELD' AND released_at IS NULL AND consumed_at IS NULL AND deleted=0
                """), params);
        if (updated != plan.units().size()) {
            throw unavailable();
        }
        params.put("nextVersion", version);
        one(jdbc.update(sql("""
                UPDATE %1$srsv_booking SET status='CONFIRMED',version=:nextVersion
                WHERE tenant_no=:tenant AND entity_no=:entity AND store_no=:store AND hold_no=:hold
                   AND source_type=:sourceType AND source_no=:sourceNo AND is_current=1 AND status='HELD'
                   AND version=:version AND deleted=0
                """), params));
    }

    private List<String> bucketNos(Map<String, Object> params) {
        return jdbc.queryForList(sql("""
                SELECT bucket_no FROM %1$srsv_resource_bucket WHERE tenant_no=:tenant AND entity_no=:entity
                    AND resource_no=:resource AND start_at=:from AND deleted=0
                """), params, String.class);
    }

    private boolean isOpen(Map<String, Object> params, String resource, LocalDateTime start) {
        params.put("resource", resource);
        params.put("from", start);
        return jdbc.queryForList(sql("""
                SELECT status FROM %1$srsv_resource_bucket WHERE tenant_no=:tenant AND entity_no=:entity
                    AND resource_no=:resource AND start_at=:from AND deleted=0
                """), params, String.class).equals(List.of("OPEN"));
    }

    private Receipt outcome(Receipt original, String status, Map<String, ?> result, String rejection) {
        return new Receipt(original.binding(), original.ownerNo(), status, Math.incrementExact(original.revision()),
                original.expectedOwnerVersion(), original.target(), original.frozenPayload(),
                json.writeValueAsString(result), rejection);
    }

    private String sql(String template) {
        return template.formatted(schema);
    }

    private static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    private static void one(int changed) {
        if (changed != 1) {
            throw unavailable();
        }
    }

    private static BizException unavailable() {
        return BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
    }

    private record Slot(String resource, Instant start) {}

    private record Group(String resource, String reference) {}

    private static final class Rejected extends RuntimeException {
        private final String code;

        private Rejected(String code) {
            this.code = code;
        }
    }
}

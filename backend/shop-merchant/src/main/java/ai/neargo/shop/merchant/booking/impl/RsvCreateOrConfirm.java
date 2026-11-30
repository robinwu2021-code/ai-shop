package ai.neargo.shop.merchant.booking.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.merchant.booking.policy.ResourceDemandNormalizer;
import ai.neargo.shop.merchant.booking.policy.ResourceDemandNormalizer.Plan;
import ai.neargo.shop.merchant.booking.policy.ResourceDemandNormalizer.Unit;
import ai.neargo.shop.merchant.booking.policy.ResourcePlanCodec;
import ai.neargo.shop.merchant.booking.port.RsvResourceCapacityRead;
import ai.neargo.shop.spi.resource.ResourceBookingPort;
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
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.ArrayList;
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

/** Canonical reservation and actual occupation under a committed source permit. */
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
                : !List.of("CONFIRM", "REPLACE", ResourceBookingPort.START_ACTUAL, ResourceBookingPort.END_ACTUAL)
                        .contains(action) || accepted.target() == null) {
            throw new IllegalArgumentException("bound canonical reservation or occupation required");
        }
        return completion.completeAuthorized(accepted, permit, clock, () -> {
            try {
                return switch (action) {
                    case ResourceBookingPort.START_ACTUAL -> actual(accepted, previous, true);
                    case ResourceBookingPort.END_ACTUAL -> actual(accepted, previous, false);
                    default -> mutate(accepted, previous);
                };
            } catch (Rejected rejected) {
                return outcome(accepted, "REJECTED", Map.of("code", rejected.code), rejected.code);
            }
        });
    }

    private Receipt actual(Receipt accepted, Receipt previous, boolean starting) {
        var binding = accepted.binding();
        var target = accepted.target();
        String priorState = starting ? "CONFIRMED" : "IN_USE";
        String nextState = starting ? "IN_USE" : "FINISHED";
        if (previous == null || !accepted.ownerNo().equals(previous.ownerNo())
                || !accepted.frozenPayload().equals(previous.frozenPayload())) {
            throw unavailable();
        }
        var original = previous.binding();
        if (!binding.tenantNo().equals(original.tenantNo()) || !binding.entityNo().equals(original.entityNo())
                || !binding.storeNo().equals(original.storeNo()) || !binding.sourceType().equals(original.sourceType())
                || !binding.sourceNo().equals(original.sourceNo()) || binding.sourceRevision() < original.sourceRevision()
                || (starting ? !List.of("CONFIRM", "REPLACE").contains(original.action())
                        : !ResourceBookingPort.START_ACTUAL.equals(original.action()))) {
            throw unavailable();
        }
        var hold = lookup.find(previous, target.holdNo());
        if (!priorState.equals(hold.status()) || target.holdVersion() != hold.version()
                || target.leaseRevision() != hold.leaseRevision() || accepted.expectedOwnerVersion() != hold.ownerVersion()) {
            throw unavailable();
        }
        var params = scope(accepted);
        params.put("hold", hold.holdNo());
        params.put("version", hold.version());
        params.put("priorState", priorState);
        one(jdbc.queryForList(sql("""
                SELECT hold_no FROM %1$srsv_booking
                WHERE tenant_no=:tenant AND entity_no=:entity AND store_no=:store AND hold_no=:hold
                  AND source_type=:sourceType AND source_no=:sourceNo AND status=:priorState
                  AND version=:version AND is_current=1 AND deleted=0
                FOR UPDATE
                """), params, String.class).size());
        var frozen = ResourcePlanCodec.decode(accepted.frozenPayload());
        var currentSegments = starting ? List.<ActualSegment>of() : currentSegments(params, frozen, hold.holdNo());
        var resources = (starting ? frozen.demands().stream().map(ResourceDemandNormalizer.Demand::resourceNo)
                : currentSegments.stream().map(ActualSegment::resource)).collect(Collectors.toSet());
        var facts = lockResources(params, resources, starting);
        var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        params.put("at", utc(now));
        if (starting) {
            startActual(params, hold, now, frozen, facts);
        } else {
            finishActual(params, currentSegments);
        }
        long version = Math.incrementExact(hold.version());
        params.put("nextVersion", version);
        params.put("nextState", nextState);
        params.put("current", starting ? 1 : 0);
        String timestamp = starting ? "execution_started_at" : "ended_at";
        one(jdbc.update("""
                UPDATE %1$srsv_booking SET status=:nextState,version=:nextVersion,is_current=:current,%2$s=:at
                WHERE tenant_no=:tenant AND entity_no=:entity AND store_no=:store AND hold_no=:hold
                  AND status=:priorState AND version=:version AND is_current=1 AND deleted=0 AND %2$s IS NULL
                """.formatted(schema, timestamp), params));
        return outcome(accepted, "SUCCEEDED", Map.of("holdNo", hold.holdNo(), "status", nextState,
                "holdVersion", version, "leaseRevision", hold.leaseRevision(),
                "ownerRevision", Math.incrementExact(hold.ownerVersion()), "actualAt", now.toString()), null);
    }

    private void startActual(Map<String, Object> params, Hold hold, Instant now,
            ResourcePlanCodec.FrozenPlan frozen, Map<String, ResourceFact> facts) {
        var demands = frozen.demands();
        if (demands.stream().anyMatch(d -> d.intervals().size() != 1 || now.isBefore(d.intervals().getFirst().startAt())
                || !now.isBefore(d.intervals().getFirst().endAt()))) {
            throw new Rejected("ACTUAL_OUTSIDE_BOOKING");
        }
        var plan = ResourceDemandNormalizer.normalize(demands, List.copyOf(facts.values()));
        var earliest = plan.buckets().stream().map(ResourceDemandNormalizer.BucketDemand::startAt)
                .min(Instant::compareTo).orElseThrow();
        var last = plan.buckets().stream().map(ResourceDemandNormalizer.BucketDemand::endAt)
                .max(Instant::compareTo).orElseThrow();
        // Admission checks the full retained arrangement, even when service starts partway through it.
        qualify(params, frozen, plan, facts, earliest, last);
        verifyUnits(params, plan, "CONFIRMED");
        var available = capacity.underResourceLocks((String) params.get("tenant"), (String) params.get("entity"),
                List.copyOf(facts.values()), earliest, last).stream().collect(Collectors.toMap(
                        slot -> new Slot(slot.resourceNo(), slot.from()), slot -> slot));
        for (var demand : plan.buckets()) {
            var slot = available.get(new Slot(demand.resourceNo(), demand.startAt()));
            if (slot == null || !slot.to().equals(demand.endAt())) throw unavailable();
            if (slot.used() > slot.capacity() || !isOpen(params, demand.resourceNo(), utc(demand.startAt()))) {
                throw new Rejected("CAPACITY_UNAVAILABLE");
            }
            params.put("quantity", demand.quantity());
            one(jdbc.update(sql("""
                    UPDATE %1$srsv_resource_bucket SET confirmed_qty=confirmed_qty-:quantity,version=version+1
                    WHERE tenant_no=:tenant AND entity_no=:entity AND resource_no=:resource AND start_at=:from
                      AND confirmed_qty>=:quantity AND status='OPEN' AND deleted=0
                    """), params));
        }
        int changed = jdbc.update(sql("""
                UPDATE %1$srsv_booking_unit SET status='CONSUMED',consumed_at=:at,version=version+1
                WHERE tenant_no=:tenant AND entity_no=:entity AND store_no=:store AND hold_no=:hold
                  AND status='CONFIRMED' AND released_at IS NULL AND consumed_at IS NULL AND deleted=0
                """), params);
        if (changed != plan.units().size()) throw unavailable();
        var qualifications = frozen.qualifications().stream().collect(Collectors.groupingBy(
                q -> new Group(q.resourceNo(), q.sourceLineRef())));
        // Actual segments are the time-based capacity authority. Bucket confirmation is removed
        // when consumed. The capacity reader derives actual use from the open segment.
        for (var demand : demands) {
            var fact = facts.get(demand.resourceNo());
            var number = segmentNo(hold.holdNo(), demand);
            params.put("segment", number);
            params.put("resource", fact.resourceNo());
            params.put("personnel", fact.personnelNo());
            params.put("role", fact.resourceType().name());
            params.put("group", demand.sourceLineRef());
            params.put("quantity", demand.quantity());
            params.put("expectedEnd", utc(demand.intervals().getFirst().endAt()));
            params.put("qualification", json.writeValueAsString(
                    qualifications.getOrDefault(new Group(demand.resourceNo(), demand.sourceLineRef()), List.of())));
            one(jdbc.update(sql("""
                    INSERT INTO %1$srsv_booking_segment (tenant_no,entity_no,occupation_no,segment_no,
                        logical_demand_no,resource_no,personnel_no,source_group_ref,role_slot,qty,
                        qualification_json,actual_start_at,expected_end_at,deleted)
                    VALUES (:tenant,:entity,:hold,:segment,:segment,:resource,:personnel,:group,:role,:quantity,
                        :qualification,:at,:expectedEnd,0)
                    """), params));
        }
    }

    private List<ActualSegment> currentSegments(Map<String, Object> params, ResourcePlanCodec.FrozenPlan frozen,
            String holdNo) {
        var rows = jdbc.query(sql("""
                SELECT segment_no,logical_demand_no,previous_segment_no,resource_no,source_group_ref,qty,
                       actual_start_at,actual_end_at
                FROM %1$srsv_booking_segment
                WHERE tenant_no=:tenant AND entity_no=:entity AND occupation_no=:hold AND deleted=0
                LIMIT 10001 FOR UPDATE
                """), params, (rs, n) -> new ActualSegment(rs.getString("segment_no"), rs.getString("logical_demand_no"),
                rs.getString("previous_segment_no"), rs.getString("resource_no"), rs.getString("source_group_ref"),
                rs.getInt("qty"), rs.getObject("actual_start_at", LocalDateTime.class),
                rs.getObject("actual_end_at", LocalDateTime.class)));
        if (rows.size() > 10000) throw unavailable();
        var groups = rows.stream().collect(Collectors.groupingBy(ActualSegment::demand));
        List<ActualSegment> current = new ArrayList<>();
        for (var demand : frozen.demands()) {
            String firstNo = segmentNo(holdNo, demand);
            var history = groups.remove(firstNo);
            if (history == null) throw unavailable();
            current.add(followSegments(firstNo, demand, history));
        }
        if (!groups.isEmpty()) throw unavailable();
        return current;
    }

    private static ActualSegment followSegments(String firstNo, ResourceDemandNormalizer.Demand demand,
            List<ActualSegment> history) {
        Map<String, ActualSegment> byPrevious = new HashMap<>();
        for (var segment : history) {
            if (segment.qty() != demand.quantity() || !demand.sourceLineRef().equals(segment.group())
                    || segment.start() == null || segment.end() != null && segment.end().isBefore(segment.start())
                    || byPrevious.putIfAbsent(segment.previous(), segment) != null) {
                throw unavailable();
            }
        }
        var active = byPrevious.remove(null);
        if (active == null || !firstNo.equals(active.number()) || !demand.resourceNo().equals(active.resource())) {
            throw unavailable();
        }
        while (active.end() != null) {
            var successor = byPrevious.remove(active.number());
            if (successor == null || !active.end().equals(successor.start())) throw unavailable();
            active = successor;
        }
        if (!byPrevious.isEmpty()) throw unavailable();
        return active;
    }

    private void finishActual(Map<String, Object> params, List<ActualSegment> currentSegments) {
        var segments = currentSegments.stream().map(ActualSegment::number).toList();
        params.put("segments", segments);
        int changed = jdbc.update(sql("""
                UPDATE %1$srsv_booking_segment SET actual_end_at=:at,version=version+1
                WHERE tenant_no=:tenant AND entity_no=:entity AND occupation_no=:hold
                  AND segment_no IN (:segments) AND deleted=0 AND actual_end_at IS NULL AND actual_start_at<=:at
                """), params);
        if (changed != segments.size()) throw unavailable();
    }

    private static String segmentNo(String hold, ResourceDemandNormalizer.Demand demand) {
        return "RS" + IdempotencyScope.requestHash(hold, demand.resourceNo(), demand.sourceLineRef()).substring(0, 30);
    }

    private Receipt mutate(Receipt accepted, Receipt previous) {
        var binding = accepted.binding();
        var params = scope(accepted);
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

    private static Map<String, Object> scope(Receipt receipt) {
        var binding = receipt.binding();
        return new HashMap<>(Map.of("tenant", binding.tenantNo(), "entity", binding.entityNo(),
                "store", binding.storeNo(), "sourceType", binding.sourceType(), "sourceNo", binding.sourceNo()));
    }

    private Map<String, ResourceFact> lockResources(Map<String, Object> params, Set<String> resources) {
        return lockResources(params, resources, true);
    }

    private Map<String, ResourceFact> lockResources(Map<String, Object> params, Set<String> resources,
            boolean requireActive) {
        Map<String, ResourceFact> rows = new TreeMap<>();
        params.put("requireActive", requireActive);
        for (String resource : resources.stream().sorted().toList()) {
            params.put("resource", resource);
            var matches = jdbc.query(sql("""
                    SELECT resource_no,resource_type,store_no,personnel_no,name,capacity FROM %1$srsv_resource
                    WHERE tenant_no=:tenant AND entity_no=:entity AND resource_no=:resource AND deleted=0
                      AND (:requireActive=FALSE OR (status='ACTIVE' AND open_occupation_no IS NULL))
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
        verifyUnits(params, plan, "HELD");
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

    private void verifyUnits(Map<String, Object> params, Plan plan, String unitStatus) {
        params.put("unitStatus", unitStatus);
        var original = jdbc.query(sql("""
                SELECT resource_no,source_line_ref,start_at,end_at,qty FROM %1$srsv_booking_unit
                WHERE tenant_no=:tenant AND entity_no=:entity AND store_no=:store AND hold_no=:hold
                   AND status=:unitStatus AND released_at IS NULL AND consumed_at IS NULL AND deleted=0
                LIMIT 10001
                """), params, (rs, n) -> new Unit(rs.getString("resource_no"), rs.getString("source_line_ref"),
                rs.getObject("start_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                rs.getObject("end_at", LocalDateTime.class).toInstant(ZoneOffset.UTC), rs.getInt("qty")));
        if (original.size() != plan.units().size() || !new HashSet<>(original).equals(new HashSet<>(plan.units()))) {
            throw unavailable();
        }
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

    private record ActualSegment(String number, String demand, String previous, String resource, String group,
            int qty, LocalDateTime start, LocalDateTime end) {}

    private static final class Rejected extends RuntimeException {
        private final String code;

        private Rejected(String code) {
            this.code = code;
        }
    }
}

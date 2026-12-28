package ai.neargo.shop.beauty.booking.service.impl;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.booking.entity.RsvBooking;
import ai.neargo.shop.beauty.booking.entity.RsvBookingSegment;
import ai.neargo.shop.beauty.booking.entity.RsvBookingUnit;
import ai.neargo.shop.beauty.booking.entity.RsvPersonnelSkill;
import ai.neargo.shop.beauty.booking.entity.RsvResource;
import ai.neargo.shop.beauty.booking.entity.RsvResourceBucket;
import ai.neargo.shop.beauty.booking.entity.RsvScheduleRule;
import ai.neargo.shop.beauty.booking.mapper.BookingMappers;
import ai.neargo.shop.beauty.booking.mapper.SegmentUsageRow;
import ai.neargo.shop.beauty.booking.mapper.UnitUsageRow;
import ai.neargo.shop.beauty.booking.policy.CapacityProjection;
import ai.neargo.shop.beauty.booking.policy.ResourceDemandNormalizer;
import ai.neargo.shop.beauty.booking.policy.ResourceDemandNormalizer.Demand;
import ai.neargo.shop.beauty.booking.policy.ResourceDemandNormalizer.Plan;
import ai.neargo.shop.beauty.booking.policy.ResourceDemandNormalizer.Unit;
import ai.neargo.shop.beauty.booking.policy.ResourcePlanCodec;
import ai.neargo.shop.beauty.booking.policy.ResourcePlanCodec.FrozenPlan;
import ai.neargo.shop.beauty.booking.policy.RsvPlatformJoin;
import ai.neargo.shop.beauty.booking.policy.ScheduleWindowAssembler;
import ai.neargo.shop.beauty.dto.AssigneeUnavailableReason;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.idem.IdempotencyScope;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 行业库上的资源预约引擎（平台 {@code RsvCreateOrConfirm}、{@code RsvHoldRelease}、{@code RsvResourceCapacityRead}
 * 及读端口的移植，去掉了回执、许可与库名前缀）。
 *
 * <p><b>写操作</b>（reserve/confirm/replace/extend/release/releaseItem/start/end/finish）要求调用方已在 {@code INDUSTRY_TX_MANAGER}
 * 上开着事务，否则抛 {@link IllegalStateException}。锁序固定：先锁占用行，再按资源编号升序锁资源根，容量在锁后、
 * 同一连接上读。所有拒绝都在第一笔写之前返回（改约用「记回旧占用」先试算，通过后才释放旧的），所以
 * {@link Outcome#rejected} 时引擎没写过任何行，调用方可以把拒绝记到修订行后照常提交；调用方若另有理由回滚也无妨。
 * 数据自相矛盾抛 {@code RESOURCE_DEPENDENCY_UNAVAILABLE}，调用方事务随之回滚。
 *
 * <p>MySQL 可重复读下，调用方若在调本引擎前已在同一事务里读过 {@code rsv_*}，锁后的普通读可能仍是旧快照；
 * 桶计数的条件更新（计数 + 本次 ≤ 容量）兜底，旧快照最多导致失败，不会超卖。
 *
 * <p><b>读操作</b>（capacity/candidates/facts/windows/rosterWindows）自己开只读、可重复读的事务（已有事务时加入）。
 */
public class BeautyBookingServiceImpl implements BeautyBooking {
    private static final Duration HOLD_TTL = Duration.ofSeconds(900);
    private static final Set<String> STATUS_RELEASABLE = Set.of(RsvBooking.HELD, RsvBooking.CONFIRMED);
    /** 已确认、还没整单结束：可以单独放掉或追加一个项目。 */
    private static final Set<String> STATUS_WORKING = Set.of(RsvBooking.CONFIRMED, RsvBooking.IN_USE);

    private final BookingTables tables;
    private final RsvPlatformJoin platform;
    private final DataSource industry;
    private final TransactionTemplate snapshot;
    private final ObjectMapper json;
    private final Clock clock;

    /** 引擎用到的七张表的 Mapper。 */
    public record BookingTables(BookingMappers.ResourceMapper resources, BookingMappers.ScheduleRuleMapper rules,
            BookingMappers.PersonnelSkillMapper skills, BookingMappers.BucketMapper buckets,
            BookingMappers.BookingMapper bookings, BookingMappers.UnitMapper units,
            BookingMappers.SegmentMapper segments) {
    }

    public BeautyBookingServiceImpl(BookingTables tables, RsvPlatformJoin platform, DataSource industry,
            PlatformTransactionManager industryTransactions, ObjectMapper json, Clock clock) {
        this.tables = tables;
        this.platform = platform;
        this.industry = industry;
        this.json = json;
        this.clock = clock;
        this.snapshot = new TransactionTemplate(industryTransactions);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    // ---------------------------------------------------------------- 写

    @Override
    public Outcome reserve(Scope scope, Source source, String holdNo, String frozenPlan) {
        return write(scope, source, () -> {
            text(holdNo, 32);
            var frozen = ResourcePlanCodec.decode(frozenPlan);
            Instant now = clock.instant();
            rejectPast(frozen, now);
            var facts = lockRoots(scope, Set.of(), resourcesOf(frozen), true);
            var admitted = admit(scope, frozen, facts, null, true);
            return insertHold(scope, source, facts, admitted, now, holdNo, RsvBooking.HELD, null);
        });
    }

    @Override
    public Outcome confirm(Scope scope, Source source, Target target, String frozenPlan) {
        return write(scope, source, () -> {
            requireTarget(target);
            var frozen = ResourcePlanCodec.decode(frozenPlan);
            Instant now = clock.instant();
            var held = lockTarget(scope, source, target.holdNo());
            if (!RsvBooking.HELD.equals(held.getStatus()) || !current(held) || held.getExecutionStartedAt() != null
                    || held.getExpiresAt() == null || !held.getExpiresAt().isAfter(UtcTime.of(now))) {
                throw new Rejected(BeautyReasons.HOLD_NOT_LIVE);
            }
            requireVersion(held, target);
            var facts = lockRoots(scope, Set.of(), resourcesOf(frozen), true);
            var admitted = admit(scope, frozen, facts, null, false);
            var plan = admitted.plan();
            var batches = heldBuckets(scope, held.getHoldNo(), admitted);
            if (batches.isEmpty()) {
                throw new Rejected(BeautyReasons.CAPACITY_UNAVAILABLE);
            }
            for (var batch : batches) {
                var ids = batch.ids();
                int changed = batch.consecutive()
                        ? tables.buckets().heldToConfirmedRange(scope.tenantNo(), scope.entityNo(), batch.resource(),
                                ids.getFirst(), ids.getLast(), batch.quantity())
                        : tables.buckets().heldToConfirmed(scope.tenantNo(), scope.entityNo(), batch.resource(),
                                ids, batch.quantity());
                if (changed != ids.size()) throw unavailable();
            }
            if (tables.units().confirm(scope.tenantNo(), scope.entityNo(), scope.storeNo(), held.getHoldNo())
                    != plan.units().size()) {
                throw unavailable();
            }
            one(tables.bookings().confirm(scope.tenantNo(), scope.entityNo(), scope.storeNo(), source.type(),
                    source.no(), held.getHoldNo(), held.getVersion()));
            // 持有占用行锁，confirm 只改变状态和版本，沿用原到期时间。
            held.setStatus(RsvBooking.CONFIRMED);
            held.setVersion(held.getVersion() + 1);
            return new Outcome(toHold(held), null);
        });
    }

    @Override
    public Outcome replace(Scope scope, Source source, Target previous, String holdNo, String frozenPlan) {
        return write(scope, source, () -> {
            requireTarget(previous);
            text(holdNo, 32);
            var frozen = ResourcePlanCodec.decode(frozenPlan);
            Instant now = clock.instant();
            rejectPast(frozen, now);
            var old = lockTarget(scope, source, previous.holdNo());
            if (!RsvBooking.CONFIRMED.equals(old.getStatus()) || !current(old) || old.getExecutionStartedAt() != null) {
                throw unavailable();
            }
            requireVersion(old, previous);
            var oldUnits = liveUnits(scope, old.getHoldNo(), RsvBookingUnit.CONFIRMED);
            var facts = lockRoots(scope, resourcesOfUnits(oldUnits), resourcesOf(frozen), true);
            // 平台先释放再按真实余量判；这里把旧占用自己的确认量记回来试算，拒绝时一行未写
            var admitted = admit(scope, frozen, facts, old.getHoldNo(), true);
            releaseHold(scope, source, old, oldUnits, RsvBooking.RELEASED, "RESCHEDULED", holdNo, now);
            return insertHold(scope, source, facts, admitted, now, holdNo, RsvBooking.CONFIRMED, old.getHoldNo());
        });
    }

    @Override
    public Outcome extend(Scope scope, Source source, Target target, String addedPlan) {
        return write(scope, source, () -> {
            requireTarget(target);
            var added = ResourcePlanCodec.decode(addedPlan);
            rejectPast(added, clock.instant());
            var hold = lockTarget(scope, source, target.holdNo());
            if (!STATUS_WORKING.contains(hold.getStatus()) || !current(hold)) {
                throw unavailable();
            }
            requireVersion(hold, target);
            var facts = lockRoots(scope, Set.of(), resourcesOf(added), true);
            insertUnits(scope, facts, admit(scope, added, facts, null, true), hold.getHoldNo(), RsvBookingUnit.CONFIRMED);
            return success(scope, hold.getHoldNo());
        });
    }

    @Override
    public Outcome release(Scope scope, Source source, Target target, String reason) {
        return write(scope, source, () -> {
            requireTarget(target);
            text(reason, 64);
            var hold = lockTarget(scope, source, target.holdNo());
            if (!STATUS_RELEASABLE.contains(hold.getStatus()) || !current(hold)
                    || hold.getExecutionStartedAt() != null) {
                throw unavailable();
            }
            requireVersion(hold, target);
            var units = liveUnits(scope, hold.getHoldNo(), hold.getStatus());
            lockRoots(scope, resourcesOfUnits(units), Set.of(), false);
            releaseHold(scope, source, hold, units, RsvBooking.RELEASED, reason, null, clock.instant());
            return success(scope, hold.getHoldNo());
        });
    }

    @Override
    public Outcome releaseItem(Scope scope, Source source, Target target, String itemNo) {
        return write(scope, source, () -> {
            requireTarget(target);
            text(itemNo, 32);
            var hold = lockTarget(scope, source, target.holdNo());
            if (!STATUS_WORKING.contains(hold.getStatus()) || !current(hold)) {
                throw unavailable();
            }
            requireVersion(hold, target);
            releaseUnstarted(scope, hold.getHoldNo(), confirmedUnits(scope, hold.getHoldNo()).stream()
                    .filter(unit -> ResourcePlanCodec.ofItem(unit.getSourceLineRef(), itemNo)).toList(),
                    UtcTime.of(clock.instant()));
            return success(scope, hold.getHoldNo());
        });
    }

    @Override
    public Outcome start(Scope scope, Source source, Target target, String frozenPlan, String itemNo) {
        return write(scope, source, () -> {
            requireTarget(target);
            text(itemNo, 32);
            var frozen = ResourcePlanCodec.decode(frozenPlan);
            var item = itemOf(frozen, itemNo);
            var hold = lockTarget(scope, source, target.holdNo());
            boolean first = RsvBooking.CONFIRMED.equals(hold.getStatus()) && hold.getExecutionStartedAt() == null;
            if (!first && !RsvBooking.IN_USE.equals(hold.getStatus()) || !current(hold)) {
                throw unavailable();
            }
            requireVersion(hold, target);
            var facts = lockRoots(scope, Set.of(), resourcesOf(item), true);
            var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
            // 只拦提前：客人按时到了，被前一位拖过整段时段，也还能开工
            if (first && frozen.demands().stream().map(BeautyBookingServiceImpl::startOf).allMatch(now::isBefore)) {
                throw new Rejected(BeautyReasons.ACTUAL_OUTSIDE_BOOKING);
            }
            var plan = ResourceDemandNormalizer.normalize(item.demands(), List.copyOf(facts.values()));
            // 准入看这个项目完整的保留安排，即使服务从中途开始
            // 班表取原样：请假、停约不挡已约的客人
            var roster = loadRoster(scope, facts.keySet(),
                    plan.buckets().stream().map(ResourceDemandNormalizer.BucketDemand::startAt)
                            .min(Instant::compareTo).orElseThrow(),
                    plan.buckets().stream().map(ResourceDemandNormalizer.BucketDemand::endAt)
                            .max(Instant::compareTo).orElseThrow());
            qualify(scope, item, plan, facts, new Shifts(roster, roster));
            var consumption = confirmedBuckets(scope, hold.getHoldNo(), plan);
            requireFree(scope, hold.getHoldNo(), item, plan, facts, now);
            if (consumption.batches().isEmpty()) throw new Rejected(BeautyReasons.CAPACITY_UNAVAILABLE);
            var at = UtcTime.of(now);
            consume(scope, hold, plan, consumption, at, first);
            var qualifications = item.qualifications().stream().collect(Collectors.groupingBy(
                    q -> new Group(q.resourceNo(), q.sourceLineRef())));
            // 实际使用段是按时间计容量的依据：确认量在消耗时从桶里扣掉，改由开着的段计入
            for (var demand : item.demands()) {
                var number = segmentNo(hold.getHoldNo(), demand);
                var segment = segment(scope, hold.getHoldNo(), number, demand, facts.get(demand.resourceNo()),
                        qualifications.getOrDefault(new Group(demand.resourceNo(), demand.sourceLineRef()),
                                List.of()), at, UtcTime.of(expectedEnd(demand, now)));
                segment.setLogicalDemandNo(number);
                one(tables.segments().insertSegment(segment));
            }
            if (first) {
                // 持有占用行锁，条件更新命中一行。沿用同一次写入的毫秒时间和版本。
                hold.setStatus(RsvBooking.IN_USE);
                hold.setExecutionStartedAt(at);
                hold.setVersion(hold.getVersion() + 1);
            }
            return new Outcome(toHold(hold), null);
        });
    }

    @Override
    public Outcome handOver(Scope scope, Source source, Target target, String frozenPlan, String itemNo,
            HandOver change) {
        return write(scope, source, () -> {
            requireTarget(target);
            text(itemNo, 32);
            text(change.from(), 32);
            text(change.to(), 32);
            text(change.reason(), 255);
            var item = itemOf(ResourcePlanCodec.decode(frozenPlan), itemNo);
            var hold = lockInUse(scope, source, target);
            var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
            var next = successors(item, currentSegments(scope, item, hold.getHoldNo()), change, now);
            var facts = lockRoots(scope, Set.of(change.from()), Set.of(change.to()), true);
            admitTakeover(scope, planOf(next), facts, List.of(), now);
            var at = UtcTime.of(now);
            var numbers = next.stream().map(s -> s.previous().number()).toList();
            if (tables.segments().finish(scope.tenantNo(), scope.entityNo(), hold.getHoldNo(), numbers, at)
                    != numbers.size()) {
                throw unavailable();
            }
            for (var successor : next) {
                var previous = successor.previous();
                var segment = segment(scope, hold.getHoldNo(), successorNo(previous.number()), successor.demand(),
                        facts.get(change.to()), successor.qualifications(), at, previous.expectedEnd());
                segment.setLogicalDemandNo(previous.demand());
                segment.setPreviousSegmentNo(previous.number());
                segment.setChangeReason(change.reason());
                one(tables.segments().insertSegment(segment));
            }
            return success(scope, hold.getHoldNo());
        });
    }

    @Override
    public Outcome reassignItem(Scope scope, Source source, Target target, String frozenPlan, String nextPlan,
            String itemNo) {
        return write(scope, source, () -> {
            requireTarget(target);
            text(itemNo, 32);
            var hold = lockTarget(scope, source, target.holdNo());
            if (!STATUS_WORKING.contains(hold.getStatus()) || !current(hold)) {
                throw unavailable();
            }
            requireVersion(hold, target);
            var change = rearrangement(scope, hold.getHoldNo(), frozenPlan, nextPlan, itemNo);
            var facts = lockRoots(scope, resourcesOfUnits(change.released()), resourcesOf(change.added()), true);
            var now = clock.instant();
            var admitted = admitTakeover(scope, change.added(), facts, change.released(), now);
            releaseUnits(scope, hold.getHoldNo(), RsvBookingUnit.CONFIRMED, change.released(), UtcTime.of(now));
            insertUnits(scope, facts, admitted, hold.getHoldNo(), RsvBookingUnit.CONFIRMED);
            return success(scope, hold.getHoldNo());
        });
    }

    @Override
    public Outcome prolong(Scope scope, Source source, Target target, String frozenPlan, String itemNo,
            Instant endAt, boolean allowOverlap) {
        return write(scope, source, () -> {
            requireTarget(target);
            text(itemNo, 32);
            var item = itemOf(ResourcePlanCodec.decode(frozenPlan), itemNo);
            var hold = lockInUse(scope, source, target);
            var current = currentSegments(scope, item, hold.getHoldNo());
            var facts = lockRoots(scope, Set.of(), current.stream().map(ActualSegment::resource)
                    .collect(Collectors.toSet()), false);
            var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
            var shift = Duration.between(current.stream().map(s -> UtcTime.instant(s.expectedEnd()))
                    .max(Instant::compareTo).orElseThrow(), endAt);
            var ends = current.stream().map(s -> latest(UtcTime.instant(s.expectedEnd()).plus(shift), now)).toList();
            if (!allowOverlap && overlapsOthers(scope, hold.getHoldNo(), facts, current, ends, now)) {
                throw new Rejected(NEXT_BOOKING_OVERLAP);
            }
            for (int i = 0; i < ends.size(); i++) {
                one(tables.segments().changeExpectedEnd(scope.tenantNo(), scope.entityNo(), hold.getHoldNo(),
                        current.get(i).number(), UtcTime.of(ends.get(i))));
            }
            return success(scope, hold.getHoldNo());
        });
    }

    /** 各段从现在占到的地方延到 {@code ends}，多出来的那几格加上别人的有没有超过容量；自己占用里的不算。 */
    private boolean overlapsOthers(Scope scope, String holdNo, Map<String, Fact> facts, List<ActualSegment> current,
            List<Instant> ends, Instant now) {
        Map<Slot, Integer> added = new HashMap<>();
        for (int i = 0; i < ends.size(); i++) {
            var segment = current.get(i);
            var from = latest(UtcTime.instant(segment.expectedEnd()), now);
            if (!from.isBefore(ends.get(i))) {
                continue;
            }
            for (var at = UtcTime.instant(CapacityProjection.floor(UtcTime.of(from))); at.isBefore(ends.get(i));
                    at = at.plus(Duration.ofMinutes(5))) {
                added.merge(new Slot(segment.resource(), at), segment.qty(), Math::addExact);
            }
        }
        if (added.isEmpty()) {
            return false;
        }
        var starts = added.keySet().stream().map(Slot::start).toList();
        return load(scope, List.copyOf(facts.values()), starts.stream().min(Instant::compareTo).orElseThrow(),
                starts.stream().max(Instant::compareTo).orElseThrow().plus(Duration.ofMinutes(5)), holdNo,
                row -> !holdNo.equals(row.holdNo()) && !ended(row, UtcTime.of(now))).capacities().stream()
                .anyMatch(slot -> added.containsKey(new Slot(slot.resourceNo(), slot.from()))
                        && (long) slot.used() + added.get(new Slot(slot.resourceNo(), slot.from())) > slot.capacity());
    }

    private static Instant latest(Instant left, Instant right) {
        return left.isAfter(right) ? left : right;
    }

    @Override
    public Outcome end(Scope scope, Source source, Target target, String frozenPlan, String itemNo) {
        return write(scope, source, () -> {
            requireTarget(target);
            text(itemNo, 32);
            var item = itemOf(ResourcePlanCodec.decode(frozenPlan), itemNo);
            var hold = lockInUse(scope, source, target);
            var current = currentSegments(scope, item, hold.getHoldNo());
            lockRoots(scope, Set.of(), current.stream().map(ActualSegment::resource)
                    .collect(Collectors.toSet()), false);
            var at = UtcTime.of(clock.instant().truncatedTo(ChronoUnit.MILLIS));
            var numbers = current.stream().map(ActualSegment::number).toList();
            if (tables.segments().finish(scope.tenantNo(), scope.entityNo(), hold.getHoldNo(), numbers, at)
                    != numbers.size()) {
                throw unavailable();
            }
            // 关段只更新实际段，仍持有占用头行锁。整单结束由 finish 另行更新占用头。
            return new Outcome(toHold(hold), null);
        });
    }

    @Override
    public Outcome finish(Scope scope, Source source, Target target) {
        return write(scope, source, () -> {
            requireTarget(target);
            var hold = lockInUse(scope, source, target);
            if (tables.segments().lockByOccupation(scope.tenantNo(), scope.entityNo(), hold.getHoldNo()).stream()
                    .anyMatch(segment -> segment.getActualEndAt() == null)) {
                throw unavailable();
            }
            var at = UtcTime.of(clock.instant().truncatedTo(ChronoUnit.MILLIS));
            releaseUnstarted(scope, hold.getHoldNo(), confirmedUnits(scope, hold.getHoldNo()), at);
            one(tables.bookings().end(scope.tenantNo(), scope.entityNo(), scope.storeNo(), hold.getHoldNo(),
                    hold.getVersion(), at));
            return success(scope, hold.getHoldNo());
        });
    }

    // ---------------------------------------------------------------- 读

    @Override
    public AssigneeUnavailableReason handOverObstacle(Scope scope, String holdNo, String frozenPlan, String itemNo,
            HandOver change) {
        requireScope(scope);
        var item = itemOf(ResourcePlanCodec.decode(frozenPlan), itemNo);
        var now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        return obstacle(scope, now, change.to(), () -> new Rearrangement(planOf(successors(item,
                currentSegments(item, holdNo, tables.segments().selectByOccupation(scope.tenantNo(), scope.entityNo(),
                        holdNo)), change, now)), List.of()));
    }

    @Override
    public AssigneeUnavailableReason reassignObstacle(Scope scope, String holdNo, String frozenPlan,
            String nextPlan, String itemNo, String to) {
        requireScope(scope);
        return obstacle(scope, clock.instant(), to,
                () -> rearrangement(scope, holdNo, frozenPlan, nextPlan, itemNo));
    }

    /** 准入哪里不过；不过的不是接手的人 {@code to} 自己时，换谁都一样。 */
    private AssigneeUnavailableReason obstacle(Scope scope, Instant now, String to, Supplier<Rearrangement> change) {
        return read(() -> {
            var wanted = change.get();
            var facts = loadFacts(scope, resourcesOf(wanted.added()), now).stream()
                    .collect(Collectors.toMap(Fact::resourceNo, fact -> fact));
            try {
                for (var resource : new TreeSet<>(resourcesOf(wanted.added()))) {
                    var fact = facts.get(resource);
                    if (fact == null || fact.openOccupied()) {
                        throw new Rejected(BeautyReasons.RESOURCE_UNAVAILABLE, resource,
                                fact == null ? AssigneeUnavailableReason.OTHER : AssigneeUnavailableReason.BUSY);
                    }
                }
                admitTakeover(scope, wanted.added(), facts, wanted.released(), now);
                return null;
            } catch (Rejected rejected) {
                return to.equals(rejected.resource) ? rejected.obstacle
                        : AssigneeUnavailableReason.SHARED_RESOURCE_UNAVAILABLE;
            }
        });
    }

    @Override
    public List<InUse> inUse(Scope scope, String holdNo) {
        requireScope(scope);
        text(holdNo, 32);
        return read(() -> tables.segments().selectByOccupation(scope.tenantNo(), scope.entityNo(), holdNo)).stream()
                .filter(segment -> segment.getActualEndAt() == null)
                .map(segment -> new InUse(ResourcePlanCodec.itemNo(segment.getSourceGroupRef()),
                        segment.getResourceNo(), UtcTime.instant(segment.getActualStartAt()),
                        UtcTime.instant(segment.getExpectedEndAt()))).toList();
    }

    @Override
    public Optional<Hold> hold(Scope scope, String holdNo) {
        requireScope(scope);
        text(holdNo, 32);
        return Optional.ofNullable(tables.bookings().selectHold(scope.tenantNo(), scope.entityNo(),
                scope.storeNo(), holdNo)).map(BeautyBookingServiceImpl::toHold);
    }

    @Override
    public List<Fact> facts(Scope scope, Set<String> resourceNos, Instant at) {
        requireScope(scope);
        requireResources(resourceNos, 200);
        if (at == null) {
            throw new IllegalArgumentException("fact time required");
        }
        return read(() -> loadFacts(scope, resourceNos, at));
    }

    @Override
    public List<Fact> candidates(Scope scope, boolean publicOnly, Instant at, int limit) {
        requireScope(scope);
        if (at == null || limit < 1 || limit > 50) {
            throw new IllegalArgumentException("bounded candidate scope required");
        }
        return read(() -> {
            var ids = platform.candidateIds(scope.tenantNo(), scope.entityNo(), scope.storeNo(),
                    tables.resources().selectCandidateRows(scope.tenantNo(), scope.entityNo(), scope.storeNo()),
                    UtcTime.of(at), publicOnly, limit);
            return ids.isEmpty() ? List.<Fact>of() : loadFacts(scope, new HashSet<>(ids), at);
        });
    }

    @Override
    public List<Capacity> capacity(Scope scope, Set<String> resourceNos, Instant from, Instant to, Target credited) {
        requireScope(scope);
        requireResources(resourceNos, 50);
        requireWindow(from, to);
        return read(() -> {
            String creditedHold = null;
            if (credited != null) {
                requireTarget(credited);
                if (!tables.bookings().selectCreditable(scope.tenantNo(), scope.entityNo(), scope.storeNo(),
                        credited.holdNo(), credited.holdVersion()).equals(List.of(credited.holdNo()))) {
                    throw unavailable();
                }
                creditedHold = credited.holdNo();
            }
            // project 会用整段窗口校验并计算实际使用量，不能再单查首格或重复计入。
            var known = loadFacts(scope, resourceNos, from, false);
            if (known.size() != resourceNos.size()) {
                throw new IllegalArgumentException("unknown scoped resources");
            }
            return load(scope, known, from, to, creditedHold, row -> true).capacities();
        });
    }

    @Override
    public List<Skill> skills(Scope scope, Set<String> personnelNos, Instant at) {
        requireScope(scope);
        if (personnelNos == null || personnelNos.isEmpty() || personnelNos.size() > 200 || at == null) {
            throw new IllegalArgumentException("1..200 personnel and a time required");
        }
        return read(() -> {
            var rows = tables.skills().selectEffective(scope.tenantNo(), scope.entityNo(), scope.storeNo(),
                    personnelNos, UtcTime.of(at));
            if (rows.size() > 2000) {
                throw unavailable();
            }
            return rows.stream().map(row -> new Skill(row.getPersonnelNo(), row.getStoreNo(), row.getGoodsNo(),
                    row.getSkuNo(), row.getValidFrom().toInstant(ZoneOffset.UTC),
                    row.getValidTo() == null ? null : row.getValidTo().toInstant(ZoneOffset.UTC))).toList();
        });
    }

    @Override
    public List<Window> windows(Scope scope, Set<String> resourceNos, Instant from, Instant to) {
        return windows(scope, resourceNos, from, to, this::loadWindows);
    }

    @Override
    public List<Window> rosterWindows(Scope scope, Set<String> resourceNos, Instant from, Instant to) {
        return windows(scope, resourceNos, from, to, this::loadRoster);
    }

    private List<Window> windows(Scope scope, Set<String> resourceNos, Instant from, Instant to, WindowSource source) {
        requireScope(scope);
        requireResources(resourceNos, 50);
        requireWindow(from, to);
        var start = from.truncatedTo(ChronoUnit.MILLIS);
        var end = to.truncatedTo(ChronoUnit.MILLIS);
        if (!end.isAfter(start)) {
            throw new IllegalArgumentException("positive window required");
        }
        return read(() -> source.load(scope, resourceNos, start, end));
    }

    // ---------------------------------------------------------------- 准入

    // 本次准入的容量和单元只在同一资源锁内复用。数量仍按数据库现值条件更新。
    private record Admission(Plan plan, CapacityWindow window) {}

    /** 规整、班表与技能、锁后容量；通过返回计划，不通过抛拒绝。{@code newHold} 时本次需求要加到已用上。 */
    private Admission admit(Scope scope, FrozenPlan frozen, Map<String, Fact> facts, String creditedHold,
            boolean newHold) {
        var plan = ResourceDemandNormalizer.normalize(frozen.demands(), List.copyOf(facts.values()));
        var start = plan.buckets().stream().map(ResourceDemandNormalizer.BucketDemand::startAt)
                .min(Instant::compareTo).orElseThrow();
        var end = plan.buckets().stream().map(ResourceDemandNormalizer.BucketDemand::endAt)
                .max(Instant::compareTo).orElseThrow();
        qualify(scope, frozen, plan, facts, loadShifts(scope, facts.keySet(), start, end, rule -> true));
        requireWriteTransaction();
        var window = load(scope, List.copyOf(facts.values()), start, end, creditedHold, row -> true);
        var proofs = slots(window.capacities());
        for (var demand : plan.buckets()) {
            var proof = proofs.get(new Slot(demand.resourceNo(), demand.startAt()));
            if (proof == null || !proof.to().equals(demand.endAt())) {
                throw unavailable();
            }
            if ((long) proof.used() + (newHold ? demand.quantity() : 0) > proof.capacity()) {
                throw new Rejected(BeautyReasons.CAPACITY_UNAVAILABLE);
            }
        }
        return new Admission(plan, window);
    }

    /**
     * 换人的准入（写之前与查名单共用）：在班、没请假、会做、没有别的占用。{@code released} 是同一步要放掉的单元，不算占用。
     * 此刻已经结束的使用段也不算：前一位客人刚做完，随即可以接手，与 {@link #requireFree} 同一口径。
     */
    private Admission admitTakeover(Scope scope, FrozenPlan added, Map<String, Fact> facts,
            List<RsvBookingUnit> released, Instant now) {
        var resources = List.copyOf(facts.values());
        var plan = ResourceDemandNormalizer.normalize(added.demands(), resources);
        var start = plan.buckets().stream().map(ResourceDemandNormalizer.BucketDemand::startAt)
                .min(Instant::compareTo).orElseThrow();
        var end = plan.buckets().stream().map(ResourceDemandNormalizer.BucketDemand::endAt)
                .max(Instant::compareTo).orElseThrow();
        // 停约是不接新的客人，这位已经在店里了，所以只扣请假
        qualify(scope, added, plan, facts, loadShifts(scope, facts.keySet(), start, end,
                rule -> RsvScheduleRule.LEAVE.equals(rule.getRuleType())));
        var at = UtcTime.of(now);
        var credit = released.stream().collect(Collectors.toMap(
                unit -> new Slot(unit.getResourceNo(), UtcTime.instant(unit.getStartAt())), RsvBookingUnit::getQty,
                Math::addExact));
        var window = load(scope, resources, start, end, null, row -> !ended(row, at));
        var used = slots(window.capacities());
        for (var demand : plan.buckets()) {
            var slot = new Slot(demand.resourceNo(), demand.startAt());
            var capacity = used.get(slot);
            if ((long) capacity.used() - credit.getOrDefault(slot, 0) + demand.quantity() > capacity.capacity()) {
                throw new Rejected(BeautyReasons.CAPACITY_UNAVAILABLE, demand.resourceNo(),
                        AssigneeUnavailableReason.BUSY);
            }
        }
        return new Admission(plan, window);
    }

    private static boolean ended(SegmentUsageRow row, LocalDateTime now) {
        return row.actualEndAt() != null && !row.actualEndAt().isAfter(now)
                && (row.cleaningFrom() == null
                    || row.cleaningCompletedAt() != null && !row.cleaningCompletedAt().isAfter(now));
    }

    /** 换下的那位开着的每一段，由接手的人从此刻做到预计结束；已经超时的只要此刻这一格。 */
    private static List<Successor> successors(FrozenPlan item, List<ActualSegment> current, HandOver change,
            Instant now) {
        List<Successor> result = new ArrayList<>();
        for (int i = 0; i < current.size(); i++) {
            var previous = current.get(i);
            if (!change.from().equals(previous.resource())) {
                continue;
            }
            // 资质在冻结计划里记在最初那一位名下，换人不改
            var origin = item.demands().get(i);
            var qualifications = item.qualifications().stream()
                    .filter(q -> q.resourceNo().equals(origin.resourceNo())
                            && q.sourceLineRef().equals(origin.sourceLineRef()))
                    .map(q -> new ResourcePlanCodec.Qualification(change.to(), q.sourceLineRef(), q.goodsNo(),
                            q.skuNo(), q.required())).toList();
            var expected = UtcTime.instant(previous.expectedEnd());
            var until = expected.isAfter(now) ? expected : now.plusMillis(1);
            result.add(new Successor(previous, new Demand(change.to(), origin.sourceLineRef(), origin.quantity(),
                    List.of(new ResourceDemandNormalizer.Interval(now, until))), qualifications));
        }
        if (result.isEmpty()) {
            throw unavailable();
        }
        return result;
    }

    private static FrozenPlan planOf(List<Successor> successors) {
        return new FrozenPlan(successors.stream().map(Successor::demand).toList(),
                successors.stream().flatMap(s -> s.qualifications().stream()).toList());
    }

    /** 两份计划里这个项目差在哪：要放掉的单元与要占的需求。 */
    private Rearrangement rearrangement(Scope scope, String holdNo, String frozenPlan, String nextPlan,
            String itemNo) {
        var before = itemOf(ResourcePlanCodec.decode(frozenPlan), itemNo);
        var after = itemOf(ResourcePlanCodec.decode(nextPlan), itemNo);
        var removed = before.demands().stream().filter(d -> !after.demands().contains(d))
                .map(d -> new Group(d.resourceNo(), d.sourceLineRef())).collect(Collectors.toSet());
        var added = after.demands().stream().filter(d -> !before.demands().contains(d)).toList();
        var groups = added.stream().map(d -> new Group(d.resourceNo(), d.sourceLineRef())).collect(Collectors.toSet());
        var released = confirmedUnits(scope, holdNo).stream()
                .filter(unit -> removed.contains(new Group(unit.getResourceNo(), unit.getSourceLineRef()))).toList();
        if (added.isEmpty() || released.isEmpty()) {
            throw unavailable();
        }
        return new Rearrangement(new FrozenPlan(added, after.qualifications().stream()
                .filter(q -> groups.contains(new Group(q.resourceNo(), q.sourceLineRef()))).toList()), released);
    }

    private void qualify(Scope scope, FrozenPlan frozen, Plan plan, Map<String, Fact> facts, Shifts shifts) {
        var requirements = frozen.qualifications().stream().collect(Collectors.groupingBy(
                fact -> new Group(fact.resourceNo(), fact.sourceLineRef())));
        // 仅在本次锁内判定中复用同一条资质。不能拼接有效期来覆盖一个五分钟格。
        record SkillKey(String personnel, String goods, String sku) {}
        var coverage = new HashMap<SkillKey, RsvPersonnelSkill>();
        for (var unit : plan.units()) {
            var fact = facts.get(unit.resourceNo());
            if (!covers(shifts.open(), scope, fact, unit)) {
                throw new Rejected(BeautyReasons.RESOURCE_UNAVAILABLE, unit.resourceNo(),
                        offShift(shifts.roster(), scope, fact, plan, unit));
            }
            var qualifiers = requirements.getOrDefault(new Group(unit.resourceNo(), unit.sourceLineRef()), List.of());
            // 非人员资源（房间等）只能带豁免（required=false，平台计划契约里的显式证据），不能带项目资质
            if (fact.type() != Type.STAFF ? qualifiers.stream().anyMatch(ResourcePlanCodec.Qualification::required)
                    : qualifiers.isEmpty() || fact.personnelNo() == null) {
                throw unavailable();
            }
            for (var qualifier : qualifiers) {
                if (!qualifier.required()) {
                    continue;
                }
                var key = new SkillKey(fact.personnelNo(), qualifier.goodsNo(), qualifier.skuNo());
                var from = UtcTime.of(unit.startAt());
                var until = UtcTime.of(unit.endAt());
                var skill = coverage.get(key);
                if (skill != null && !skill.getValidFrom().isAfter(from)
                        && (skill.getValidTo() == null || !skill.getValidTo().isBefore(until))) {
                    continue;
                }
                skill = tables.skills().coveringSkill(scope.tenantNo(), scope.entityNo(), scope.storeNo(),
                        key.personnel(), key.goods(), key.sku(), from, until);
                if (skill == null) {
                    throw new Rejected(BeautyReasons.RESOURCE_UNAVAILABLE, unit.resourceNo(),
                            AssigneeUnavailableReason.SKILL_MISSING);
                }
                coverage.put(key, skill);
            }
        }
    }

    private static boolean covers(List<Window> windows, Scope scope, Fact fact, Unit unit) {
        return windows.stream().anyMatch(window -> unit.resourceNo().equals(window.resourceNo())
                && scope.storeNo().equals(window.storeNo())
                && (fact.type() != Type.STAFF || window.assignmentNo() != null)
                && !window.startAt().isAfter(unit.startAt()) && !window.endAt().isBefore(unit.endAt()));
    }

    /** {@code unit} 不在可用时段里：班表上有就是请了假；没有就看他要用的第一格在不在班。 */
    private static AssigneeUnavailableReason offShift(List<Window> roster, Scope scope, Fact fact, Plan plan,
            Unit unit) {
        if (covers(roster, scope, fact, unit)) {
            return AssigneeUnavailableReason.ON_LEAVE;
        }
        // 计划里的单元按资源、时间排好了
        var first = plan.units().stream().filter(u -> u.resourceNo().equals(unit.resourceNo())).findFirst()
                .orElseThrow();
        return covers(roster, scope, fact, first) ? AssigneeUnavailableReason.SHIFT_TOO_SHORT
                : AssigneeUnavailableReason.OFF_DUTY;
    }

    private static void rejectPast(FrozenPlan frozen, Instant now) {
        if (frozen.demands().stream().flatMap(d -> d.intervals().stream())
                .anyMatch(interval -> interval.startAt().isBefore(now))) {
            throw new Rejected(BeautyReasons.PLAN_START_IN_PAST);
        }
    }

    /**
     * 开始前资源要空着。按此刻的实际使用判断，不按五分钟一格：前一位超时后结束，下一位随即可以开始。
     * 早于本项目时段开始时，从此刻到自己时段之间不能占到别人约好的份额；本占用自己的量不算
     * （同一位顾客的两项可以交叠）。
     * 项目内晚些才用到的资源（需求有错开的时间）不在这里要求空着。
     */
    private void requireFree(Scope scope, String holdNo, FrozenPlan item, Plan plan, Map<String, Fact> facts,
            Instant now) {
        var planned = item.demands().stream().map(BeautyBookingServiceImpl::startOf).min(Instant::compareTo).orElseThrow();
        var begin = now.isBefore(planned) ? planned : now;
        var needed = item.demands().stream().filter(d -> !startOf(d).isAfter(begin)).map(Demand::resourceNo)
                .distinct().map(facts::get).toList();
        var quantity = plan.buckets().stream().collect(Collectors.toMap(
                ResourceDemandNormalizer.BucketDemand::resourceNo,
                ResourceDemandNormalizer.BucketDemand::quantity, Math::max));
        var numbers = needed.stream().map(Fact::resourceNo).toList();
        var slot = CapacityProjection.floor(UtcTime.of(now));
        var using = CapacityProjection.inUse(tables.segments().selectUsage(scope.tenantNo(), scope.entityNo(),
                numbers, slot, slot.plusMinutes(5)).stream().filter(row -> !holdNo.equals(row.holdNo())).toList(),
                UtcTime.of(now));
        for (var fact : needed) {
            if (using.getOrDefault(fact.resourceNo(), 0L) + quantity.get(fact.resourceNo()) > fact.capacity()) {
                throw new Rejected(BeautyReasons.CAPACITY_UNAVAILABLE);
            }
        }
        if (!now.isBefore(planned)) {
            return;
        }
        var window = CapacityProjection.window(now, planned, needed.size());
        var reserved = CapacityProjection.project(needed, window,
                tables.buckets().selectWindow(scope.tenantNo(), scope.entityNo(), numbers, window.start(),
                        window.end()),
                tables.units().selectUsage(scope.tenantNo(), scope.entityNo(), numbers, window.start(), window.end()),
                List.of(), holdNo, UtcTime.of(now));
        if (reserved.stream().anyMatch(c -> (long) c.used() + quantity.get(c.resourceNo()) > c.capacity())) {
            throw new Rejected(BeautyReasons.CAPACITY_UNAVAILABLE);
        }
    }

    private static Instant startOf(Demand demand) {
        return demand.intervals().stream().map(ResourceDemandNormalizer.Interval::startAt).min(Instant::compareTo)
                .orElseThrow();
    }

    /** 预计结束：按预约的结束时间；开始时已经过了，就从此刻起按预约时长算。 */
    private static Instant expectedEnd(Demand demand, Instant now) {
        var end = demand.intervals().stream().map(ResourceDemandNormalizer.Interval::endAt).max(Instant::compareTo)
                .orElseThrow();
        return now.isBefore(end) ? end : now.plus(Duration.between(startOf(demand), end));
    }

    // ---------------------------------------------------------------- 锁与写

    /**
     * 按编号升序锁资源根。{@code retained}（旧占用的资源）必须还在，否则数据矛盾；{@code required}（新计划的资源）
     * 缺失、或 {@code active} 时不在用/有未结束占用，拒绝 RESOURCE_UNAVAILABLE。返回 {@code required} 的事实。
     */
    private Map<String, Fact> lockRoots(Scope scope, Set<String> retained, Set<String> required, boolean active) {
        var all = new TreeSet<>(retained);
        all.addAll(required);
        Map<String, Fact> facts = new TreeMap<>();
        for (String resource : all) {
            var rows = tables.resources().lockScoped(scope.tenantNo(), scope.entityNo(), scope.storeNo(), resource);
            boolean exact = rows.size() == 1 && resource.equals(rows.getFirst().getResourceNo());
            if (retained.contains(resource) && !exact) {
                throw unavailable();
            }
            if (!required.contains(resource)) {
                continue;
            }
            if (!exact || active && (!RsvResource.ACTIVE.equals(rows.getFirst().getStatus())
                    || rows.getFirst().getOpenOccupationNo() != null)) {
                throw new Rejected(BeautyReasons.RESOURCE_UNAVAILABLE);
            }
            facts.put(resource, lockedFact(rows.getFirst()));
        }
        return facts;
    }

    private RsvBooking lockTarget(Scope scope, Source source, String holdNo) {
        var rows = tables.bookings().lockSourceHold(scope.tenantNo(), scope.entityNo(), scope.storeNo(),
                source.type(), source.no(), holdNo);
        if (rows.size() != 1) {
            throw unavailable();
        }
        return rows.getFirst();
    }

    private RsvBooking lockInUse(Scope scope, Source source, Target target) {
        var hold = lockTarget(scope, source, target.holdNo());
        if (!RsvBooking.IN_USE.equals(hold.getStatus()) || !current(hold)) {
            throw unavailable();
        }
        requireVersion(hold, target);
        return hold;
    }

    private Outcome insertHold(Scope scope, Source source, Map<String, Fact> facts, Admission admitted, Instant now,
            String holdNo, String status, String predecessor) {
        var hold = new RsvBooking();
        hold.setTenantNo(scope.tenantNo());
        hold.setEntityNo(scope.entityNo());
        hold.setStoreNo(scope.storeNo());
        hold.setSourceType(source.type());
        hold.setSourceNo(source.no());
        hold.setHoldNo(holdNo);
        hold.setStatus(status);
        hold.setExpiresAt(predecessor == null ? UtcTime.ofTruncatedToMillis(now.plus(HOLD_TTL)) : null);
        hold.setReplacesHoldNo(predecessor);
        try {
            one(tables.bookings().insertHold(hold));
        } catch (DuplicateKeyException duplicate) {
            var current = tables.bookings().selectCurrentHoldNos(scope.tenantNo(), scope.entityNo(),
                    scope.storeNo(), source.type(), source.no());
            if (current.size() == 1 && !holdNo.equals(current.getFirst())) {
                throw new Rejected(BeautyReasons.CURRENT_HOLD_EXISTS);
            }
            throw duplicate;
        }
        insertUnits(scope, facts, admitted, holdNo, status);
        // insertHold 明确写入当前标志和初始版本，返回与入库同精度的到期时间。
        return new Outcome(new Hold(holdNo, source.type(), source.no(), status, 1, true,
                UtcTime.instant(hold.getExpiresAt()), null, null), null);
    }

    private void insertUnits(Scope scope, Map<String, Fact> facts, Admission admitted, String holdNo,
            String status) {
        var plan = admitted.plan();
        Map<Slot, String> bucketNos = new HashMap<>();
        boolean held = RsvBookingUnit.HELD.equals(status);
        for (var row : admitted.window().buckets()) {
            bucketNos.put(new Slot(row.getResourceNo(), UtcTime.instant(row.getStartAt())), row.getBucketNo());
        }
        var created = new ArrayList<RsvResourceBucket>();
        for (var demand : plan.buckets()) {
            var slot = new Slot(demand.resourceNo(), demand.startAt());
            String bucketNo = bucketNos.get(slot);
            if (bucketNo != null) {
                one(held ? tables.buckets().addHeld(scope.tenantNo(), scope.entityNo(), slot.resource(), bucketNo,
                        demand.quantity()) : tables.buckets().addConfirmed(scope.tenantNo(), scope.entityNo(),
                        slot.resource(), bucketNo, demand.quantity()));
                continue;
            }
            var fact = facts.get(slot.resource());
            if (demand.quantity() > fact.capacity()) throw unavailable();
            var bucket = new RsvResourceBucket();
            bucket.setTenantNo(scope.tenantNo());
            bucket.setEntityNo(scope.entityNo());
            bucket.setStoreNo(fact.storeNo());
            bucket.setResourceNo(slot.resource());
            bucket.setBucketNo(BizKey.next("RBB"));
            bucket.setStartAt(UtcTime.of(slot.start()));
            bucket.setEndAt(UtcTime.of(demand.endAt()));
            bucket.setCapacity(fact.capacity());
            bucket.setHeldQty(held ? demand.quantity() : 0);
            bucket.setConfirmedQty(held ? 0 : demand.quantity());
            created.add(bucket);
            bucketNos.put(slot, bucket.getBucketNo());
        }
        insertBatches(created, tables.buckets()::insertBuckets);
        var units = new ArrayList<RsvBookingUnit>();
        for (var unit : plan.units()) {
            var row = new RsvBookingUnit();
            row.setTenantNo(scope.tenantNo());
            row.setEntityNo(scope.entityNo());
            row.setStoreNo(scope.storeNo());
            row.setResourceNo(unit.resourceNo());
            row.setBucketNo(bucketNos.get(new Slot(unit.resourceNo(), unit.startAt())));
            row.setHoldNo(holdNo);
            row.setUnitNo(BizKey.next("RBU"));
            row.setStartAt(UtcTime.of(unit.startAt()));
            row.setEndAt(UtcTime.of(unit.endAt()));
            row.setQty(unit.quantity());
            row.setStatus(status);
            row.setSourceLineRef(unit.sourceLineRef());
            units.add(row);
        }
        insertBatches(units, tables.units()::insertUnits);
    }

    private static <T> void insertBatches(List<T> rows, java.util.function.ToIntFunction<List<T>> insert) {
        int size = BookingMappers.INSERT_BATCH_SIZE;
        for (int i = 0; i < rows.size(); i += size) {
            var batch = rows.subList(i, Math.min(i + size, rows.size()));
            if (insert.applyAsInt(batch) != batch.size()) throw unavailable();
        }
    }

    private void releaseHold(Scope scope, Source source, RsvBooking hold, List<RsvBookingUnit> units,
            String nextStatus, String reason, String successor, Instant now) {
        var at = UtcTime.of(now);
        releaseUnits(scope, hold.getHoldNo(), hold.getStatus(), units, at);
        one(tables.bookings().terminate(scope.tenantNo(), scope.entityNo(), scope.storeNo(), source.type(),
                source.no(), hold.getHoldNo(), hold.getStatus(), hold.getVersion(), nextStatus, reason, at,
                successor));
    }

    private List<RsvBookingUnit> confirmedUnits(Scope scope, String holdNo) {
        return tables.units().selectByHold(scope.tenantNo(), scope.entityNo(), scope.storeNo(), holdNo).stream()
                .filter(unit -> RsvBookingUnit.CONFIRMED.equals(unit.getStatus())).toList();
    }

    /** 放掉占用里没开始的确认单元（占用本身的状态不动）；锁占用行之后再锁资源根。 */
    private void releaseUnstarted(Scope scope, String holdNo, List<RsvBookingUnit> units, LocalDateTime at) {
        lockRoots(scope, resourcesOfUnits(units), Set.of(), false);
        releaseUnits(scope, holdNo, RsvBookingUnit.CONFIRMED, units, at);
    }

    /** 桶按（资源、桶号）排序逐个扣，单元置 RELEASED；{@code status} 是这些单元现在的状态。 */
    private void releaseUnits(Scope scope, String holdNo, String status, List<RsvBookingUnit> units,
            LocalDateTime at) {
        if (units.isEmpty()) {
            return;
        }
        var buckets = new TreeMap<BucketKey, Long>(Comparator.comparing(BucketKey::resource)
                .thenComparing(BucketKey::number));
        for (var unit : units) {
            buckets.merge(new BucketKey(unit.getResourceNo(), unit.getBucketNo()), (long) unit.getQty(),
                    Math::addExact);
        }
        boolean held = RsvBookingUnit.HELD.equals(status);
        for (var bucket : buckets.entrySet()) {
            one(tables.buckets().release(scope.tenantNo(), scope.entityNo(), bucket.getKey().resource(),
                    bucket.getKey().number(), bucket.getValue(), held, status));
        }
        var lines = units.stream().map(RsvBookingUnit::getSourceLineRef).collect(Collectors.toSet());
        if (tables.units().release(scope.tenantNo(), scope.entityNo(), scope.storeNo(), holdNo, lines, status, at)
                != units.size()) {
            throw unavailable();
        }
    }

    /** 占用现在还占着的单元，都必须是 {@code status}、未消耗；作废项目已经放掉的（{@link #releaseItem}）不算。 */
    private List<RsvBookingUnit> liveUnits(Scope scope, String holdNo, String status) {
        var rows = tables.units().selectByHold(scope.tenantNo(), scope.entityNo(), scope.storeNo(), holdNo);
        if (rows.isEmpty() || rows.size() > CapacityProjection.MAX_ROWS) {
            throw unavailable();
        }
        var live = rows.stream().filter(row -> !RsvBookingUnit.RELEASED.equals(row.getStatus()) || row.getReleasedAt() == null)
                .toList();
        for (var row : live) {
            if (!status.equals(row.getStatus()) || row.getReleasedAt() != null || row.getConsumedAt() != null
                    || row.getQty() == null || row.getQty() <= 0 || row.getResourceNo() == null
                    || row.getBucketNo() == null) {
                throw unavailable();
            }
        }
        return live;
    }

    /** 准入已核对格号、区间、单元状态和归属占用。窗口外多余的预留由全单更新行数兜底。 */
    private static List<BucketBatch> heldBuckets(Scope scope, String holdNo, Admission admitted) {
        var remaining = new HashSet<>(admitted.plan().units());
        for (var row : admitted.window().units()) {
            if (!holdNo.equals(row.holdNo()) || !RsvBookingUnit.HELD.equals(row.status())) continue;
            if (!scope.storeNo().equals(row.storeNo()) || !remaining.remove(new Unit(row.resourceNo(),
                    row.sourceLineRef(), UtcTime.instant(row.startAt()), UtcTime.instant(row.endAt()), row.qty()))) {
                throw unavailable();
            }
        }
        if (!remaining.isEmpty()) throw unavailable();
        var ids = new HashMap<Slot, Long>();
        for (var row : admitted.window().buckets()) {
            if (RsvResourceBucket.OPEN.equals(row.getStatus())) {
                ids.put(new Slot(row.getResourceNo(), UtcTime.instant(row.getStartAt())), row.getId());
            }
        }
        return bucketBatches(admitted.plan(), ids);
    }

    /** 核对冻结计划后只在本次资源锁内复用桶主键。缺格或关闭时返回空批次。 */
    private record Consumption(List<BucketBatch> batches, Set<String> lines, long lo, long hi) {}

    private Consumption confirmedBuckets(Scope scope, String holdNo, Plan plan) {
        var lines = linesOf(plan);
        var remaining = new HashSet<>(plan.units());
        var ids = new HashMap<Slot, Long>();
        long lo = Long.MAX_VALUE;
        long hi = Long.MIN_VALUE;
        var rows = tables.units().plannedUnits(scope.tenantNo(), scope.entityNo(), scope.storeNo(), holdNo);
        for (var row : CapacityProjection.bounded(rows)) {
            if (!lines.contains(row.sourceLineRef()) || !RsvBookingUnit.CONFIRMED.equals(row.status())) continue;
            var start = UtcTime.instant(row.startAt());
            if (row.wrongBucket() || !remaining.remove(new Unit(row.resourceNo(), row.sourceLineRef(), start,
                    UtcTime.instant(row.endAt()), row.qty()))) {
                throw unavailable();
            }
            lo = Math.min(lo, row.unitId());
            hi = Math.max(hi, row.unitId());
            if (row.bucketId() != null) ids.put(new Slot(row.resourceNo(), start), row.bucketId());
        }
        if (!remaining.isEmpty()) throw unavailable();
        return new Consumption(bucketBatches(plan, ids), lines, lo, hi);
    }

    /** 一个项目现在开着的段；别的项目的段不看。 */
    private List<ActualSegment> currentSegments(Scope scope, FrozenPlan item, String holdNo) {
        return currentSegments(item, holdNo,
                tables.segments().lockByOccupation(scope.tenantNo(), scope.entityNo(), holdNo));
    }

    /** 与 {@code item} 的需求一一对应、同一顺序。 */
    private static List<ActualSegment> currentSegments(FrozenPlan item, String holdNo, List<RsvBookingSegment> found) {
        var rows = CapacityProjection.bounded(found).stream().map(s -> new ActualSegment(s.getSegmentNo(),
                s.getLogicalDemandNo(), s.getPreviousSegmentNo(), s.getResourceNo(), s.getSourceGroupRef(),
                s.getQty(), s.getActualStartAt(), s.getExpectedEndAt(), s.getActualEndAt())).toList();
        var groups = rows.stream().collect(Collectors.groupingBy(ActualSegment::demand));
        List<ActualSegment> current = new ArrayList<>();
        for (var demand : item.demands()) {
            String firstNo = segmentNo(holdNo, demand);
            var history = groups.get(firstNo);
            if (history == null) {
                throw unavailable();
            }
            current.add(followSegments(firstNo, demand, history));
        }
        return current;
    }

    private static ActualSegment followSegments(String firstNo, Demand demand, List<ActualSegment> history) {
        Map<String, ActualSegment> byPrevious = new HashMap<>();
        for (var segment : history) {
            if (segment.qty() == null || segment.qty() != demand.quantity()
                    || !demand.sourceLineRef().equals(segment.group())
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
            if (successor == null || !active.end().equals(successor.start())) {
                throw unavailable();
            }
            active = successor;
        }
        if (!byPrevious.isEmpty()) {
            throw unavailable();
        }
        return active;
    }

    private static String segmentNo(String hold, Demand demand) {
        return "RS" + IdempotencyScope.requestHash(hold, demand.resourceNo(), demand.sourceLineRef()).substring(0, 30);
    }

    /** 接手的那一段：一段只有一个后继，按上一段编号取就不会重。 */
    private static String successorNo(String previous) {
        return "RS" + IdempotencyScope.requestHash(previous).substring(0, 30);
    }

    private RsvBookingSegment segment(Scope scope, String holdNo, String number, Demand demand, Fact fact,
            List<ResourcePlanCodec.Qualification> qualifications, LocalDateTime start, LocalDateTime expectedEnd) {
        var segment = new RsvBookingSegment();
        segment.setTenantNo(scope.tenantNo());
        segment.setEntityNo(scope.entityNo());
        segment.setOccupationNo(holdNo);
        segment.setSegmentNo(number);
        segment.setResourceNo(fact.resourceNo());
        segment.setPersonnelNo(fact.personnelNo());
        segment.setSourceGroupRef(demand.sourceLineRef());
        segment.setRoleSlot(fact.type().name());
        segment.setQty(demand.quantity());
        segment.setQualificationJson(json.writeValueAsString(qualifications));
        segment.setActualStartAt(start);
        segment.setExpectedEndAt(expectedEnd);
        return segment;
    }

    private record BucketBatch(String resource, int quantity, List<Long> ids) {
        boolean consecutive() {
            for (int i = 1; i < ids.size(); i++) {
                if (ids.get(i) != ids.get(i - 1) + 1) return false;
            }
            return true;
        }
    }

    // 计划已按资源和时间去重、排序。按相邻的资源及数量分批，沿用原锁序。
    private static List<BucketBatch> bucketBatches(Plan plan, Map<Slot, Long> ids) {
        var groups = new ArrayList<BucketBatch>();
        for (var slot : plan.buckets()) {
            if (groups.isEmpty() || !groups.getLast().resource().equals(slot.resourceNo())
                    || groups.getLast().quantity() != slot.quantity() || groups.getLast().ids().size() == 128) {
                groups.add(new BucketBatch(slot.resourceNo(), slot.quantity(), new ArrayList<>()));
            }
            var id = ids.get(new Slot(slot.resourceNo(), slot.startAt()));
            if (id == null) return List.of();
            groups.getLast().ids().add(id);
        }
        return groups;
    }

    private void consume(Scope scope, RsvBooking hold, Plan plan, Consumption verified,
            LocalDateTime at, boolean firstItem) {
        for (var batch : verified.batches()) {
            var ids = batch.ids();
            int changed = batch.consecutive()
                    ? tables.buckets().consumeRange(scope.tenantNo(), scope.entityNo(), batch.resource(),
                            ids.getFirst(), ids.getLast(), batch.quantity())
                    : tables.buckets().consumeConfirmed(scope.tenantNo(), scope.entityNo(), batch.resource(),
                            ids, batch.quantity());
            if (changed != ids.size()) throw unavailable();
        }
        // 时段唯一键保证每个单元只返回一次。逐个匹配冻结计划后，区间长度等于单元数才无空洞。
        int size = plan.units().size();
        int consumed = verified.lines().size() == 1 && verified.hi() - verified.lo() == size - 1L
                ? tables.units().consumeRange(scope.tenantNo(), scope.entityNo(), scope.storeNo(), hold.getHoldNo(),
                        verified.lines().iterator().next(), verified.lo(), verified.hi(), at)
                : tables.units().consume(scope.tenantNo(), scope.entityNo(), scope.storeNo(), hold.getHoldNo(),
                        verified.lines(), at);
        if (consumed != size) throw unavailable();
        if (firstItem) {
            one(tables.bookings().start(scope.tenantNo(), scope.entityNo(), scope.storeNo(), hold.getHoldNo(),
                    hold.getVersion(), at));
        }
    }

    // ---------------------------------------------------------------- 读表

    private record CapacityWindow(List<Capacity> capacities, List<RsvResourceBucket> buckets,
                                  List<UnitUsageRow> units) {}

    /** {@code counted}：哪些使用段算占用。 */
    private CapacityWindow load(Scope scope, List<Fact> resources, Instant from, Instant to, String creditedHold,
            Predicate<SegmentUsageRow> counted) {
        if (resources.isEmpty()) {
            return new CapacityWindow(List.of(), List.of(), List.of());
        }
        var window = CapacityProjection.window(from, to, resources.size());
        var numbers = resources.stream().map(Fact::resourceNo).toList();
        var buckets = tables.buckets().selectWindow(scope.tenantNo(), scope.entityNo(), numbers, window.start(),
                window.end());
        var units = tables.units().selectUsage(scope.tenantNo(), scope.entityNo(), numbers, window.start(), window.end());
        var capacities = CapacityProjection.project(resources, window, buckets, units,
                tables.segments().selectUsage(scope.tenantNo(), scope.entityNo(), numbers, window.start(),
                        window.end()).stream().filter(counted).toList(),
                creditedHold, UtcTime.of(clock.instant()));
        return new CapacityWindow(capacities, buckets, units);
    }

    private List<Fact> loadFacts(Scope scope, Set<String> resourceNos, Instant at) {
        return loadFacts(scope, resourceNos, at, true);
    }

    private List<Fact> loadFacts(Scope scope, Set<String> resourceNos, Instant at, boolean includeActual) {
        var local = UtcTime.of(at);
        var rows = platform.effectiveFacts(scope.tenantNo(), scope.entityNo(), scope.storeNo(),
                tables.resources().selectActiveByNos(scope.tenantNo(), scope.entityNo(), resourceNos), local);
        if (rows.size() > 200) {
            throw new IllegalStateException("too many effective resource facts");
        }
        var numbers = rows.stream().map(row -> row.resourceNo()).distinct().toList();
        Map<String, Long> actual = Map.of();
        if (includeActual && !numbers.isEmpty()) {
            var start = CapacityProjection.floor(local);
            actual = CapacityProjection.actualUsed(tables.segments().selectUsage(scope.tenantNo(), scope.entityNo(),
                    numbers, start, start.plusMinutes(5)), local, UtcTime.of(clock.instant()));
        }
        var identities = new HashSet<String>();
        List<Fact> result = new ArrayList<>();
        for (var row : rows) {
            if (!identities.add(row.resourceNo())) {
                throw new IllegalStateException("ambiguous effective resource employment");
            }
            result.add(new Fact(row.resourceNo(), Type.valueOf(row.resourceType()), row.storeNo(), row.personnelNo(),
                    row.name(), row.capacity(), row.openOccupied(), actual.getOrDefault(row.resourceNo(), 0L)));
        }
        return List.copyOf(result);
    }

    /** 新的安排用：每周班表扣掉本店的请假与停约。 */
    private List<Window> loadWindows(Scope scope, Collection<String> resourceNos, Instant from, Instant to) {
        return loadShifts(scope, resourceNos, from, to, rule -> true).open();
    }

    /** {@code blocking}：请假与停约里哪些要扣。 */
    private Shifts loadShifts(Scope scope, Collection<String> resourceNos, Instant from, Instant to,
            Predicate<RsvScheduleRule> blocking) {
        var roster = loadRoster(scope, resourceNos, from, to);
        return new Shifts(roster, ScheduleWindowAssembler.subtract(roster,
                exceptions(scope, resourceNos, from, to).stream().filter(blocking).toList(), from, to));
    }

    private List<RsvScheduleRule> exceptions(Scope scope, Collection<String> resourceNos, Instant from,
            Instant to) {
        var first = UtcTime.of(from).toLocalDate().minusDays(2);
        var last = UtcTime.of(to).toLocalDate().plusDays(2);
        if (resourceNos == null || resourceNos.isEmpty()) {
            return tables.rules().selectExceptions(scope.tenantNo(), scope.entityNo(), scope.storeNo(), first, last);
        }
        return tables.rules().selectScopedExceptions(scope.tenantNo(), scope.entityNo(), scope.storeNo(),
                first, last, List.copyOf(resourceNos));
    }

    private List<Window> loadRoster(Scope scope, Collection<String> resourceNos, Instant from, Instant to) {
        var start = UtcTime.of(from);
        var until = UtcTime.of(to);
        var rows = platform.windowRules(scope.tenantNo(), scope.entityNo(), scope.storeNo(),
                tables.rules().selectWindowRuleRows(scope.tenantNo(), scope.entityNo(), List.copyOf(resourceNos),
                        start.toLocalDate().minusDays(2), until.toLocalDate().plusDays(2)), start, until);
        if (rows.size() > 2000) {
            throw new IllegalStateException("too many schedule employment rows");
        }
        return ScheduleWindowAssembler.expand(rows, from, to);
    }

    // ---------------------------------------------------------------- 杂项

    private Outcome write(Scope scope, Source source, Supplier<Outcome> work) {
        requireScope(scope);
        if (source == null) {
            throw new IllegalArgumentException("source required");
        }
        text(source.type(), 32);
        text(source.no(), 32);
        requireWriteTransaction();
        try {
            return work.get();
        } catch (Rejected rejected) {
            return Outcome.rejected(rejected.code);
        }
    }

    private <T> T read(Supplier<T> work) {
        return snapshot.execute(status -> work.get());
    }

    private void requireWriteTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.hasResource(industry)) {
            throw new IllegalStateException("beauty booking writes require the caller's industry transaction");
        }
    }

    private Outcome success(Scope scope, String holdNo) {
        return new Outcome(toHold(Optional.ofNullable(tables.bookings().selectHold(scope.tenantNo(),
                scope.entityNo(), scope.storeNo(), holdNo)).orElseThrow(BeautyBookingServiceImpl::unavailable)), null);
    }

    private static Hold toHold(RsvBooking row) {
        return new Hold(row.getHoldNo(), row.getSourceType(), row.getSourceNo(), row.getStatus(), row.getVersion(),
                current(row), UtcTime.instant(row.getExpiresAt()), UtcTime.instant(row.getExecutionStartedAt()),
                UtcTime.instant(row.getEndedAt()));
    }

    private static Fact lockedFact(RsvResource row) {
        return new Fact(row.getResourceNo(), Type.valueOf(row.getResourceType()), row.getStoreNo(),
                row.getPersonnelNo(), row.getName(), row.getCapacity(), false, 0);
    }

    private static boolean current(RsvBooking row) {
        return Integer.valueOf(1).equals(row.getIsCurrent());
    }

    private static void requireVersion(RsvBooking row, Target target) {
        if (row.getVersion() == null || row.getVersion() != target.holdVersion()) {
            throw unavailable();
        }
    }

    private static FrozenPlan itemOf(FrozenPlan frozen, String itemNo) {
        var item = frozen.item(itemNo);
        if (item.demands().isEmpty()) {
            throw unavailable();
        }
        return item;
    }

    private static Set<String> linesOf(Plan plan) {
        return plan.units().stream().map(Unit::sourceLineRef).collect(Collectors.toSet());
    }

    private static Set<String> resourcesOf(FrozenPlan frozen) {
        return frozen.demands().stream().map(Demand::resourceNo).collect(Collectors.toSet());
    }

    private static Set<String> resourcesOfUnits(List<RsvBookingUnit> units) {
        return units.stream().map(RsvBookingUnit::getResourceNo).collect(Collectors.toSet());
    }

    private static Map<Slot, Capacity> slots(List<Capacity> capacities) {
        return capacities.stream().collect(Collectors.toMap(slot -> new Slot(slot.resourceNo(), slot.from()),
                slot -> slot));
    }

    private static void requireScope(Scope scope) {
        if (scope == null) {
            throw new IllegalArgumentException("scope required");
        }
        text(scope.tenantNo(), 32);
        text(scope.entityNo(), 32);
        text(scope.storeNo(), 32);
    }

    private static void requireTarget(Target target) {
        if (target == null || target.holdVersion() < 1) {
            throw new IllegalArgumentException("target hold and version required");
        }
        text(target.holdNo(), 32);
    }

    private static void requireResources(Set<String> resourceNos, int max) {
        if (resourceNos == null || resourceNos.isEmpty() || resourceNos.size() > max
                || resourceNos.stream().anyMatch(no -> no == null || no.isBlank())) {
            throw new IllegalArgumentException("1.." + max + " resource IDs required");
        }
    }

    private static void requireWindow(Instant from, Instant to) {
        if (from == null || to == null || !to.isAfter(from)
                || Duration.between(from, to).compareTo(Duration.ofDays(31)) > 0
                || from.isBefore(Instant.parse("1000-01-03T00:00:00Z"))
                || to.isAfter(Instant.parse("9999-12-29T00:00:00Z"))) {
            throw new IllegalArgumentException("positive window up to 31 days required");
        }
    }

    private static void text(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max || !value.equals(value.strip())) {
            throw new IllegalArgumentException("bounded reference required");
        }
    }

    private static <T> T one(List<T> rows) {
        if (rows.size() != 1) {
            throw unavailable();
        }
        return rows.getFirst();
    }

    private static void one(int changed) {
        if (changed != 1) {
            throw unavailable();
        }
    }

    private static BizException unavailable() {
        return BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
    }

    /** 每周班表原样展开的，和扣掉请假、停约之后还能用的。 */
    private record Shifts(List<Window> roster, List<Window> open) {}

    /** 可用时段取哪一种：{@link #loadWindows} 或 {@link #loadRoster}。 */
    private interface WindowSource {
        List<Window> load(Scope scope, Collection<String> resourceNos, Instant from, Instant to);
    }

    private record Slot(String resource, Instant start) {}

    private record Group(String resource, String reference) {}

    private record BucketKey(String resource, String number) {}

    private record ActualSegment(String number, String demand, String previous, String resource, String group,
            Integer qty, LocalDateTime start, LocalDateTime expectedEnd, LocalDateTime end) {}

    /** 接手的一段：接在 {@code previous} 后面。 */
    private record Successor(ActualSegment previous, Demand demand,
            List<ResourcePlanCodec.Qualification> qualifications) {}

    /** 一次换安排：放掉这些单元，占上这些需求。 */
    private record Rearrangement(FrozenPlan added, List<RsvBookingUnit> released) {}

    /** 业务拒绝：在第一笔写之前抛出，{@link #write} 转成 {@link Outcome#rejected}。 */
    private static final class Rejected extends RuntimeException {
        private final String code;
        /** 换人的准入才有：不过的是哪个资源、为什么。 */
        private final String resource;
        private final AssigneeUnavailableReason obstacle;

        private Rejected(String code) {
            this(code, null, null);
        }

        private Rejected(String code, String resource, AssigneeUnavailableReason obstacle) {
            super(code, null, false, false);
            this.code = code;
            this.resource = resource;
            this.obstacle = obstacle;
        }
    }
}

package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.booking.entity.RsvPersonnelSkill;
import ai.neargo.shop.beauty.booking.entity.RsvResource;
import ai.neargo.shop.beauty.booking.entity.RsvScheduleRule;
import ai.neargo.shop.beauty.booking.mapper.BookingMappers;
import ai.neargo.shop.beauty.booking.policy.CapacityProjection;
import ai.neargo.shop.beauty.dto.CreateStoreResourceReq;
import ai.neargo.shop.beauty.dto.PersonnelSkillsVO;
import ai.neargo.shop.beauty.dto.StoreResourceVO;
import ai.neargo.shop.beauty.dto.UpdatePersonnelSkillsReq;
import ai.neargo.shop.beauty.dto.UpdateStoreResourceReq;
import ai.neargo.shop.beauty.dto.UpdateWeeklyScheduleReq;
import ai.neargo.shop.beauty.dto.WeeklyScheduleVO;
import ai.neargo.shop.beauty.service.StoreResourceService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 资源、班表、技能的维护（TDD-美业加项撤单与排班维护）。每次写都先锁资源行：预约引擎占资源也先锁它，所以「有没有未完成的预约」
 * 与改动之间插不进新的占用。技师的班表与技能共用他那一行资源的版本号。
 */
public final class StoreResourceServiceImpl implements StoreResourceService {
    /** 10409 明细：这次改动会让未完成的预约开不了工。 */
    public static final String BOOKINGS_AFFECTED = BeautyReasons.BOOKINGS_AFFECTED;
    /** 10409 明细：班表与这位技师在别的门店的班表重叠（或时刻落在夏令时切换上），预约引擎展不开。 */
    public static final String SCHEDULE_OVERLAP = BeautyReasons.SCHEDULE_OVERLAP;
    private static final String STAFF = BeautyBooking.Type.STAFF.name();
    /** 到点还没开工的预约（顾客迟到）也算未完成：往回看这么久。 */
    private static final Duration LATE = Duration.ofDays(1);
    /** 引擎一次最多展开这么长的班表。 */
    private static final Duration CHUNK = Duration.ofDays(30);
    /** 保存后至少核对这么久的班表能展开。 */
    private static final Duration HORIZON = Duration.ofDays(30);

    private final AppointmentPersistence db;
    private final BookingMappers.ResourceMapper resources;
    private final BookingMappers.ScheduleRuleMapper rules;
    private final BookingMappers.PersonnelSkillMapper skills;
    private final BookingMappers.BucketMapper buckets;
    private final BookingMappers.UnitMapper units;
    private final BookingMappers.SegmentMapper segments;
    private final ObjectProvider<PersonnelFactsPort> personnel;
    private final ServiceDefinitions definitions;
    private final StorePrices market;
    private final Clock clock;

    public StoreResourceServiceImpl(AppointmentPersistence db, BookingMappers.ResourceMapper resources,
            BookingMappers.ScheduleRuleMapper rules, BookingMappers.PersonnelSkillMapper skills,
            BookingMappers.BucketMapper buckets, BookingMappers.UnitMapper units,
            BookingMappers.SegmentMapper segments, ObjectProvider<PersonnelFactsPort> personnel,
            ServiceDefinitions definitions, StorePrices market, Clock clock) {
        this.db = db;
        this.resources = resources;
        this.rules = rules;
        this.skills = skills;
        this.buckets = buckets;
        this.units = units;
        this.segments = segments;
        this.personnel = personnel;
        this.definitions = definitions;
        this.market = market;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ 房间、座位、设备

    @Override
    public List<StoreResourceVO> resources(String entity, String store) {
        return db.read(() -> resources.selectList(Wrappers.<RsvResource>lambdaQuery()
                        .eq(RsvResource::getTenantNo, BeautyTenant.NO).eq(RsvResource::getEntityNo, entity)
                        .eq(RsvResource::getStoreNo, store).ne(RsvResource::getResourceType, STAFF))).stream()
                .sorted(Comparator.comparing(RsvResource::getName).thenComparing(RsvResource::getResourceNo))
                .map(StoreResourceServiceImpl::view).toList();
    }

    @Override
    public StoreResourceVO createResource(String entity, String store, String actor, CreateStoreResourceReq request,
            String idempotencyKey) {
        // 编号由请求键推出：同键重放撞上唯一键，拿回原来那一行
        String number = "BTRS" + IdempotencyScope.requestHash("BEAUTY_STORE_RESOURCE_V1", entity, store, actor,
                idempotencyKey).substring(0, 28);
        ZoneId zone = zone(entity);
        try {
            return db.tx(() -> {
                var row = resource(entity, number, request.type(), request.name(), request.capacity());
                row.setStoreNo(store);
                resources.insert(row);
                insertRule(row, store, zone, new UpdateWeeklyScheduleReq.Rule(IntStream.rangeClosed(1, 7).boxed()
                        .toList(), "00:00", "00:00"));
                return view(row);
            });
        } catch (DuplicateKeyException replay) {
            var row = db.read(() -> find(entity, number));
            AppointmentPersistence.require(row != null && request.type().equals(row.getResourceType()));
            return view(row);
        }
    }

    @Override
    public StoreResourceVO updateResource(String entity, String store, UpdateStoreResourceReq request) {
        return db.tx(() -> {
            var row = lockPhysical(entity, store, request.resourceNo());
            AppointmentPersistence.require(row.getVersion() == request.expectedRevision());
            var since = liveSince();
            int allowed = RsvResource.ACTIVE.equals(request.status()) ? request.capacity() : 0;
            // 已约的最高一格加上正在用的，宁可多拦：开工时两者可能碰在一起
            if (buckets.peakReserved(BeautyTenant.NO, entity, row.getResourceNo(), since)
                    + segments.openQuantity(BeautyTenant.NO, entity, row.getResourceNo()) > allowed) {
                throw BeautyReasons.conflict(BOOKINGS_AFFECTED);
            }
            if (row.getCapacity() != request.capacity()) {
                buckets.resize(BeautyTenant.NO, entity, row.getResourceNo(), request.capacity(), since);
            }
            row.setName(request.name());
            row.setCapacity(request.capacity());
            row.setStatus(request.status());
            return view(save(row));
        });
    }

    // ------------------------------------------------------------------ 班表

    @Override
    public WeeklyScheduleVO schedule(String entity, String store, String personnelNo, String resourceNo) {
        if ((personnelNo == null) == (resourceNo == null)) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (personnelNo != null) employed(entity, store, personnelNo);
        var row = db.read(() -> personnelNo != null ? staff(entity, personnelNo) : find(entity, resourceNo));
        if (resourceNo != null) requirePhysical(row, store);
        return schedule(entity, store, personnelNo, row, zone(entity));
    }

    private WeeklyScheduleVO schedule(String entity, String store, String personnelNo, RsvResource row, ZoneId zone) {
        var current = row == null ? List.<RsvScheduleRule>of() : db.read(() -> weekly(entity, store, row));
        return new WeeklyScheduleVO(row == null ? null : row.getResourceNo(), personnelNo,
                row == null ? 0 : row.getVersion(), zone.getId(), current.stream()
                        .map(rule -> new WeeklyScheduleVO.Rule(IntStream.rangeClosed(1, 7)
                                .filter(day -> (rule.getWeekdayMask() & 1 << day - 1) != 0).boxed().toList(),
                                time(rule.getStartMinute()), time(rule.getEndMinute()), rule.getTimezone()))
                        .toList());
    }

    @Override
    public WeeklyScheduleVO updateSchedule(String entity, String store, UpdateWeeklyScheduleReq request) {
        ZoneId zone = zone(entity);
        var person = request.personnelNo() == null ? null : employed(entity, store, request.personnelNo());
        var saved = write(() -> {
            var row = person == null ? lockPhysical(entity, store, request.resourceNo())
                    : lockStaff(entity, store, person, request.expectedRevision());
            AppointmentPersistence.require(row.getVersion() == request.expectedRevision());
            var booked = units.liveSlots(BeautyTenant.NO, entity, store, row.getResourceNo(), liveSince());
            var before = uncovered(entity, store, row, booked, false);
            for (var old : weekly(entity, store, row)) {
                old.setStatus(RsvScheduleRule.INACTIVE);
                AppointmentPersistence.require(rules.updateById(old) == 1);
            }
            request.rules().forEach(rule -> insertRule(row, store, zone, rule));
            var after = uncovered(entity, store, row, booked, true);
            after.removeAll(before); // 本来就不在班表里的不算这次弄坏的
            if (!after.isEmpty()) throw BeautyReasons.conflict(BOOKINGS_AFFECTED);
            return save(row);
        });
        return schedule(entity, store, request.personnelNo(), saved, zone);
    }

    /**
     * 未完成预约占着的时段里，班表没有盖住的。用引擎自己的展开来算；{@code strict} 时展不开即冲突，否则当作一段都没盖住。
     *
     * <p>请假与停约不扣：扣了的话，那天的预约会被当成本来就没盖住，这道保护就漏了。
     */
    private Set<LocalDateTime> uncovered(String entity, String store, RsvResource row, List<LocalDateTime> booked,
            boolean strict) {
        var scope = new BeautyBooking.Scope(BeautyTenant.NO, entity, store);
        var now = clock.instant().truncatedTo(ChronoUnit.DAYS);
        Instant from = booked.isEmpty() ? now : min(now, instant(booked.getFirst()));
        Instant until = booked.isEmpty() ? now.plus(HORIZON)
                : max(now.plus(HORIZON), instant(booked.getLast()).plus(Duration.ofMinutes(5)));
        var result = new HashSet<>(booked);
        try {
            for (var at = from; at.isBefore(until); at = at.plus(CHUNK)) {
                for (var window : db.booking.rosterWindows(scope, Set.of(row.getResourceNo()), at, min(until,
                        at.plus(CHUNK)))) {
                    result.removeIf(slot -> !instant(slot).isBefore(window.startAt())
                            && !instant(slot).plus(Duration.ofMinutes(5)).isAfter(window.endAt()));
                }
            }
        } catch (IllegalStateException unusable) {
            if (strict) throw BeautyReasons.conflict(SCHEDULE_OVERLAP);
            return new HashSet<>(booked);
        }
        return result;
    }

    /** 从门店当地昨天起生效：正在进行的跨夜班不断档。 */
    private void insertRule(RsvResource row, String store, ZoneId zone, UpdateWeeklyScheduleReq.Rule rule) {
        int start = minute(rule.start()), end = minute(rule.end());
        var value = new RsvScheduleRule();
        value.setTenantNo(BeautyTenant.NO);
        value.setEntityNo(row.getEntityNo());
        value.setRuleNo(BizKey.next("BTWR"));
        value.setRuleType(RsvScheduleRule.WEEKLY);
        value.setResourceNo(row.getResourceNo());
        value.setStoreNo(store);
        value.setTimezone(zone.getId());
        value.setWeekdayMask(rule.weekdays().stream().distinct().mapToInt(day -> 1 << day - 1).sum());
        value.setStartMinute(start);
        value.setEndMinute(end);
        value.setEndDayOffset(end > start ? 0 : 1);
        value.setValidFrom(LocalDate.ofInstant(clock.instant(), zone).minusDays(1));
        value.setStatus(RsvScheduleRule.ACTIVE);
        rules.insert(value);
    }

    /** 这个资源在本店在用的每周规则，按开始时刻排；请假与停约见 {@link ScheduleExceptionServiceImpl}。 */
    private List<RsvScheduleRule> weekly(String entity, String store, RsvResource row) {
        return rules.selectList(Wrappers.<RsvScheduleRule>lambdaQuery()
                .eq(RsvScheduleRule::getTenantNo, BeautyTenant.NO).eq(RsvScheduleRule::getEntityNo, entity)
                .eq(RsvScheduleRule::getStoreNo, store).eq(RsvScheduleRule::getResourceNo, row.getResourceNo())
                .eq(RsvScheduleRule::getRuleType, RsvScheduleRule.WEEKLY)
                .eq(RsvScheduleRule::getStatus, RsvScheduleRule.ACTIVE)
                .orderByAsc(RsvScheduleRule::getStartMinute, RsvScheduleRule::getId));
    }

    // ------------------------------------------------------------------ 技能

    @Override
    public PersonnelSkillsVO skills(String entity, String store, String personnelNo) {
        employed(entity, store, personnelNo);
        return db.read(() -> skills(entity, store, personnelNo, staff(entity, personnelNo)));
    }

    private PersonnelSkillsVO skills(String entity, String store, String personnelNo, RsvResource row) {
        return new PersonnelSkillsVO(personnelNo, row == null ? 0 : row.getVersion(),
                effective(entity, store, personnelNo).stream().map(skill -> new PersonnelSkillsVO.Skill(
                        skill.getGoodsNo(), skill.getSkuNo(), skill.getStoreNo())).toList());
    }

    @Override
    public PersonnelSkillsVO updateSkills(String entity, String store, String actor, UpdatePersonnelSkillsReq request) {
        String personnelNo = request.personnelNo();
        var person = employed(entity, store, personnelNo);
        var wanted = new TreeSet<>(request.goodsNos());
        var published = definitions.list(entity, store, clock.instant()).stream()
                .map(ServiceDefinitions.Snapshot::definitionNo).collect(Collectors.toSet());
        return write(() -> {
            var row = lockStaff(entity, store, person, request.expectedRevision());
            AppointmentPersistence.require(row.getVersion() == request.expectedRevision());
            var held = effective(entity, store, personnelNo);
            var removed = held.stream().filter(skill -> !wanted.contains(skill.getGoodsNo())).toList();
            if (!removed.isEmpty()) {
                var booked = Set.copyOf(db.items.liveGoods(entity, row.getResourceNo(), liveSince()));
                if (removed.stream().anyMatch(skill -> booked.contains(skill.getGoodsNo()))) {
                    throw BeautyReasons.conflict(BOOKINGS_AFFECTED);
                }
                for (var skill : removed) {
                    skill.setStatus(RsvPersonnelSkill.REVOKED);
                    AppointmentPersistence.require(skills.updateById(skill) == 1);
                }
            }
            held.forEach(skill -> wanted.remove(skill.getGoodsNo()));
            if (!published.containsAll(wanted)) throw BizException.of(ErrorCode.NOT_FOUND);
            for (String goods : wanted) {
                var skill = new RsvPersonnelSkill();
                skill.setTenantNo(BeautyTenant.NO);
                skill.setEntityNo(entity);
                skill.setSkillNo(BizKey.next("BTSK"));
                skill.setPersonnelNo(personnelNo);
                skill.setStoreNo(store);
                skill.setGoodsNo(goods);
                // 占用按五分钟一格核资质，从这一格开头起生效，存完当下就能接单、换人
                skill.setValidFrom(CapacityProjection.floor(utcNow()));
                skill.setStatus(RsvPersonnelSkill.VERIFIED);
                skill.setVerifiedBy(actor);
                skills.insert(skill);
            }
            return skills(entity, store, personnelNo, save(row));
        });
    }

    private List<RsvPersonnelSkill> effective(String entity, String store, String personnelNo) {
        return skills.selectEffective(BeautyTenant.NO, entity, store, Set.of(personnelNo), utcNow());
    }

    // ------------------------------------------------------------------ 资源行

    /** 本店在职的人；不在职或不存在都是 404。平台接口，必须在事务外。 */
    private PersonnelFactsPort.PersonnelFact employed(String entity, String store, String personnelNo) {
        return personnel.getObject().getBatch(new PersonnelFactsPort.Query(BeautyTenant.NO, entity, store,
                        Set.of(personnelNo), clock.instant())).stream()
                .filter(fact -> personnelNo.equals(fact.personnelNo())).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
    }

    /** 锁住技师的资源行；还没有就建一行（主体级，一人一行），这时期望版本须为 0。 */
    private RsvResource lockStaff(String entity, String store, PersonnelFactsPort.PersonnelFact person,
            long expectedRevision) {
        var existing = staff(entity, person.personnelNo());
        if (existing != null) return lock(entity, store, existing.getResourceNo());
        AppointmentPersistence.require(expectedRevision == 0);
        var row = resource(entity, BizKey.next("BTRS"), STAFF, name(person), 1);
        row.setPersonnelNo(person.personnelNo());
        resources.insert(row);
        return row;
    }

    private static String name(PersonnelFactsPort.PersonnelFact person) {
        String name = person.displayName() == null || person.displayName().isBlank() ? person.personnelNo()
                : person.displayName();
        return name.length() > 64 ? name.substring(0, 64) : name;
    }

    private static RsvResource resource(String entity, String number, String type, String name, int capacity) {
        var row = new RsvResource();
        row.setTenantNo(BeautyTenant.NO);
        row.setEntityNo(entity);
        row.setResourceNo(number);
        row.setResourceType(type);
        row.setName(name);
        row.setCapacity(capacity);
        row.setStatus(RsvResource.ACTIVE);
        row.setVersion(0L);
        return row;
    }

    private RsvResource lockPhysical(String entity, String store, String resourceNo) {
        var row = lock(entity, store, resourceNo);
        requirePhysical(row, store);
        return row;
    }

    private RsvResource lock(String entity, String store, String resourceNo) {
        return resources.lockScoped(BeautyTenant.NO, entity, store, resourceNo).stream().findFirst().orElse(null);
    }

    private static void requirePhysical(RsvResource row, String store) {
        if (row == null || STAFF.equals(row.getResourceType()) || !store.equals(row.getStoreNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
    }

    private RsvResource find(String entity, String resourceNo) {
        return resources.selectOne(Wrappers.<RsvResource>lambdaQuery()
                .eq(RsvResource::getTenantNo, BeautyTenant.NO).eq(RsvResource::getEntityNo, entity)
                .eq(RsvResource::getResourceNo, resourceNo));
    }

    private RsvResource staff(String entity, String personnelNo) {
        return resources.selectOne(Wrappers.<RsvResource>lambdaQuery()
                .eq(RsvResource::getTenantNo, BeautyTenant.NO).eq(RsvResource::getEntityNo, entity)
                .eq(RsvResource::getPersonnelNo, personnelNo));
    }

    /** 写回并推进版本：班表、技能的改动也落在资源行的版本上。 */
    private RsvResource save(RsvResource row) {
        AppointmentPersistence.require(resources.updateById(row) == 1);
        return row;
    }

    /** 同一位技师的资源行被并发建出来：这一次按版本冲突处理，重新读再改。 */
    private <T> T write(Supplier<T> body) {
        try {
            return db.tx(body);
        } catch (DuplicateKeyException race) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private static StoreResourceVO view(RsvResource row) {
        return new StoreResourceVO(row.getResourceNo(), row.getResourceType(), row.getName(), row.getCapacity(),
                row.getStatus(), row.getVersion());
    }

    // ------------------------------------------------------------------ 时间

    private ZoneId zone(String entity) {
        return ZoneId.of(market.timeZone(entity));
    }

    private LocalDateTime utcNow() {
        return LocalDateTime.ofInstant(clock.instant().truncatedTo(ChronoUnit.SECONDS), ZoneOffset.UTC);
    }

    private LocalDateTime liveSince() {
        return utcNow().minus(LATE);
    }

    private static int minute(String time) {
        return LocalTime.parse(time).toSecondOfDay() / 60;
    }

    private static String time(int minute) {
        return LocalTime.ofSecondOfDay(minute % 1440 * 60L).toString();
    }

    private static Instant instant(LocalDateTime utc) {
        return utc.toInstant(ZoneOffset.UTC);
    }

    private static Instant min(Instant left, Instant right) {
        return left.isBefore(right) ? left : right;
    }

    private static Instant max(Instant left, Instant right) {
        return left.isAfter(right) ? left : right;
    }
}

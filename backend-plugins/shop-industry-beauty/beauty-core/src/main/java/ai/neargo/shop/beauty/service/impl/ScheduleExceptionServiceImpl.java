package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.beauty.booking.entity.RsvResource;
import ai.neargo.shop.beauty.booking.entity.RsvScheduleRule;
import ai.neargo.shop.beauty.booking.mapper.BookingMappers;
import ai.neargo.shop.beauty.booking.mapper.HeldSpanRow;
import ai.neargo.shop.beauty.booking.policy.OverrunProjection;
import ai.neargo.shop.beauty.booking.policy.OverrunProjection.Use;
import ai.neargo.shop.beauty.booking.policy.RsvPlatformJoin;
import ai.neargo.shop.beauty.booking.policy.ScheduleWindowAssembler;
import ai.neargo.shop.beauty.dto.AffectedAppointmentQuery;
import ai.neargo.shop.beauty.dto.AffectedAppointmentVO;
import ai.neargo.shop.beauty.dto.CreateScheduleExceptionReq;
import ai.neargo.shop.beauty.dto.ScheduleExceptionVO;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.service.ScheduleExceptionService;
import ai.neargo.shop.beauty.service.StoreResourceService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.dao.DuplicateKeyException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 请假与停约写在班表规则里（类型 {@code LEAVE}、{@code CLOSED}），预约引擎从每周班表里扣掉它们。
 *
 * <p>受影响的预约不另存，每次由「还没用掉的占用」与「不可约的段」现比：保存请假与别人下单之间不加锁，刚好同时进来的一笔也会在这里出现。
 */
public final class ScheduleExceptionServiceImpl implements ScheduleExceptionService {
    /** 10409 明细：这位技师在本店没有班表，本来就约不到，不用请假。 */
    public static final String NO_SCHEDULE = "NO_SCHEDULE";
    private static final int LIMIT = 100;
    /** 「今后一直」的上界，还在数据库日期时间的范围内。 */
    private static final Instant FOREVER = Instant.parse("9999-01-01T00:00:00Z");
    /** 同一笔有几个原因时取排在后面的。 */
    private static final List<String> CAUSES = List.of(AffectedAppointmentVO.OVERRUN,
            AffectedAppointmentVO.STAFF_LEAVE, AffectedAppointmentVO.STORE_CLOSED, AffectedAppointmentVO.STAFF_LEFT);
    /** 同一笔预约碰到几段时留哪一条：先比原因，再要有技师的那一条。 */
    private static final Comparator<AffectedAppointmentVO> WEIGHT = Comparator
            .comparingInt((AffectedAppointmentVO value) -> value.cause() == null ? -1 : CAUSES.indexOf(value.cause()))
            .thenComparing(value -> value.personnelNo() != null);

    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final StoreResourceService schedules;
    private final BookingMappers.ScheduleRuleMapper rules;
    private final BookingMappers.ResourceMapper resources;
    private final BookingMappers.UnitMapper units;
    private final BookingMappers.SegmentMapper segments;
    private final RsvPlatformJoin platform;
    private final StorePrices market;
    private final Clock clock;

    public ScheduleExceptionServiceImpl(AppointmentPersistence db, AppointmentAccess access,
            StoreResourceService schedules, BookingMappers.ScheduleRuleMapper rules,
            BookingMappers.ResourceMapper resources, BookingMappers.UnitMapper units,
            BookingMappers.SegmentMapper segments, RsvPlatformJoin platform, StorePrices market, Clock clock) {
        this.db = db;
        this.access = access;
        this.schedules = schedules;
        this.rules = rules;
        this.resources = resources;
        this.units = units;
        this.segments = segments;
        this.platform = platform;
        this.market = market;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ 请假与停约

    @Override
    public List<ScheduleExceptionVO> list(String entity, String store) {
        var open = open(entity, store, clock.instant());
        var people = people(entity, open);
        return open.stream().map(rule -> view(rule, people.get(rule.getResourceNo()))).toList();
    }

    @Override
    public ScheduleExceptionVO create(String entity, String store, String actor, CreateScheduleExceptionReq request,
            String idempotencyKey) {
        String resourceNo = null;
        if (request.personnelNo() != null) {
            var schedule = schedules.schedule(entity, store, request.personnelNo(), null);
            if (schedule.rules().isEmpty()) throw BizException.of(ErrorCode.CONFLICT, NO_SCHEDULE);
            resourceNo = schedule.resourceNo();
        }
        var rule = rule(market.timeZone(entity), resourceNo, request.startDate(), request.endDate(), request.start(),
                request.end());
        if (request.startDate().isBefore(LocalDate.ofInstant(clock.instant(), ZoneId.of(rule.getTimezone())))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        rule.setTenantNo(BeautyTenant.NO);
        rule.setEntityNo(entity);
        rule.setStoreNo(store);
        // 编号由请求键推出：同键重放撞上唯一键，拿回原来那一条
        rule.setRuleNo("BTSE" + IdempotencyScope.requestHash("BEAUTY_SCHEDULE_EXCEPTION_V1", entity, store, actor,
                idempotencyKey).substring(0, 28));
        rule.setAvailable(0);
        rule.setReason(request.reason());
        rule.setStatus(RsvScheduleRule.ACTIVE);
        var wanted = view(rule, request.personnelNo());
        try {
            db.tx(() -> rules.insert(rule));
        } catch (DuplicateKeyException replay) {
            AppointmentPersistence.require(wanted.equals(
                    view(find(entity, store, rule.getRuleNo()), request.personnelNo())));
        }
        return wanted;
    }

    @Override
    public void cancel(String entity, String store, String exceptionNo) {
        var rule = find(entity, store, exceptionNo);
        if (rule == null) throw BizException.of(ErrorCode.NOT_FOUND);
        db.tx(() -> rules.update(Wrappers.<RsvScheduleRule>lambdaUpdate().eq(RsvScheduleRule::getId, rule.getId())
                .set(RsvScheduleRule::getStatus, RsvScheduleRule.INACTIVE)));
    }

    // ------------------------------------------------------------------ 受影响的预约

    @Override
    public List<AffectedAppointmentVO> affected(String entity, String store, String actor,
            AffectedAppointmentQuery query) {
        access.merchant(entity, store, actor, false);
        Instant now = clock.instant();
        if (query.startDate() == null && query.personnelNo() == null) {
            var found = touched(entity, store, now, pending(entity, store, now));
            overrun(entity, store, now, found);
            return sorted(found);
        }
        String resourceNo = null;
        if (query.personnelNo() != null) {
            var staff = resources(entity, store).stream()
                    .filter(row -> query.personnelNo().equals(row.getPersonnelNo())).findFirst();
            if (staff.isEmpty()) return List.of(); // 没排过班，也就没有预约
            resourceNo = staff.get().getResourceNo();
        }
        return sorted(touched(entity, store, now, query.startDate() == null
                ? List.of(new Block(resourceNo, now, FOREVER, null))
                : blocks(rule(market.timeZone(entity), resourceNo, query.startDate(), query.endDate(), query.start(),
                        query.end()), now, null)));
    }

    /** 现在就不可约的各段：请假、停约，以及技师已停用或不在本店任职的时候。 */
    private List<Block> pending(String entity, String store, Instant now) {
        var blocks = new ArrayList<Block>();
        for (var rule : open(entity, store, now)) {
            blocks.addAll(blocks(rule, now, RsvScheduleRule.LEAVE.equals(rule.getRuleType())
                    ? AffectedAppointmentVO.STAFF_LEAVE : AffectedAppointmentVO.STORE_CLOSED));
        }
        var staff = resources(entity, store).stream().filter(row -> row.getPersonnelNo() != null).toList();
        var employed = platform.employedFrom(BeautyTenant.NO, entity, store, staff, utc(now));
        for (var person : staff) {
            Instant from = now;
            for (var job : employed.getOrDefault(person.getPersonnelNo(), List.of())) {
                if (job.validFrom().isAfter(from)) {
                    blocks.add(new Block(person.getResourceNo(), from, job.validFrom(),
                            AffectedAppointmentVO.STAFF_LEFT));
                }
                Instant until = job.validTo() == null ? FOREVER : job.validTo();
                from = until.isAfter(from) ? until : from;
            }
            if (from.isBefore(FOREVER)) {
                blocks.add(new Block(person.getResourceNo(), from, FOREVER, AffectedAppointmentVO.STAFF_LEFT));
            }
        }
        return blocks;
    }

    /** 还没用掉的占用碰到任何一段的预约。停约要看全店，其余只看那几位技师，分两次查。 */
    private Map<String, AffectedAppointmentVO> touched(String entity, String store, Instant now, List<Block> blocks) {
        var found = new HashMap<String, AffectedAppointmentVO>();
        blocks.stream().collect(Collectors.partitioningBy(block -> block.resourceNo() == null)).forEach(
                (whole, group) -> {
                    if (group.isEmpty()) return;
                    for (var span : spans(entity, store, now, whole, group)) {
                        group.stream().filter(block -> block.touches(span)).forEach(block ->
                                found.merge(span.appointmentNo(), view(span, block.cause()),
                                        BinaryOperator.maxBy(WEIGHT)));
                    }
                });
        return found;
    }

    /** 正在做的拖到此刻，或预计还要做到更晚，压到了下一位：并进 {@code found}，已有别的原因的留别的原因。 */
    private void overrun(String entity, String store, Instant now, Map<String, AffectedAppointmentVO> found) {
        var capacities = resources(entity, store).stream()
                .collect(Collectors.toMap(RsvResource::getResourceNo, RsvResource::getCapacity));
        if (capacities.isEmpty()) return;
        var running = db.read(() -> segments.selectUsedSpans(BeautyTenant.NO, entity, store, capacities.keySet(),
                utc(now), utc(now))).stream().map(used -> {
                    Instant expected = instant(used.expectedEndAt());
                    return new Use(used.appointmentNo(), used.resourceNo(), used.qty(), instant(used.actualStartAt()),
                            expected.isAfter(now) ? expected : now);
                }).toList();
        if (running.isEmpty()) return;
        var held = db.read(() -> units.selectHeldSpans(BeautyTenant.NO, entity, store,
                running.stream().map(Use::resourceNo).distinct().toList(),
                utc(running.stream().map(Use::from).min(Comparator.naturalOrder()).orElseThrow()),
                utc(running.stream().map(Use::to).max(Comparator.naturalOrder()).orElseThrow()))).stream()
                .collect(Collectors.toMap(span -> new Use(span.appointmentNo(), span.resourceNo(), span.qty(),
                        instant(span.startAt()), instant(span.endAt())), Function.identity(), (one, same) -> one));
        for (var use : OverrunProjection.overlapped(running, held.keySet(), capacities)) {
            found.merge(use.visit(), view(held.get(use), AffectedAppointmentVO.OVERRUN), BinaryOperator.maxBy(WEIGHT));
        }
    }

    private static List<AffectedAppointmentVO> sorted(Map<String, AffectedAppointmentVO> found) {
        return found.values().stream().sorted(Comparator.comparing(AffectedAppointmentVO::startAt)
                .thenComparing(AffectedAppointmentVO::appointmentNo)).limit(LIMIT).toList();
    }

    private List<HeldSpanRow> spans(String entity, String store, Instant now, boolean whole, List<Block> blocks) {
        Instant from = blocks.stream().map(Block::from).min(Comparator.naturalOrder()).orElse(now);
        Instant to = blocks.stream().map(Block::to).max(Comparator.naturalOrder()).orElse(FOREVER);
        var numbers = whole ? resources(entity, store).stream().map(RsvResource::getResourceNo).toList()
                : blocks.stream().map(Block::resourceNo).distinct().toList();
        return numbers.isEmpty() ? List.of()
                : db.read(() -> units.selectHeldSpans(BeautyTenant.NO, entity, store, numbers, utc(from), utc(to)));
    }

    private static List<Block> blocks(RsvScheduleRule rule, Instant now, String cause) {
        return ScheduleWindowAssembler.blocked(rule, now, FOREVER).stream()
                .map(span -> new Block(rule.getResourceNo(), span.startAt(), span.endAt(), cause)).toList();
    }

    /** 不可约的一段；资源号为空表示整店。 */
    private record Block(String resourceNo, Instant from, Instant to, String cause) {
        boolean touches(HeldSpanRow span) {
            return (resourceNo == null || resourceNo.equals(span.resourceNo()))
                    && instant(span.startAt()).isBefore(to) && instant(span.endAt()).isAfter(from);
        }
    }

    // ------------------------------------------------------------------ 共用

    /** 本店在用、还没结束的请假与停约；昨天夜里跨到今天的也算。 */
    private List<RsvScheduleRule> open(String entity, String store, Instant now) {
        return db.read(() -> rules.selectExceptions(BeautyTenant.NO, entity, store, utc(now).toLocalDate().minusDays(2),
                utc(FOREVER).toLocalDate())).stream()
                .filter(rule -> !ScheduleWindowAssembler.blocked(rule, now, FOREVER).isEmpty()).toList();
    }

    private RsvScheduleRule find(String entity, String store, String exceptionNo) {
        return db.read(() -> rules.selectOne(Wrappers.<RsvScheduleRule>lambdaQuery()
                .eq(RsvScheduleRule::getTenantNo, BeautyTenant.NO).eq(RsvScheduleRule::getEntityNo, entity)
                .eq(RsvScheduleRule::getStoreNo, store).eq(RsvScheduleRule::getRuleNo, exceptionNo)
                .in(RsvScheduleRule::getRuleType, RsvScheduleRule.LEAVE, RsvScheduleRule.CLOSED)));
    }

    private List<RsvResource> resources(String entity, String store) {
        return db.read(() -> resources.selectAllOfStore(BeautyTenant.NO, entity, store));
    }

    /** 请假的资源号 → 人员号。 */
    private Map<String, String> people(String entity, Collection<RsvScheduleRule> exceptions) {
        var numbers = exceptions.stream().map(RsvScheduleRule::getResourceNo).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return numbers.isEmpty() ? Map.of() : db.read(() -> resources.selectList(Wrappers.<RsvResource>lambdaQuery()
                        .eq(RsvResource::getTenantNo, BeautyTenant.NO).eq(RsvResource::getEntityNo, entity)
                        .in(RsvResource::getResourceNo, numbers))).stream()
                .collect(Collectors.toMap(RsvResource::getResourceNo, RsvResource::getPersonnelNo));
    }

    private static RsvScheduleRule rule(String timezone, String resourceNo, LocalDate startDate, LocalDate endDate,
            String start, String end) {
        var rule = new RsvScheduleRule();
        rule.setRuleType(resourceNo == null ? RsvScheduleRule.CLOSED : RsvScheduleRule.LEAVE);
        rule.setResourceNo(resourceNo);
        rule.setTimezone(timezone);
        rule.setValidFrom(startDate);
        rule.setValidTo(endDate);
        rule.setStartMinute(minute(start));
        rule.setEndMinute(minute(end));
        rule.setEndDayOffset(rule.getEndMinute() > rule.getStartMinute() ? 0 : 1);
        return rule;
    }

    private static ScheduleExceptionVO view(RsvScheduleRule rule, String personnelNo) {
        return new ScheduleExceptionVO(rule.getRuleNo(), personnelNo, rule.getValidFrom(), rule.getValidTo(),
                time(rule.getStartMinute()), time(rule.getEndMinute()), rule.getTimezone(), rule.getReason());
    }

    private static AffectedAppointmentVO view(HeldSpanRow span, String cause) {
        return new AffectedAppointmentVO(span.appointmentNo(), span.workOrderNo(), span.status(),
                instant(span.appointmentStartAt()), instant(span.appointmentEndAt()), span.personnelNo(), cause);
    }

    private static int minute(String time) {
        return LocalTime.parse(time).toSecondOfDay() / 60;
    }

    private static String time(int minute) {
        return LocalTime.ofSecondOfDay(minute * 60L).toString();
    }

    private static Instant instant(LocalDateTime utc) {
        return utc.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }
}

package ai.neargo.shop.merchant.booking.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.merchant.booking.policy.ResourceOccupationGuard;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.merchant.booking.mapper.BookingReadTables;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.PlatformWritePrerequisites;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.merchant.dto.ResourceCommandScopeRow;
import ai.neargo.shop.merchant.dto.SaveScheduleRuleReq;
import ai.neargo.shop.merchant.dto.ScheduleQuery;
import ai.neargo.shop.merchant.dto.ScheduleRuleVO;
import ai.neargo.shop.merchant.dto.ScheduleVO;
import ai.neargo.shop.merchant.entity.MchPersonnelStore;
import ai.neargo.shop.merchant.booking.entity.MchResource;
import ai.neargo.shop.merchant.booking.entity.MchScheduleChangeLog;
import ai.neargo.shop.merchant.booking.entity.MchScheduleRule;
import ai.neargo.shop.merchant.mapper.MerchantMappers;
import ai.neargo.shop.merchant.service.ScheduleService;
import ai.neargo.shop.spi.schedule.ScheduleWindowsPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Short owner transactions lock personnel before resources and validate the full finite rule before commit. */
@Service
public class ScheduleServiceImpl implements ScheduleService {
    private final ResourceOccupationGuard occupations;
    private final ai.neargo.shop.merchant.booking.mapper.BookingMappers.ResourceMapper resources;
    private final MerchantMappers.PersonnelMapper people;
    private final MerchantMappers.PersonnelStoreMapper assignments;
    private final ai.neargo.shop.merchant.booking.mapper.BookingMappers.ScheduleRuleMapper rules;
    private final ai.neargo.shop.merchant.booking.mapper.BookingMappers.ScheduleChangeLogMapper changes;
    private final MerchantMappers.MchStoreMapper stores;
    private final ScheduleWindowsPort windows;
    private final RequestIdempotencyPort idempotency;
    private final ObjectMapper json;
    private final DataSource source;
    private final PlatformWritePrerequisites writePrerequisites;
    private final TransactionTemplate writes;
    private final TransactionTemplate reads;
    @Autowired(required = false)
    private RsvResourceCreateStore reservationWrites;
    @Autowired
    @Qualifier("dataSource")
    private DataSource primary;

    public ScheduleServiceImpl(ResourceOccupationGuard occupations, ai.neargo.shop.merchant.booking.mapper.BookingMappers.ResourceMapper resources, MerchantMappers.PersonnelMapper people,
            MerchantMappers.PersonnelStoreMapper assignments, ai.neargo.shop.merchant.booking.mapper.BookingMappers.ScheduleRuleMapper rules,
            ai.neargo.shop.merchant.booking.mapper.BookingMappers.ScheduleChangeLogMapper changes, MerchantMappers.MchStoreMapper stores,
            ScheduleWindowsPort windows, RequestIdempotencyPort idempotency, ObjectMapper json,
            @Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) DataSource source,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            ObjectProvider<PlatformWritePrerequisites> writePrerequisites) {
        this.occupations = occupations;
        this.resources = resources;
        this.people = people;
        this.assignments = assignments;
        this.rules = rules;
        this.changes = changes;
        this.stores = stores;
        this.windows = windows;
        this.idempotency = idempotency;
        this.json = json;
        this.source = source;
        this.writePrerequisites = writePrerequisites.getIfAvailable(PlatformWritePrerequisites::new);
        writes = new TransactionTemplate(manager);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        reads = new TransactionTemplate(manager);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        reads.setReadOnly(true);
    }

    @Override
    public ScheduleVO listSchedules(String entity, String store, String actor, ScheduleQuery query) {
        identity(entity, store, actor);
        if (query == null) { throw BizException.of(ErrorCode.BAD_REQUEST); }
        return DataScopeContext.executeWithoutScope(() -> reads.execute(status -> BookingReadTables.read(() -> {
            var scope = scope(entity, store);
            var revisions = new LinkedHashMap<String, Long>();
            for (String no : query.resourceNos().stream().sorted().toList()) {
                revisions.put(no, resource(scope, no, false, false).getVersion());
            }
            var rows = rules.selectList(Wrappers.<MchScheduleRule>lambdaQuery()
                    .eq(MchScheduleRule::getTenantNo, "MAIN").eq(MchScheduleRule::getEntityNo, entity)
                    .eq(MchScheduleRule::getStoreNo, store).eq(MchScheduleRule::getStatus, "ACTIVE")
                    .in(MchScheduleRule::getResourceNo, query.resourceNos())
                    .le(MchScheduleRule::getValidFrom, query.to().toLocalDate().plusDays(2))
                    .and(q -> q.isNull(MchScheduleRule::getValidTo)
                        .or().ge(MchScheduleRule::getValidTo, query.from().toLocalDate().minusDays(2)))
                    .orderByAsc(MchScheduleRule::getResourceNo, MchScheduleRule::getRuleNo).last("LIMIT 10001"));
            if (rows.size() > 10000) { throw BizException.of(ErrorCode.CONFLICT); }
            return new ScheduleVO(query.from(), query.to(), revisions, rows.stream().map(this::view).toList(),
                    expanded(entity, store, query.resourceNos(), query.from().toInstant(), query.to().toInstant()));
        })));
    }

    @Override
    public ScheduleRuleVO saveScheduleRule(String entity, String store, String actor,
            SaveScheduleRuleReq request, String key) {
        identity(entity, store, actor);
        if (request == null) { throw BizException.of(ErrorCode.BAD_REQUEST); }
        String replayKey = IdempotencyScope.requireKey(key);
        String endpoint = IdempotencyScope.endpoint("SCHEDULE", "SAVE", entity, store);
        String hash = IdempotencyScope.requestHash(json.writeValueAsString(request));
        try {
            if (reservationWrites != null) {
                return DataScopeContext.executeWithoutScope(() -> reservationWrites.write(() -> {
                    var scope = scope(entity, store);
                    writePrerequisites.require(primary);
                    return idempotency.execute(replayKey, endpoint, actor, hash, ScheduleRuleVO.class,
                            () -> saveReservationRule(scope, request, actor));
                }));
            }
            return DataScopeContext.executeWithoutScope(() -> writes.execute(status -> {
                var scope = scope(entity, store);
                writePrerequisites.require(source);
                return idempotency.execute(replayKey, endpoint, actor, hash, ScheduleRuleVO.class, () -> {
                    boolean active = "ACTIVE".equals(request.status());
                    var resource = resource(scope, request.resourceNo(), true, active);
                    if (resource.getVersion().longValue() != request.expectedRevision()) {
                        throw BizException.of(ErrorCode.CONFLICT);
                    }
                    fence(scope, resource);
                    MchScheduleRule old = null;
                    if (request.ruleNo() != null) {
                        old = rules.selectOne(Wrappers.<MchScheduleRule>lambdaQuery()
                                .eq(MchScheduleRule::getTenantNo, "MAIN").eq(MchScheduleRule::getEntityNo, entity)
                                .eq(MchScheduleRule::getStoreNo, store)
                                .eq(MchScheduleRule::getResourceNo, resource.getResourceNo())
                                .eq(MchScheduleRule::getRuleNo, request.ruleNo())
                                .eq(MchScheduleRule::getStatus, "ACTIVE"));
                        if (old == null || !request.ruleNo().equals(old.getRuleNo())) {
                            throw BizException.of(ErrorCode.NOT_FOUND);
                        }
                        old.setStatus("INACTIVE");
                        one(rules.updateById(old));
                    }
                    String ruleNo = old == null ? null : old.getRuleNo();
                    if (active) {
                        var row = newRule(scope, request, actor);
                        one(rules.insert(row));
                        ruleNo = row.getRuleNo();
                        long count = rules.selectCount(Wrappers.<MchScheduleRule>lambdaQuery()
                                .eq(MchScheduleRule::getTenantNo, "MAIN").eq(MchScheduleRule::getEntityNo, entity)
                                .eq(MchScheduleRule::getResourceNo, resource.getResourceNo())
                                .eq(MchScheduleRule::getStatus, "ACTIVE"));
                        if (count > 200) { throw BizException.of(ErrorCode.CONFLICT); }
                        validateEntireRule(entity, store, request, ruleNo, false);
                    }
                    one(resources.advanceScheduleRevision(entity, resource.getResourceNo(), request.expectedRevision(),
                            actor, now()));
                    var change = new MchScheduleChangeLog();
                    change.setTenantNo("MAIN");
                    change.setEntityNo(entity);
                    change.setChangeNo(BizKey.next("MSC"));
                    change.setResourceNo(resource.getResourceNo());
                    change.setSourceRef(ruleNo);
                    change.setBeforeRevision(request.expectedRevision());
                    change.setAfterRevision(request.expectedRevision() + 1);
                    change.setAffectedRefs("[]");
                    change.setReason(request.reason());
                    change.setCreatedBy(actor);
                    change.setUpdatedBy(actor);
                    one(changes.insert(change));
                    return new ScheduleRuleVO(ruleNo, resource.getResourceNo(), request.expectedRevision() + 1,
                            request.status());
                });
            }));
        } catch (DuplicateKeyException | ConcurrencyFailureException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private ScheduleRuleVO saveReservationRule(ResourceCommandScopeRow scope, SaveScheduleRuleReq request,
            String actor) {
        // The split schema has a 255-character reason column.
        if (request.reason().codePointCount(0, request.reason().length()) > 255 || request.timezone().length() > 32) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        boolean active = "ACTIVE".equals(request.status());
        var observed = BookingReadTables.read(() -> resource(scope, request.resourceNo(), false, active));
        if ("STAFF".equals(observed.getResourceType())) {
            var person = people.lockScopedPersonnel(scope, observed.getPersonnelNo());
            if (person == null || !observed.getPersonnelNo().equals(person.getPersonnelNo())
                    || (active && !"ACTIVE".equals(person.getStatus()))) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            // Recheck the store assignment after acquiring the same personnel lock as employment writers.
            BookingReadTables.read(() -> resource(scope, request.resourceNo(), false, active));
        }
        var row = reservationWrites.lockScheduleResource(scope.entityNo(), scope.storeNo(), request.resourceNo());
        if (row == null || !request.resourceNo().equals(row.getResourceNo())
                || !observed.getResourceType().equals(row.getResourceType())
                || !Objects.equals(observed.getPersonnelNo(), row.getPersonnelNo())
                || row.getVersion().longValue() != request.expectedRevision()
                || (active && !"ACTIVE".equals(row.getStatus()))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        // 改班只改工作窗口、不动已有预约：已结束的预约不再拦；未来预约须仍落在新班表内（见 TDD 本机联调修复 §2.1）
        var at = now();
        reservationWrites.requireNoScheduleWork(row, at);
        var booked = reservationWrites.futureBookingUnits(row, scope.storeNo(), at);
        String ruleNo = request.ruleNo();
        if (ruleNo != null && reservationWrites.retireWeeklyRule(scope.entityNo(), scope.storeNo(),
                row.getResourceNo(), ruleNo, request.reason(), actor) != 1) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        if (active) {
            var rule = newRule(scope, request, actor);
            one(reservationWrites.insertWeeklyRule(rule, request.reason()));
            ruleNo = rule.getRuleNo();
            if (reservationWrites.countActiveWeeklyRules(scope.entityNo(), row.getResourceNo()) > 200) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            validateEntireRule(scope.entityNo(), scope.storeNo(), request, ruleNo, true);
        }
        requireBookingsInside(scope, row.getResourceNo(), booked);
        one(reservationWrites.advanceRevision(scope.entityNo(), row.getResourceNo(), request.expectedRevision(),
                actor));
        return new ScheduleRuleVO(ruleNo, row.getResourceNo(), request.expectedRevision() + 1, request.status());
    }

    /** Future bookings keep their time; the edited schedule must still cover every one of them. */
    private void requireBookingsInside(ResourceCommandScopeRow scope, String resource,
            List<RsvResourceCreateStore.BookedUnit> booked) {
        if (booked.isEmpty()) { return; }
        var known = booked.stream().filter(u -> u.startAt() != null && u.endAt() != null).toList();
        var windowsAfter = new java.util.ArrayList<ScheduleWindowsPort.Window>();
        if (!known.isEmpty()) {
            Instant cursor = known.stream().map(RsvResourceCreateStore.BookedUnit::startAt).min(LocalDateTime::compareTo)
                    .orElseThrow().toInstant(ZoneOffset.UTC);
            Instant until = known.stream().map(RsvResourceCreateStore.BookedUnit::endAt).max(LocalDateTime::compareTo)
                    .orElseThrow().toInstant(ZoneOffset.UTC);
            while (cursor.isBefore(until)) {
                Instant next = cursor.plus(31, ChronoUnit.DAYS);
                if (next.isAfter(until)) { next = until; }
                var query = new ScheduleWindowsPort.Query("MAIN", scope.entityNo(), scope.storeNo(), Set.of(resource),
                        cursor, next);
                try {
                    windowsAfter.addAll(reservationWrites.currentWindows(query, resource));
                } catch (IllegalStateException invalid) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
                cursor = next;
            }
        }
        var outside = ScheduleBookingCoverage.outside(booked, windowsAfter);
        if (!outside.isEmpty()) { throw BizException.of(ErrorCode.SCHEDULE_BOOKINGS_OUTSIDE, outside.size()); }
    }

    private MchScheduleRule newRule(ResourceCommandScopeRow scope, SaveScheduleRuleReq request, String actor) {
        var row = new MchScheduleRule();
        row.setTenantNo(scope.tenantNo());
        row.setEntityNo(scope.entityNo());
        row.setStoreNo(scope.storeNo());
        row.setResourceNo(request.resourceNo());
        row.setRuleNo(BizKey.next("MSR"));
        row.setTimezone(request.timezone());
        row.setWeekdayMask(request.weekdayMask());
        row.setStartMinute(request.startMinute());
        row.setEndMinute(request.endMinute());
        row.setEndDayOffset(request.endDayOffset());
        row.setValidFrom(request.validFrom());
        row.setValidTo(request.validTo());
        row.setStatus("ACTIVE");
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        return row;
    }

    private MchResource resource(ResourceCommandScopeRow scope, String no, boolean lock, boolean active) {
        var row = resources.selectScopedResource(scope, no);
        if (row == null || !no.equals(row.getResourceNo())) { throw BizException.of(ErrorCode.NOT_FOUND); }
        if ("STAFF".equals(row.getResourceType())) {
            // 人员在平台库：只读校验，不在交易事务里跨库加锁；仲裁靠下面交易库资源根行的锁（T13）。
            var person = people.selectScopedPersonnel(scope, row.getPersonnelNo());
            if (person == null || !row.getPersonnelNo().equals(person.getPersonnelNo())) {
                throw BizException.of(ErrorCode.NOT_FOUND);
            }
            long assigned = assignments.selectCount(Wrappers.<MchPersonnelStore>lambdaQuery()
                    .eq(MchPersonnelStore::getTenantNo, "MAIN").eq(MchPersonnelStore::getEntityNo, scope.entityNo())
                    .eq(MchPersonnelStore::getPersonnelNo, person.getPersonnelNo())
                    .eq(MchPersonnelStore::getStoreNo, scope.storeNo()));
            if (assigned == 0) { throw BizException.of(ErrorCode.NOT_FOUND); }
            if (active && !"ACTIVE".equals(person.getStatus())) { throw BizException.of(ErrorCode.CONFLICT); }
        }
        if (lock) {
            var fresh = resources.lockScopedResource(scope, no);
            if (fresh == null || !no.equals(fresh.getResourceNo())
                    || !Objects.equals(row.getPersonnelNo(), fresh.getPersonnelNo())
                    || !row.getResourceType().equals(fresh.getResourceType())) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            row = fresh;
        }
        if (active && !"ACTIVE".equals(row.getStatus())) { throw BizException.of(ErrorCode.CONFLICT); }
        return row;
    }
    private void fence(ResourceCommandScopeRow scope, MchResource resource) {
        String entity = scope.entityNo();
        occupations.requireNoWork(scope, resource.getResourceNo());
        if (resource.getOpenOccupationNo() != null || people.countPendingMaintenance(entity) > 0
                || people.countResourceWork(entity, resource.getResourceNo()) > 0) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }
    private void validateEntireRule(String entity, String store, SaveScheduleRuleReq request, String ruleNo,
            boolean reservationWrite) {
        Instant cursor = request.validFrom().atStartOfDay().toInstant(ZoneOffset.UTC).minus(2, ChronoUnit.DAYS);
        Instant until = request.validTo().plusDays(3).atStartOfDay().toInstant(ZoneOffset.UTC);
        boolean represented = false;
        while (cursor.isBefore(until)) {
            Instant next = cursor.plus(31, ChronoUnit.DAYS);
            if (next.isAfter(until)) { next = until; }
            List<ScheduleWindowsPort.Window> batch;
            if (reservationWrite) {
                var query = new ScheduleWindowsPort.Query("MAIN", entity, store, Set.of(request.resourceNo()),
                        cursor, next);
                try {
                    batch = reservationWrites.currentWindows(query, request.resourceNo());
                } catch (IllegalStateException invalid) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
            } else {
                batch = expanded(entity, store, Set.of(request.resourceNo()), cursor, next);
            }
            represented |= batch.stream().anyMatch(window -> window.ruleNos().contains(ruleNo));
            cursor = next;
        }
        if (!represented) { throw BizException.of(ErrorCode.CONFLICT); }
    }
    private List<ScheduleWindowsPort.Window> expanded(String entity, String store, Set<String> nos,
            Instant from, Instant to) {
        try { return windows.getBatch(new ScheduleWindowsPort.Query("MAIN", entity, store, nos, from, to)); }
        catch (IllegalStateException invalid) { throw BizException.of(ErrorCode.CONFLICT); }
    }
    private ScheduleVO.Rule view(MchScheduleRule row) {
        return new ScheduleVO.Rule(row.getRuleNo(), row.getResourceNo(), row.getTimezone(), row.getWeekdayMask(),
                row.getStartMinute(), row.getEndMinute(), row.getEndDayOffset(), row.getValidFrom(), row.getValidTo(),
                row.getStatus());
    }
    private ResourceCommandScopeRow scope(String entity, String store) {
        // 平台的主体、门店只读一次校验，不跨库加锁（TDD-零售域对齐门店交易库 §2.4 T13）。
        var scope = stores.selectActiveScope("MAIN", entity, store);
        if (scope == null || !entity.equals(scope.entityNo()) || !store.equals(scope.storeNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return scope;
    }
    private void identity(String entity, String store, String actor) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Schedule maintenance must start outside a caller transaction");
        }
        reference(entity, 32);
        reference(store, 32);
        reference(actor, 64);
    }
    private void reference(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max || !value.equals(value.trim())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }
    private void one(int count) { if (count != 1) { throw BizException.of(ErrorCode.CONFLICT); } }
    private LocalDateTime now() { return LocalDateTime.now(ZoneOffset.UTC); }
}

package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.config.ModuleDataSources;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.CreatePolicyReq;
import ai.neargo.shop.food.dto.GetPolicyQuery;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.dto.SaveCalendarReq;
import ai.neargo.shop.food.dto.SaveTradingOptionsReq;
import ai.neargo.shop.food.dto.ServiceCalendarDaysVO;
import ai.neargo.shop.food.dto.StoreOperationPolicyResultVO;
import ai.neargo.shop.food.dto.StoreSeatingOptions;
import ai.neargo.shop.food.dto.StoreTradingOptions;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbServiceCalendar;
import ai.neargo.shop.food.entity.FnbStorePolicy;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ServiceCalendarMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StorePolicyMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.policy.ServiceCalendarPolicy;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.support.ReleasingIdempotency;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.food.ServiceCalendarSaved;
import ai.neargo.shop.spi.food.StorePolicyPublished;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Conditional;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Serializes immutable policy publication, including the first publication's empty InnoDB key range. */
@Service
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
public class StoreOperationServiceImpl implements StoreOperationService {
    private static final String POLICY_PREFIX = "FPOL";
    private static final String ACTION_PREFIX = "FACT";
    private final StorePolicyMapper policies;
    private final ServiceCalendarMapper calendars;
    private final OperationReceiptMapper actions;
    private final RequestIdempotencyPort idempotency;
    private final OutboxPublisher publisher;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;
    private final Clock clock;

    /** Reuses the platform primary transaction and its existing idempotency/outbox implementations. */
    @Autowired
    public StoreOperationServiceImpl(StorePolicyMapper policies, OperationReceiptMapper actions,
            ServiceCalendarMapper calendars,
            RequestIdempotencyPort idempotency, @Qualifier("foodOutboxPublisher") OutboxPublisher publisher,
            ObjectMapper json, @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        this(policies, actions, calendars, idempotency, publisher, json, manager, Clock.systemUTC());
    }

    /** Explicit clock keeps reads deterministic; publication effective time always comes from the typed request. */
    public StoreOperationServiceImpl(StorePolicyMapper policies, OperationReceiptMapper actions,
            ServiceCalendarMapper calendars,
            RequestIdempotencyPort idempotency, OutboxPublisher publisher, ObjectMapper json,
            PlatformTransactionManager manager, Clock clock) {
        this.policies = policies;
        this.calendars = calendars;
        this.actions = actions;
        this.idempotency = ReleasingIdempotency.wrap(idempotency);
        this.publisher = publisher;
        this.json = json;
        this.clock = clock;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
    }

    /** Returns the first receipt on replay, without external RPC, write retries, or fallback. */
    @Override
    public OperationVO createPolicy(String entityNo, String storeNo, String actorNo,
            CreatePolicyReq req, String key) {
        if (blank(entityNo) || entityNo.length() > 32 || blank(storeNo) || storeNo.length() > 32
                || blank(actorNo) || actorNo.length() > 32) throw BizException.of(ErrorCode.FORBIDDEN);
        if (blank(key) || key.length() > 128) throw BizException.of(ErrorCode.BAD_REQUEST);
        validate(req);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Policy publication cannot join an existing transaction");
        }
        String scope = FoodCommandFingerprint.scope("CREATE_POLICY", entityNo, storeNo);
        String hash = FoodCommandFingerprint.policy(req);
        try {
            return idempotency.execute(key, scope, actorNo, hash, OperationVO.class,
                    () -> transaction.execute(status -> publish(entityNo, storeNo, actorNo, req,
                            FoodCommandFingerprint.hash(scope, key))));
        } catch (ConcurrencyFailureException | DuplicateKeyException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    @Override
    public OperationVO saveTradingOptions(String entityNo, String storeNo, String actorNo,
            SaveTradingOptionsReq req, String key) {
        if (blank(entityNo) || entityNo.length() > 32 || blank(storeNo) || storeNo.length() > 32
                || blank(actorNo) || actorNo.length() > 32) throw BizException.of(ErrorCode.FORBIDDEN);
        if (blank(key) || key.length() > 128 || req == null || req.version() == null || req.prepayDineIn() == null
                || req.postpayDeferRetailOrder() == null || req.prepayDiningMinutes() == null
                || req.prepayDiningMinutes() < 1 || req.prepayDiningMinutes() > 1440) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Trading options cannot join an existing transaction");
        }
        String scope = FoodCommandFingerprint.scope("SAVE_TRADING_OPTIONS", entityNo, storeNo);
        String hash = FoodCommandFingerprint.hash("trading-options:v1", req.prepayDineIn().toString(),
                req.prepayDiningMinutes().toString(), req.postpayDeferRetailOrder().toString(),
                req.version().toString());
        try {
            return idempotency.execute(key, scope, actorNo, hash, OperationVO.class,
                    () -> transaction.execute(status -> switchTrading(entityNo, storeNo, actorNo, req,
                            FoodCommandFingerprint.hash(scope, key))));
        } catch (ConcurrencyFailureException | DuplicateKeyException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private OperationVO switchTrading(String entityNo, String storeNo, String actorNo, SaveTradingOptionsReq req,
            String requestNo) {
        var head = policies.lockCurrent(entityNo, storeNo);
        if (head == null) throw BizException.of(ErrorCode.NOT_FOUND);
        long version = head.getVersion();
        if (version == Long.MAX_VALUE || req.version() != version) throw BizException.of(ErrorCode.CONFLICT);
        var capabilities = new ArrayList<>(capabilities(head).stream()
                .filter(name -> !StoreTradingOptions.owns(name)).toList());
        capabilities.addAll(StoreTradingOptions.write(req.prepayDineIn(), req.prepayDiningMinutes(),
                req.postpayDeferRetailOrder()));
        if (policies.update(null, Wrappers.<FnbStorePolicy>lambdaUpdate()
                .eq(FnbStorePolicy::getId, head.getId())
                .eq(FnbStorePolicy::getVersion, version)
                .set(FnbStorePolicy::getCapabilities, json.writeValueAsString(capabilities))
                .set(FnbStorePolicy::getUpdatedBy, actorNo)
                .set(FnbStorePolicy::getVersion, version + 1)) != 1) throw BizException.of(ErrorCode.CONFLICT);
        return published(head, version, "TRADING_OPTIONS", actorNo, requestNo,
                clock.instant().truncatedTo(ChronoUnit.MILLIS));
    }

    private List<String> capabilities(FnbStorePolicy row) {
        var names = new ArrayList<String>();
        json.readTree(row.getCapabilities()).forEach(item -> names.add(item.asString()));
        return names;
    }

    @Override
    public OperationVO saveCalendar(String entityNo, String storeNo, LocalDate date, String actorNo,
            SaveCalendarReq req, String key) {
        if (blank(entityNo) || entityNo.length() > 32 || blank(storeNo) || storeNo.length() > 32
                || blank(actorNo) || actorNo.length() > 32) throw BizException.of(ErrorCode.FORBIDDEN);
        if (blank(key) || key.length() > 128 || date == null || date.getYear() < 1000 || date.getYear() > 9999
                || req == null || req.version() == null || req.version() < 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var intervals = ServiceCalendarPolicy.normalize(req.mode(), req.intervals());
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Calendar save cannot join an existing transaction");
        }
        String scope = FoodCommandFingerprint.scope("SAVE_CALENDAR", entityNo, storeNo);
        String hash = FoodCommandFingerprint.calendar(date, req, intervals);
        try {
            return idempotency.execute(key, scope, actorNo, hash, OperationVO.class,
                    () -> transaction.execute(status -> saveDay(entityNo, storeNo, date, actorNo, req, intervals,
                            FoodCommandFingerprint.hash(scope, key))));
        } catch (ConcurrencyFailureException | DuplicateKeyException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    @Override
    public ServiceCalendarDaysVO calendar(String entityNo, String storeNo) {
        var policy = getPolicy(entityNo, storeNo, null);
        var today = ServiceCalendarPolicy.businessDate(clock.instant(), policy);
        var rows = DataScopeContext.executeWithoutScope(() -> calendars.selectList(
                Wrappers.<FnbServiceCalendar>lambdaQuery()
                        .eq(FnbServiceCalendar::getEntityNo, entityNo).eq(FnbServiceCalendar::getStoreNo, storeNo)
                        .ge(FnbServiceCalendar::getLocalDate, today).orderByAsc(FnbServiceCalendar::getLocalDate)));
        return new ServiceCalendarDaysVO(today, rows.stream().map(row -> new ServiceCalendarDaysVO.Day(
                row.getLocalDate(), row.getMode(), intervals(row), row.getVersion())).toList());
    }

    private List<String> intervals(FnbServiceCalendar row) {
        var values = new ArrayList<String>();
        json.readTree(row.getIntervals()).forEach(item -> values.add(item.asString()));
        return values;
    }

    @Override
    public OperationVO removeCalendar(String entityNo, String storeNo, LocalDate date, String actorNo, Long version,
            String key) {
        if (blank(entityNo) || entityNo.length() > 32 || blank(storeNo) || storeNo.length() > 32
                || blank(actorNo) || actorNo.length() > 32) throw BizException.of(ErrorCode.FORBIDDEN);
        if (blank(key) || key.length() > 128 || date == null || version == null || version < 1) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Calendar removal cannot join an existing transaction");
        }
        String scope = FoodCommandFingerprint.scope("REMOVE_CALENDAR", entityNo, storeNo);
        String hash = FoodCommandFingerprint.hash("calendar-remove:v1", date.toString(), version.toString());
        try {
            return idempotency.execute(key, scope, actorNo, hash, OperationVO.class,
                    () -> transaction.execute(status -> removeDay(entityNo, storeNo, date, actorNo, version,
                            FoodCommandFingerprint.hash(scope, key))));
        } catch (ConcurrencyFailureException | DuplicateKeyException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private OperationVO removeDay(String entityNo, String storeNo, LocalDate date, String actorNo, long version,
            String requestNo) {
        if (policies.lockCurrent(entityNo, storeNo) == null) throw BizException.of(ErrorCode.NOT_FOUND);
        var row = lockDay(entityNo, storeNo, date);
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (row.getVersion() != version || calendars.remove(row.getId(), version) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return recorded(row, "REMOVE_CALENDAR", "REGULAR", version + 1, 0, actorNo, requestNo, fingerprint(row),
                null);
    }

    private FnbServiceCalendar lockDay(String entityNo, String storeNo, LocalDate date) {
        return calendars.selectList(Wrappers.<FnbServiceCalendar>lambdaQuery()
                .eq(FnbServiceCalendar::getEntityNo, entityNo).eq(FnbServiceCalendar::getStoreNo, storeNo)
                .eq(FnbServiceCalendar::getLocalDate, date).last("LIMIT 1 FOR UPDATE"))
                .stream().findFirst().orElse(null);
    }

    private static String fingerprint(FnbServiceCalendar row) {
        return FoodCommandFingerprint.hash(row.getMode(), row.getIntervals(), row.getPolicyNo(),
                row.getVersion().toString());
    }

    private OperationVO saveDay(String entityNo, String storeNo, LocalDate date, String actorNo,
            SaveCalendarReq req, List<String> intervals, String requestNo) {
        var policy = policies.lockCurrent(entityNo, storeNo);
        if (policy == null) throw BizException.of(ErrorCode.NOT_FOUND);
        var saved = lockDay(entityNo, storeNo, date);
        var row = saved == null ? new FnbServiceCalendar() : saved;
        long oldVersion = saved == null ? 0 : row.getVersion();
        if (req.version() != oldVersion || oldVersion == Long.MAX_VALUE) throw BizException.of(ErrorCode.CONFLICT);
        String before = saved == null ? null : fingerprint(row);
        row.setMode(req.mode());
        row.setIntervals(json.writeValueAsString(intervals));
        row.setPolicyNo(policy.getPolicyNo());
        if (saved == null) {
            row.setEntityNo(entityNo);
            row.setStoreNo(storeNo);
            row.setLocalDate(date);
            row.setCalendarNo(BizKey.next("FCAL"));
            row.setVersion(1L);
            calendars.insert(row);
        } else if (calendars.updateById(row) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return recorded(row, "SAVE_CALENDAR", row.getMode(), row.getVersion(), row.getVersion(), actorNo, requestNo,
                before, fingerprint(row));
    }

    /** 留痕并发事件；{@code eventVersion} 只往上走，{@code version} 是下次改那天要带的版本。 */
    private OperationVO recorded(FnbServiceCalendar row, String action, String mode, long eventVersion, long version,
            String actorNo, String requestNo, String before, String after) {
        var audit = new FnbOperationReceipt();
        audit.setEntityNo(row.getEntityNo());
        audit.setStoreNo(row.getStoreNo());
        audit.setOperationNo(BizKey.next(ACTION_PREFIX));
        audit.setObjectType("SERVICE_CALENDAR");
        audit.setObjectNo(row.getCalendarNo());
        audit.setAction(action);
        audit.setOperatorNo(actorNo);
        audit.setRequestNo(requestNo);
        audit.setRequestHash(before);
        audit.setResultHash(after);
        actions.insert(audit);
        publisher.publish(new ServiceCalendarSaved(row.getEntityNo(), row.getStoreNo(), row.getCalendarNo(),
                        row.getLocalDate(), mode, eventVersion, audit.getOperationNo()),
                new PublishOptions("FOOD_CALENDAR:" + FoodCommandFingerprint.hash(row.getEntityNo(), row.getStoreNo(),
                        row.getLocalDate().toString()), 1));
        return new OperationVO(audit.getOperationNo(), "SUCCEEDED", version, row.getCalendarNo());
    }

    private OperationVO publish(String entityNo, String storeNo, String actorNo, CreatePolicyReq req,
            String requestNo) {
        // 每店每行业一行，改策略即原地更新、立即生效（TDD §2.5，不保留历史）；版本号做乐观锁。
        var head = policies.lockCurrent(entityNo, storeNo);
        long version = head == null ? 0 : head.getVersion();
        if (version == Long.MAX_VALUE || req.version() != version) throw BizException.of(ErrorCode.CONFLICT);
        // 归平台的开关商家改不了：原来有的保留；带回来的只能是已经打开的。
        var kept = head == null ? List.<String>of()
                : capabilities(head).stream().filter(name -> !StoreSeatingOptions.owns(name)).toList();
        var seating = new ArrayList<>(req.capabilities().stream().filter(StoreSeatingOptions::owns).distinct().toList());
        // 没带预约留桌时长的保留原来的：还不认识这一项的端存设定时，不把它冲掉
        if (head != null && seating.stream().noneMatch(StoreSeatingOptions::holds))
            capabilities(head).stream().filter(StoreSeatingOptions::holds).forEach(seating::add);
        if (!kept.containsAll(req.capabilities().stream().filter(StoreTradingOptions::owns).toList()))
            throw BizException.of(ErrorCode.FORBIDDEN);
        String capabilities = json.writeValueAsString(Stream.concat(seating.stream(), kept.stream()).toList());
        var policy = head == null ? new FnbStorePolicy() : head;
        if (head == null) {
            // 新库唯一键含可空的 tenant_no，必须显式写 MAIN（TDD §2.5）。
            policy.setTenantNo("MAIN");
            policy.setEntityNo(entityNo);
            policy.setStoreNo(storeNo);
            policy.setPolicyNo(BizKey.next(POLICY_PREFIX));
            policy.setIndustryCode(FnbStorePolicy.INDUSTRY);
        }
        policy.setTimezone(req.timezone());
        policy.setCutoverMinute(req.cutoverMinute());
        policy.setPayPolicy(req.payPolicy());
        policy.setCapabilities(capabilities);
        policy.setStatus(FnbStorePolicy.ACTIVE);
        if (head == null) {
            policy.setVersion(1L);
            policies.insert(policy);
        } else if (policies.update(
                        null,
                        Wrappers.<FnbStorePolicy>lambdaUpdate()
                                .eq(FnbStorePolicy::getId, head.getId())
                                .eq(FnbStorePolicy::getVersion, version)
                                .set(FnbStorePolicy::getTimezone, req.timezone())
                                .set(FnbStorePolicy::getCutoverMinute, req.cutoverMinute())
                                .set(FnbStorePolicy::getPayPolicy, req.payPolicy())
                                .set(FnbStorePolicy::getCapabilities, capabilities)
                                .set(FnbStorePolicy::getStatus, FnbStorePolicy.ACTIVE)
                                .set(FnbStorePolicy::getUpdatedBy, actorNo)
                                .set(FnbStorePolicy::getVersion, version + 1))
                != 1) throw BizException.of(ErrorCode.CONFLICT);
        return published(policy, version, "PUBLISH", actorNo, requestNo, req.effectiveFrom());
    }

    /** 留痕并发事件；{@code before} 是改之前的版本，0 表示第一次设定。 */
    private OperationVO published(FnbStorePolicy policy, long before, String action, String actorNo,
            String requestNo, Instant effectiveFrom) {
        long version = before + 1;
        var audit = new FnbOperationReceipt();
        audit.setEntityNo(policy.getEntityNo());
        audit.setStoreNo(policy.getStoreNo());
        audit.setOperationNo(BizKey.next(ACTION_PREFIX));
        audit.setObjectType("STORE_POLICY");
        audit.setObjectNo(policy.getPolicyNo());
        audit.setAction(action);
        audit.setOperatorNo(actorNo);
        audit.setRequestNo(requestNo);
        audit.setRequestHash(before == 0 ? null : policy.getPolicyNo() + ":" + before);
        audit.setResultHash(policy.getPolicyNo() + ":" + version);
        actions.insert(audit);
        publisher.publish(new StorePolicyPublished(policy.getEntityNo(), policy.getStoreNo(), policy.getPolicyNo(),
                        version, effectiveFrom, audit.getOperationNo()),
                new PublishOptions("FOOD_POLICY:"
                        + FoodCommandFingerprint.hash(policy.getEntityNo(), policy.getStoreNo()), 1));
        return new OperationVO(audit.getOperationNo(), "SUCCEEDED", version, policy.getPolicyNo());
    }

    private void validate(CreatePolicyReq req) {
        if (req == null || blank(req.timezone()) || req.timezone().length() > 64
                || req.cutoverMinute() == null || req.cutoverMinute() < 0 || req.cutoverMinute() > 1439
                || req.effectiveFrom() == null || req.effectiveFrom().getNano() % 1_000_000 != 0
                || !("PREPAY".equals(req.payPolicy()) || "POSTPAY".equals(req.payPolicy()))
                || req.version() == null || req.version() < 0 || req.capabilities() == null) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        try {
            if (!ZoneId.getAvailableZoneIds().contains(req.timezone())) {
                throw new DateTimeException("Invalid IANA zone");
            }
            int year = LocalDateTime.ofInstant(req.effectiveFrom(), ZoneOffset.UTC).getYear();
            if (year < 1000 || year > 9999) throw new DateTimeException("Outside DATETIME range");
        } catch (DateTimeException invalid) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        // 能力清单里商家只能改入桌的几项；归平台的开关先放过，锁住门店设定后核对是不是已经打开的；其余一律拒绝。
        if (!req.capabilities().stream().allMatch(name -> StoreSeatingOptions.owns(name)
                || StoreTradingOptions.owns(name)) || !blank(req.approvalRef())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        if (!StoreSeatingOptions.validHold(req.capabilities())) throw BizException.of(ErrorCode.BAD_REQUEST);
        // 不支持未来生效（TDD §2.5，用户 2026-11-27 定）：策略改了立即生效，未来时间拒绝。
        if (req.effectiveFrom().isAfter(clock.instant())) throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER, readOnly = true)
    public StoreOperationPolicyResultVO getPolicy(String entityNo, String storeNo, GetPolicyQuery query) {
        if (entityNo == null || entityNo.isBlank() || storeNo == null || storeNo.isBlank()) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        // 不保留历史：任何时刻都按门店当前策略（TDD §2.5）。
        // 顾客下单也要读门店策略，按商家与门店取；登录顾客的数据范围里没有这张表，不关掉过滤就查成空。
        FnbStorePolicy row = DataScopeContext.executeWithoutScope(() -> policies.current(entityNo, storeNo));
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        try {
            ZoneId.of(row.getTimezone());
            if (row.getCutoverMinute() == null || row.getCutoverMinute() < 0 || row.getCutoverMinute() > 1439
                    || !Set.of("PREPAY", "POSTPAY").contains(row.getPayPolicy())
                    || row.getVersion() == null || row.getVersion() < 0) {
                throw new IllegalArgumentException("Invalid policy snapshot");
            }
            var capabilities = json.readTree(row.getCapabilities());
            if (capabilities == null || !capabilities.isArray()) {
                throw new IllegalArgumentException("Invalid capabilities");
            }
            var names = new ArrayList<String>();
            for (var item : capabilities) {
                if (!item.isTextual() || item.asString().isBlank()) {
                    throw new IllegalArgumentException("Invalid capability");
                }
                names.add(item.asString());
            }
            return new StoreOperationPolicyResultVO(row.getPolicyNo(), row.getTimezone(), row.getCutoverMinute(),
                    row.getPayPolicy(), names, row.getVersion());
        } catch (RuntimeException invalidSnapshot) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }
}

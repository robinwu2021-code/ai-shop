package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.food.service.support.BundleParts;
import ai.neargo.shop.food.service.support.EmptyPrepayChecks;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.food.service.support.RowTimes;
import ai.neargo.shop.food.service.support.UncookedReturns;
import ai.neargo.shop.common.BaseEntity;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.ActionLogVO;
import ai.neargo.shop.food.dto.CancelCheckReq;
import ai.neargo.shop.food.dto.CheckCancelVO;
import ai.neargo.shop.food.dto.CheckDetailVO;
import ai.neargo.shop.food.dto.CheckResultVO;
import ai.neargo.shop.food.dto.CheckVO;
import ai.neargo.shop.food.dto.ClearCheckReq;
import ai.neargo.shop.food.dto.CombineTablesReq;
import ai.neargo.shop.food.dto.GetPolicyQuery;
import ai.neargo.shop.food.dto.ListCheckActionsQuery;
import ai.neargo.shop.food.dto.ListChecksQuery;
import ai.neargo.shop.food.dto.OccupancyVO;
import ai.neargo.shop.food.dto.OpenCheckReq;
import ai.neargo.shop.food.dto.OpenSharedCheckReq;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.dto.SaveCheckSeatsReq;
import ai.neargo.shop.food.dto.SeatReq;
import ai.neargo.shop.food.dto.TableVersionReq;
import ai.neargo.shop.food.dto.TransferCheckReq;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.entity.FnbGuestSession;
import ai.neargo.shop.food.entity.FnbSeat;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.entity.FnbTableOperation;
import ai.neargo.shop.food.entity.FoodBusinessOperationRow;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SeatMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableAreaMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOperationMapper;
import ai.neargo.shop.food.mapper.ReservationTableMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.policy.OrderLineDisplay;
import ai.neargo.shop.food.policy.ServiceCalendarPolicy;
import ai.neargo.shop.food.policy.TableOccupancyPolicy;
import ai.neargo.shop.food.policy.TableResourceLocks;
import ai.neargo.shop.food.service.CheckBusinessGuardService;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.food.service.support.CheckSettlementState;
import ai.neargo.shop.food.service.support.CommandBusinessKey;
import ai.neargo.shop.food.service.support.TableOccupancyOperations;
import ai.neargo.shop.food.service.support.UnfinishedDishes;
import ai.neargo.shop.food.service.support.UnsettledOrders;
import ai.neargo.shop.food.service.support.ClearRefusal;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.CheckService;
import ai.neargo.shop.food.service.ReservationService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.job.RecoveryBatch;
import ai.neargo.shop.job.RecoveryBatch.Outcome;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.food.CheckChanged;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.annotation.JsonInclude;

import org.springframework.beans.factory.ObjectProvider;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Atomic local reception; funded/unknown checks remain closed to edits until their authority
 * contracts exist.
 */
@Service
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
public class CheckServiceImpl implements CheckService, EmptyPrepayChecks {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(CheckServiceImpl.class);
    /** 先付客人入座时开的空帐单，点单付款后不用了 */
    private static final String PREPAY_SEATED = "PREPAY_SEATED";
    private static final long SEAT_HANDOVER_MINUTES = 10;
    private CheckBusinessGuardService businessGuard;

    @Autowired(required = false)
    public void setBusinessGuard(CheckBusinessGuardService guard) {
        this.businessGuard = guard;
    }

    /** 结帐一侧的结帐单：只用来问「这张预点单有没有进行中的结帐单」，不写它。 */
    private SettlementMapper settlements;

    @Autowired(required = false)
    public void setSettlements(SettlementMapper settlements) {
        this.settlements = settlements;
    }

    /** 退菜单在交易库：还没进厨房就退掉的菜没有制作任务，靠它知道已经不做了。 */
    private ReturnItemMapper returnItems;

    @Autowired(required = false)
    public void setReturnItems(ReturnItemMapper returnItems) {
        this.returnItems = returnItems;
    }

    /** 到店单在主库，且是可关掉的功能；关掉时没有到店单。 */
    private FoodBusinessOperationsMapper serviceForms;

    @Autowired(required = false)
    public void setServiceForms(FoodBusinessOperationsMapper serviceForms) {
        this.serviceForms = serviceForms;
    }

    /** 后付帐单还有多少钱没收由结帐一侧回答；没装配时，有过交易的帐单一律不能取消开台、作废。 */
    private Supplier<DiningPostpayCheckout> postpay = () -> null;

    @Autowired(required = false)
    public void setPostpay(ObjectProvider<DiningPostpayCheckout> provider) {
        this.postpay = provider::getIfAvailable;
    }

    /** 厨房还有没有没做完的菜；没装配时，点过菜的帐单一律不能取消开台。 */
    private UnfinishedDishes unfinished;

    @Autowired(required = false)
    public void setUnfinished(UnfinishedDishes unfinished) {
        this.unfinished = unfinished;
    }

    private UnsettledOrders unsettled;

    /** 装上后，取消开桌先补查没落定的点菜，列表与详情标出哪桌有 */
    @Autowired(required = false)
    public void setUnsettledOrders(UnsettledOrders unsettled) {
        this.unsettled = unsettled;
    }

    /** 帐单关掉后关它名下的购物车，经购物车服务去写。 */
    private Supplier<CheckCartService> carts = () -> null;

    @Autowired(required = false)
    public void setCarts(ObjectProvider<CheckCartService> provider) {
        this.carts = provider::getIfAvailable;
    }

    private void closeCarts(String entity, String store, String number, String actor) {
        var service = carts.get();
        if (service != null) service.closeCheckCarts(entity, store, number, actor);
    }

    /** 没点过菜就取消开桌、作废的，桌上的预订要回到待到店；预订一侧自己改自己的表。 */
    private Supplier<ReservationService> reservations = () -> null;

    @Autowired(required = false)
    public void setReservations(ObjectProvider<ReservationService> provider) {
        this.reservations = provider::getIfAvailable;
    }

    /** 帐单已经作废、桌台收完之后叫；没做成不影响取消开桌，{@link #recoverUnseated} 补做。 */
    private void unseat(String entity, String store, String number, String actor) {
        try {
            if (reservations.get() instanceof ReservationServiceImpl booked
                    && leftWithoutOrdering(find(entity, store, number, false)))
                booked.unseat(entity, store, number, actor);
        } catch (RuntimeException failed) {
            LOG.warn("reservation on check {} not given back yet", number, failed);
        }
    }

    /** 先付单接手时作废的，服务状态还开着；并桌的不是作废：都不算客人没点就走 */
    private boolean leftWithoutOrdering(FnbCheck check) {
        return "VOIDED".equals(check.getStatus()) && "RELEASED".equals(check.getServiceState())
                && tradeFacts(check) == 0;
    }

    private final java.util.concurrent.atomic.AtomicLong unseatCursor = new java.util.concurrent.atomic.AtomicLong();

    /** 取消开桌后预订没退回的补做：扫一天内作废的帐单，按编号逐页，返回退回的预订数。 */
    public int recoverUnseated(int limit) {
        if (!(reservations.get() instanceof ReservationServiceImpl booked)) return 0;
        var page = checks.selectList(
                Wrappers.<FnbCheck>lambdaQuery()
                        .eq(FnbCheck::getStatus, "VOIDED")
                        .eq(FnbCheck::getServiceState, "RELEASED")
                        // 更新时间按公共填充的口径写，这里用同一口径比
                        .gt(FnbCheck::getUpdatedAt, LocalDateTime.now().minusDays(1))
                        .gt(FnbCheck::getId, unseatCursor.get())
                        .orderByAsc(FnbCheck::getId)
                        .last("LIMIT " + limit));
        unseatCursor.set(page.size() < limit ? 0 : page.getLast().getId());
        var stuck = new ArrayList<FnbCheck>();
        page.stream().collect(Collectors.groupingBy(FnbCheck::getEntityNo)).forEach((entity, rows) -> {
            var seated = booked.seatedChecks(entity, rows.stream().map(FnbCheck::getCheckNo).toList());
            rows.stream().filter(row -> seated.contains(row.getCheckNo())).forEach(stuck::add);
        });
        return RecoveryBatch.run(stuck, check -> !leftWithoutOrdering(check) ? Outcome.SKIPPED
                        : Outcome.of(booked.unseat(check.getEntityNo(), check.getStoreNo(), check.getCheckNo(), "SYSTEM")),
                (check, failed) -> LOG.warn("reservation on check {} not given back yet", check.getCheckNo(), failed))
                .done();
    }

    private List<String> formNos(FnbCheck row) {
        return serviceForms == null ? List.of() : serviceForms.formNosForCheck(row.getEntityNo(), row.getCheckNo());
    }

    /**
     * 结帐中的补做：停在结帐中超过 {@code olderThan}、又没有进行中结帐单的预点单退回开着
     * （发起结帐后进程中断，或取消后没来得及退回）。
     */
    public int recoverSettling(java.time.Duration olderThan, int limit) {
        if (settlements == null) return 0;
        return new CheckSettlementState(checks).withEvents(publisher, tx.getTransactionManager())
                .reopenStale(olderThan, limit, (entity, number) -> settlements.activeCheckoutCount(entity, number) > 0);
    }

    /** 菜品行的菜名取商品标题（G-1）；没装配时菜名为空。 */
    private ai.neargo.shop.spi.product.GoodsCatalogQueryPort goods;

    private ai.neargo.shop.food.service.support.LinePortions portions;

    /** 装上后，菜品行带上这桌有哪几份、赠了哪份 */
    @Autowired(required = false)
    public void setPortions(ai.neargo.shop.food.service.support.LinePortions portions) {
        this.portions = portions;
    }

    private KitchenEventMapper kitchenEvents;

    /** 装上后，菜品行的制作任务带上催过几次 */
    @Autowired(required = false)
    public void setKitchenEvents(KitchenEventMapper kitchenEvents) {
        this.kitchenEvents = kitchenEvents;
    }

    private ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper components;

    /** 装上后，套餐的制作任务带上做的是哪一样 */
    @Autowired(required = false)
    public void setComponents(ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper components) {
        this.components = components;
    }

    @Autowired(required = false)
    public void setGoods(ai.neargo.shop.spi.product.GoodsCatalogQueryPort goods) {
        this.goods = goods;
    }

    private final CheckMapper checks;
    /** 堂食权益在行业库：释放账单前单独数一次，不再和交易事实联在一条 SQL 里。 */
    private final FoodIndustryOperationsMapper industry;
    /** 桌台一侧（占台、翻台、桌台操作记录）只经它动；预点单服务不直接拿桌台的 Mapper（M1）。 */
    private final TableOccupancyOperations tableOps;
    private final SeatMapper seats;
    private final OperationReceiptMapper actions;
    private final StoreOperationService policies;
    private final RequestIdempotencyPort idem;
    private final OutboxPublisher publisher;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    /** 查帐单用的只读事务；读完就结束，之后才问零售。 */
    private final TransactionTemplate reading;
    private final ReservationTableMapper reservationTables;

    public CheckServiceImpl(
            CheckMapper checks,
            TableAreaMapper areas,
            TableMapper tables,
            TableOccupancyMapper occupancies,
            SeatMapper seats,
            TableOperationMapper operations,
            GuestSessionMapper sessions,
            OperationReceiptMapper actions,
            StoreOperationService policies,
            RequestIdempotencyPort idem,
            @Qualifier("foodOutboxPublisher") OutboxPublisher publisher,
            ObjectMapper json,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            FoodIndustryOperationsMapper industry,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager industryManager) {
        this(
                checks,
                areas,
                tables,
                occupancies,
                seats,
                operations,
                sessions,
                actions,
                policies,
                idem,
                publisher,
                json,
                manager,
                null,
                industry,
                industryManager);
    }

    @Autowired
    public CheckServiceImpl(
            CheckMapper checks,
            TableAreaMapper areas,
            TableMapper tables,
            TableOccupancyMapper occupancies,
            SeatMapper seats,
            TableOperationMapper operations,
            GuestSessionMapper sessions,
            OperationReceiptMapper actions,
            StoreOperationService policies,
            RequestIdempotencyPort idem,
            @Qualifier("foodOutboxPublisher") OutboxPublisher publisher,
            ObjectMapper json,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            ReservationTableMapper reservationTables,
            FoodIndustryOperationsMapper industry,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager industryManager) {
        this.reservationTables = reservationTables;
        this.industry = industry;
        this.checks = checks;
        this.seats = seats;
        this.actions = actions;
        this.policies = policies;
        this.idem = idem;
        this.publisher = publisher;
        this.json = json;
        this.tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.reading = new TransactionTemplate(industryManager);
        reading.setReadOnly(true);
        this.tableOps =
                new TableOccupancyOperations(
                        areas,
                        tables,
                        occupancies,
                        operations,
                        reservationTables,
                        industry,
                        industryManager,
                        json,
                        this::revokeUnseatedSessions);
    }

    @Override
    public CheckResultVO openCheck(
            String entity, String store, String actor, OpenCheckReq req, String key) {
        return open(entity, store, actor, req, key, "OPEN_CHECK");
    }

    @Override
    public CheckResultVO openReservedCheck(
            String entity,
            String store,
            String actor,
            OpenCheckReq req,
            String key,
            Instant reservedUntil) {
        if (reservationTables == null
                || reservedUntil == null
                || !reservedUntil.isAfter(Instant.now())
                || reservedUntil.getNano() % 1_000_000 != 0)
            throw BizException.of(ErrorCode.CONFLICT);
        // 订位到店也走「先占桌、后建账单、失败补偿」，由订位服务在自己的事务之外调用。
        return open(entity, store, actor, req, key, "OPEN_RESERVED_CHECK", reservedUntil);
    }

    private CheckResultVO open(
            String entity,
            String store,
            String actor,
            OpenCheckReq req,
            String key,
            String action) {
        return open(entity, store, actor, req, key, action, null);
    }

    private CheckResultVO open(
            String entity,
            String store,
            String actor,
            OpenCheckReq req,
            String key,
            String action,
            Instant reservedUntil) {
        if (req == null || req.partySize() == null || req.partySize() < 1) bad();
        payMode(req.payMode());
        unverified(req.reservationNo());
        unverified(req.serviceEmployeeNo());
        if (!Set.of("EXCLUSIVE", "SHARED")
                .contains(req.sharingMode() == null ? "" : req.sharingMode())) bad();
        var targets = numbers(req.tableNos(), 100);
        var versions = versions(req.tableVersions(), 100);
        if (!versions.keySet().equals(new HashSet<>(targets))) bad();
        var desired = seatInputs(req.seats(), req.partySize());
        if (desired.stream().anyMatch(s -> s.seatNo() != null)) bad();
        String originalHash =
                FoodCommandFingerprint.hash(
                        json.writeValueAsString(targets),
                        req.partySize().toString(),
                        req.payMode(),
                        req.sharingMode(),
                        json.writeValueAsString(versions),
                        json.writeValueAsString(desired));
        // Preserve historical walk-in/queue fingerprints; only reservations bind a bounded
        // occupancy window.
        String hash =
                reservedUntil == null
                        ? originalHash
                        : FoodCommandFingerprint.hash(
                                originalHash, "RESERVED_UNTIL", reservedUntil.toString());
        return openWithCompensation(
                entity, store, actor, req, key, action, hash, targets, versions, desired, reservedUntil);
    }

    /**
     * 开台（散客、拼桌）：订单域与业务域分开，跨域用补偿（ADR-068 修订二）。
     *
     * <ol>
     *   <li>业务域（行业库）先占桌：锁桌、按座位分配、写占台、更新翻台。账单号由请求键派生，占台引用它；
     *       同一请求重放时占台已在，不再占。
     *   <li>订单域（交易库）按同一个账单号建账单与座位；账单已在就按它返回（业务键回查）。
     *   <li>订单域失败且账单不存在：结束本次占台（补偿）。结果不明时留给 {@link #recoverOpenings}。
     * </ol>
     */
    private CheckResultVO openWithCompensation(
            String entity,
            String store,
            String actor,
            OpenCheckReq req,
            String key,
            String action,
            String hash,
            List<String> targets,
            Map<String, Long> versions,
            List<SeatReq> desired,
            Instant reservedUntil) {
        scope(entity, store);
        if (actor == null || actor.isBlank() || actor.length() > 32)
            throw BizException.of(ErrorCode.FORBIDDEN);
        text(key, 128);
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Check command cannot join an existing transaction");
        String checkNo = CommandBusinessKey.derive("FCHK", action, entity, store, actor, key);
        String operationNo = CommandBusinessKey.derive("FOPR", action, entity, store, actor, key);
        var existing = checks.selectOne(
                Wrappers.<FnbCheck>lambdaQuery()
                        .eq(FnbCheck::getEntityNo, entity)
                        .eq(FnbCheck::getCheckNo, checkNo));
        if (existing != null) {
            // L4：同键换了请求内容不能把原帐单当成功返回；回执过期了、或帐单已提交而结果还没写上，按帐单本身返回。
            try {
                return idem.findCompleted(
                                key,
                                FoodCommandFingerprint.scope(action, entity, store),
                                actor,
                                hash,
                                CheckResultVO.class)
                        .orElseGet(() -> new CheckResultVO(view(existing)));
            } catch (RequestIdempotencyPort.ConcurrentRequestException unfinished) {
                return new CheckResultVO(view(existing));
            }
        }
        var at = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        var policy = policies.getPolicy(entity, store, new GetPolicyQuery(at));
        if (!req.payMode().equals(policy.payPolicy())) throw BizException.of(ErrorCode.CONFLICT);
        tableOps.occupyForOpening(
                new TableOccupancyOperations.Owner(entity, store, checkNo, req.partySize()),
                actor,
                req.sharingMode(),
                targets,
                versions,
                reservedUntil,
                action,
                operationNo,
                key,
                hash);
        try {
            return ownStep(
                    action,
                    entity,
                    store,
                    actor,
                    key,
                    hash,
                    CheckResultVO.class,
                    () -> {
                        var replayed = checks.selectOne(
                                Wrappers.<FnbCheck>lambdaQuery()
                                        .eq(FnbCheck::getEntityNo, entity)
                                        .eq(FnbCheck::getCheckNo, checkNo));
                        if (replayed != null) return new CheckResultVO(view(replayed));
                        // 占台已被补偿结束的（超时扫描），不再建账单；不占桌的开台没有占台。
                        if (!targets.isEmpty() && !tableOps.occupied(entity, checkNo))
                            throw BizException.of(ErrorCode.CONFLICT);
                        var check = new FnbCheck();
                        check.setEntityNo(entity);
                        check.setStoreNo(store);
                        check.setCheckNo(checkNo);
                        check.setBusinessDate(ServiceCalendarPolicy.businessDate(at, policy));
                        check.setPolicyNo(policy.policyNo());
                        check.setPartySize(req.partySize());
                        check.setPayMode(req.payMode());
                        check.setStatus("OPEN");
                        check.setOpenedAt(UtcTime.of(at));
                        check.setServiceState("OPEN");
                        initialize(check, actor);
                        checks.insert(check);
                        saveSeatRows(check, desired, actor);
                        changed(check, actor, action, null, null, key, operationNo);
                        return new CheckResultVO(view(check));
                    });
        } catch (StepFailed failed) {
            // 只有本请求的交易步确定失败才补偿；回执端口的拒绝（同键另一请求正在处理等）不碰占台（H1），
            // 结果不明的留给 recoverOpenings。
            var failure = failed.unwrap();
            // 补偿自己失败（行业库出错）不掩盖原错误；占台留给 recoverOpenings 结束。
            try {
                tableOps.releaseOpening(entity, store, checkNo, actor, this::checkExists);
            } catch (RuntimeException compensation) {
                failure.addSuppressed(compensation);
            }
            throw failure;
        }
    }

    private Supplier<ai.neargo.shop.food.service.support.PaidCheckTables> paidTables = () -> null;

    /** 装上后，付清的桌等菜上完才转待清；没装时付清就转。 */
    @Autowired(required = false)
    public void setPaidTables(ObjectProvider<ai.neargo.shop.food.service.support.PaidCheckTables> provider) {
        this.paidTables = provider::getIfAvailable;
    }

    /** 清台补做的扫描（预点单为准）：作废、并走、放台了占台却还在的，付清了菜也上完的，交桌台结束。 */
    public int recoverClosings(int limit) {
        return tableOps.recoverClosings(
                limit,
                (entity, number) -> {
                    var check = checks.selectOne(
                            Wrappers.<FnbCheck>lambdaQuery()
                                    .eq(FnbCheck::getEntityNo, entity)
                                    .eq(FnbCheck::getCheckNo, number));
                    if (check == null || handingOver(check)) return null;
                    // 并桌做到一半断了：客人是换过去的，不是先走
                    if (CheckSettlementState.MERGED.equals(check.getStatus())) return "MOVED";
                    var paid = paidTables.get();
                    // 结帐中的客人还在桌上，不算放台（只有已关、作废，或服务状态不再开着才算）。
                    boolean left = paid != null ? paid.releasable(check)
                            : !(CheckSettlementState.live(check.getStatus()) && "OPEN".equals(check.getServiceState()));
                    return left ? "CLEARED" : null;
                });
    }

    /**
     * 作废、而服务状态还开着的只有 {@link #closeEmpty} 会留下：桌马上由先付单接着占，这时不能当成客人走了。
     * 过了时限还没接上的照常收。
     */
    private static boolean handingOver(FnbCheck check) {
        return "VOIDED".equals(check.getStatus()) && "OPEN".equals(check.getServiceState())
                && check.getClosedAt() != null
                && check.getClosedAt().isAfter(UtcTime.nowTruncatedToMillis().minusMinutes(SEAT_HANDOVER_MINUTES));
    }

    @Override
    public boolean closeEmpty(String entity, String store, String number) {
        var current = find(entity, store, number, false);
        if (!"PREPAY".equals(current.getPayMode())) return false;
        if (handingOver(current)) return true;
        if (!emptyPrepay(current)) return false;
        String operationNo = CommandBusinessKey.derive("FOPR", PREPAY_SEATED, entity, store, "SYSTEM", number);
        return orderStep(
                PREPAY_SEATED,
                entity,
                store,
                "SYSTEM",
                PREPAY_SEATED + ":" + number,
                FoodCommandFingerprint.hash(number),
                Boolean.class,
                number,
                operationNo,
                check -> {
                    if (!emptyPrepay(check)) throw BizException.of(ErrorCode.CONFLICT);
                    var before = view(check);
                    check.setStatus("VOIDED");
                    check.setClosedAt(UtcTime.nowTruncatedToMillis());
                    update(check, "SYSTEM");
                    changed(check, "SYSTEM", PREPAY_SEATED, null, before, number, operationNo);
                    return true;
                },
                CheckServiceImpl::handingOver);
    }

    /** 开着、没点过菜也没有结帐、放题的先付帐单 */
    private boolean emptyPrepay(FnbCheck check) {
        return "OPEN".equals(check.getStatus())
                && "OPEN".equals(check.getServiceState())
                && checks.cartFacts(check.getEntityNo(), check.getCheckNo()) == 0
                && tradeFacts(check) == 0
                && industry.buffetEntitlements(check.getEntityNo(), formNos(check), false) == 0
                && tableOps.externalOrPending(check.getEntityNo(), check.getCheckNo()) == 0;
    }

    /** 开台补偿的扫描：开台超过 {@code olderThan} 仍没有预点单的占台，交桌台结束（预点单为准）。 */
    public int recoverOpenings(java.time.Duration olderThan, int limit) {
        return tableOps.recoverOpenings(olderThan, limit, this::checkExists);
    }

    @Override
    public CheckResultVO openSharedCheck(
            String entity,
            String store,
            String table,
            String actor,
            OpenSharedCheckReq req,
            String key) {
        id(table);
        if (req == null) bad();
        version(req.version());
        return open(
                entity,
                store,
                actor,
                new OpenCheckReq(
                        List.of(table),
                        req.partySize(),
                        req.payMode(),
                        null,
                        List.of(new TableVersionReq(table, req.version())),
                        "SHARED",
                        List.of(),
                        null),
                key,
                "SHARE_TABLE");
    }

    @Override
    public PageData<CheckVO> listChecks(String entity, String store, ListChecksQuery query) {
        scope(entity, store);
        int page = page(query == null ? null : query.page());
        int size = size(query == null ? null : query.size());
        String state = query == null ? null : query.status();
        if (state != null
                && !Set.of("LIVE", "OPEN", "SETTLING", "CLOSED", "MERGED", "VOIDED").contains(state)) bad();
        String service = query == null ? null : query.serviceState();
        if (service != null && !Set.of("OPEN", "RELEASED").contains(service)) bad();
        var filter =
                Wrappers.<FnbCheck>lambdaQuery()
                        .eq(FnbCheck::getEntityNo, entity)
                        .eq(FnbCheck::getStoreNo, store)
                        .eq(service != null, FnbCheck::getServiceState, service)
                        // LIVE：客人还在桌上的（开着或结帐中）。
                        .in("LIVE".equals(state), FnbCheck::getStatus, "OPEN", "SETTLING")
                        .eq(state != null && !"LIVE".equals(state), FnbCheck::getStatus, state)
                        .eq(
                                query != null && query.businessDate() != null,
                                FnbCheck::getBusinessDate,
                                query == null ? null : query.businessDate())
                        .orderByDesc(FnbCheck::getOpenedAt)
                        .orderByDesc(FnbCheck::getCheckNo);
        var found =
                reading.execute(
                        status -> {
                            var result = checks.selectPage(new Page<FnbCheck>(page, size), filter);
                            return PageData.of(
                                    result.getRecords().stream().map(this::view).toList(),
                                    result.getTotal(),
                                    page,
                                    size);
                        });
        return PageData.of(
                withUnsettled(entity, store, withReleases(entity, store, found.records())),
                found.total(),
                page,
                size);
    }

    @Override
    public CheckDetailVO getCheck(String entity, String store, String number) {
        var found = reading.execute(status -> detail(entity, store, number));
        return new CheckDetailVO(
                withUnsettled(entity, store, withReleases(entity, store, List.of(found.check()))).getFirst(),
                found.seats(),
                found.occupancies());
    }

    /** 标出桌上有没落定点菜的帐单，当页一次查完 */
    private List<CheckVO> withUnsettled(String entity, String store, List<CheckVO> rows) {
        if (unsettled == null) return rows;
        var marked = unsettled.among(entity, store, rows.stream()
                .filter(c -> CheckSettlementState.live(c.status())).map(CheckVO::checkNo).toList());
        return marked.isEmpty() ? rows
                : rows.stream().map(c -> marked.contains(c.checkNo()) ? c.withUnsettledOrder() : c).toList();
    }

    /**
     * 已放台、没结的帐单补上放台前的桌、时间、原因和欠款，几张一起查，别的原样。
     * 欠款要问零售，在别人的事务里调时不带。
     */
    private List<CheckVO> withReleases(String entity, String store, List<CheckVO> rows) {
        var numbers =
                rows.stream()
                        .filter(
                                c ->
                                        "RELEASED".equals(c.serviceState())
                                                && CheckSettlementState.live(c.status()))
                        .map(CheckVO::checkNo)
                        .toList();
        if (numbers.isEmpty()) return rows;
        // 放过两次的取第一次：客人是那时走的
        var releases =
                actions
                        .selectList(
                                Wrappers.<FnbOperationReceipt>lambdaQuery()
                                        .eq(FnbOperationReceipt::getEntityNo, entity)
                                        .eq(FnbOperationReceipt::getStoreNo, store)
                                        .eq(FnbOperationReceipt::getObjectType, "CHECK")
                                        .in(FnbOperationReceipt::getObjectNo, numbers)
                                        .eq(FnbOperationReceipt::getAction, "CHECK_SERVICE_RELEASE")
                                        .orderByAsc(FnbOperationReceipt::getId))
                        .stream()
                        .collect(
                                Collectors.toMap(
                                        FnbOperationReceipt::getObjectNo, r -> r, (first, later) -> first));
        var tables =
                tableOps.histories(entity, numbers).stream()
                        .collect(Collectors.groupingBy(FnbTableOccupancy::getCheckNo));
        var service = postpay.get();
        var owed =
                service == null || TransactionSynchronizationManager.isActualTransactionActive()
                        ? Map.<String, DiningPostpayCheckout.Outstanding>of()
                        : service.outstandings(entity, store, "SYSTEM", numbers);
        return rows.stream()
                .map(
                        c -> {
                            if (!numbers.contains(c.checkNo())) return c;
                            var release = releases.get(c.checkNo());
                            var at = release == null ? null : RowTimes.instant(release.getCreatedAt());
                            var due = owed.get(c.checkNo());
                            return c.withRelease(
                                    tables.getOrDefault(c.checkNo(), List.of()).stream()
                                            .filter(o -> seatedAtRelease(o, at))
                                            .map(FnbTableOccupancy::getTableNo)
                                            .distinct()
                                            .toList(),
                                    at,
                                    release == null ? null : release.getReason(),
                                    due == null ? null : due.owedMinor(),
                                    due == null ? null : due.currency());
                        })
                .toList();
    }

    /** 换桌、加桌会另写一段占用，客人却是开台时就坐下的。 */
    private static Instant seatedSince(FnbCheck check, FnbTableOccupancy row) {
        var opened = check.getOpenedAt();
        return (opened == null || row.getStartedAt().isBefore(opened) ? row.getStartedAt() : opened)
                .toInstant(ZoneOffset.UTC);
    }

    /** 放台时还占着的桌。放台后中断、由补做扫描收尾的记成 CLEARED，看结束时间。 */
    private static boolean seatedAtRelease(FnbTableOccupancy row, Instant released) {
        if (row.getEndedAt() == null || "RELEASED".equals(row.getEndReason())) return true;
        return released != null
                && "CLEARED".equals(row.getEndReason())
                && !row.getEndedAt().toInstant(ZoneOffset.UTC).isBefore(released);
    }

    private CheckDetailVO detail(String entity, String store, String number) {
        scope(entity, store);
        id(number);
        var check = find(entity, store, number, false);
        var slots = seatViews(check);
        var active = active(check);
        return new CheckDetailVO(
                view(check, active),
                slots,
                active.stream()
                        .map(
                                row ->
                                        new OccupancyVO(
                                                row.getOccupancyNo(),
                                                row.getTableNo(),
                                                row.getCheckNo(),
                                                row.getSeats(),
                                                seatedSince(check, row)))
                        .toList());
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER, readOnly = true)
    public ai.neargo.shop.food.dto.CheckLinesVO listLines(String entity, String store, String number) {
        scope(entity, store);
        id(number);
        var check = find(entity, store, number, false);
        var rows = checks.currentLines(entity, store, number);
        var lineNos = rows.stream().map(CheckMapper.LineRow::foodLineNo).toList();
        // 制作任务在行业库：另读一次，按行归组（已按任务号排）。
        var tasks = new LinkedHashMap<String, List<ai.neargo.shop.food.dto.CheckLinesVO.KitchenTaskVO>>();
        var kitchen = industry.kitchenTasks(entity, lineNos);
        var urges = kitchenEvents == null || kitchen.isEmpty() ? Map.<String, KitchenEventMapper.Urged>of()
                : kitchenEvents.urged(entity, kitchen.stream().map(task -> task.text("task_no")).toList()).stream()
                        .collect(Collectors.toMap(KitchenEventMapper.Urged::taskNo, u -> u));
        var ordered = rows.stream().collect(Collectors.toMap(CheckMapper.LineRow::foodLineNo, row -> row));
        var parts = BundleParts.load(components, json, entity,
                kitchen.stream().map(task -> task.text("component_no")).toList(), no -> {
                    var row = ordered.get(no);
                    return row == null ? null : new BundleParts.Line(row.qty(), row.displaySnapshot());
                });
        var partOf = new java.util.HashMap<String, BundleParts.Part>();
        // 重做只做其中几个，不能照整行的份数；重做的任务记的是原任务号，不是组成编号
        var remade = new java.util.HashMap<String, BigDecimal>();
        for (var task : kitchen) {
            var part = parts.get(task.text("component_no"));
            if (part != null) {
                partOf.put(task.text("task_no"), part);
                if (!task.text("component_no").equals(task.text("task_part_key")))
                    remade.put(task.text("task_no"), task.decimal("qty"));
            }
            var urge = urges.get(task.text("task_no"));
            tasks.computeIfAbsent(task.text("food_line_no"), k -> new java.util.ArrayList<>())
                    .add(
                            new ai.neargo.shop.food.dto.CheckLinesVO.KitchenTaskVO(
                                    task.text("task_no"),
                                    task.text("station_no"),
                                    task.text("task_role"),
                                    task.text("status"),
                                    task.number("version"),
                                    urge == null ? 0 : urge.times(),
                                    urge == null ? null : urge.lastUrgedAt().toInstant(ZoneOffset.UTC)));
        }
        var cancelled = UncookedReturns.fully(returnItems, entity, rows.stream()
                .filter(row -> !tasks.containsKey(row.foodLineNo()))
                .collect(Collectors.toMap(CheckMapper.LineRow::foodLineNo, CheckMapper.LineRow::qty)));
        var returned = returnItems == null || rows.isEmpty() ? Map.<String, BigDecimal>of()
                : returnItems.returnedMainQtys(entity, lineNos).stream().collect(Collectors.toMap(
                        ReturnItemMapper.Cancelled::foodLineNo, ReturnItemMapper.Cancelled::qty));
        var names = new java.util.HashMap<String, String>();
        var goodsNos = rows.stream().map(CheckMapper.LineRow::goodsNo).filter(java.util.Objects::nonNull).distinct().toList();
        if (goods != null && !goodsNos.isEmpty())
            for (var item : goods.getGoodsBatch(entity, store, goodsNos)) names.put(item.goodsNo(), item.title());
        var split = portions == null ? List.<ai.neargo.shop.food.service.support.LinePortions.Portion>of()
                : portions.load(entity, rows.stream().map(CheckMapper.LineRow::batchNo).distinct().toList()).all();
        return new ai.neargo.shop.food.dto.CheckLinesVO(
                number,
                check.getVersion(),
                rows.stream()
                        .map(
                                row -> {
                                        var display = OrderLineDisplay.read(json, row.displaySnapshot());
                                        var all = split.stream()
                                                .filter(p -> p.foodLineNo().equals(row.foodLineNo())).toList();
                                        var own = all.stream().filter(p -> p.checkNo().equals(number)).toList();
                                        var qty = own.size() == all.size() ? row.qty() : own.stream()
                                                .map(ai.neargo.shop.food.service.support.LinePortions.Portion::qty)
                                                .reduce(BigDecimal.ZERO, BigDecimal::add);
                                        return new ai.neargo.shop.food.dto.CheckLinesVO.CheckLineVO(
                                                row.foodLineNo(),
                                                row.batchNo(),
                                                row.batchStatus(),
                                                row.goodsNo(),
                                                row.skuNo(),
                                                names.get(row.goodsNo()),
                                                qty,
                                                row.unit(),
                                                row.seatNo(),
                                                row.courseNo(),
                                                cancelled.contains(row.foodLineNo()) ? "VOIDED" : kitchenStatus(
                                                        lineTasks(tasks, row.foodLineNo()).stream()
                                                                .map(ai.neargo.shop.food.dto.CheckLinesVO.KitchenTaskVO::status)
                                                                .toList()),
                                                row.orderedAt() == null
                                                        ? null
                                                        : row.orderedAt().toInstant(ZoneOffset.UTC),
                                                lineTasks(tasks, row.foodLineNo()).stream()
                                                        .map(task -> bundled(task, partOf.get(task.taskNo()), qty,
                                                                remade.get(task.taskNo())))
                                                        .toList(),
                                                display.options(),
                                                display.note(),
                                                display.orderNote(),
                                                own.stream().map(p -> new ai.neargo.shop.food.dto.CheckLinesVO.PortionVO(
                                                        p.portionNo(), p.qty(), p.returned(), p.giftNo())).toList(),
                                                row.unitAmount(),
                                                all.isEmpty()
                                                        ? returned.getOrDefault(row.foodLineNo(), BigDecimal.ZERO)
                                                        : own.stream()
                                                                .map(ai.neargo.shop.food.service.support.LinePortions.Portion::returned)
                                                                .reduce(BigDecimal.ZERO, BigDecimal::add));
                                })
                        .toList());
    }

    private static ai.neargo.shop.food.dto.CheckLinesVO.KitchenTaskVO bundled(
            ai.neargo.shop.food.dto.CheckLinesVO.KitchenTaskVO task, BundleParts.Part part, BigDecimal sets,
            BigDecimal remade) {
        return part == null ? task : task.bundled(part.dish(), part.tastes().isEmpty() ? null : part.tastes(),
                part.names(), remade == null ? sets : part.sets(remade), remade == null ? part.qtyFor(sets) : remade);
    }

    private static List<ai.neargo.shop.food.dto.CheckLinesVO.KitchenTaskVO> lineTasks(
            Map<String, List<ai.neargo.shop.food.dto.CheckLinesVO.KitchenTaskVO>> tasks, String line) {
        return tasks.getOrDefault(line, List.of());
    }

    /**
     * 一行的出品状态（没进厨房就退光的另判为 VOIDED）：没有任务 NOT_SENT；全部作废 VOIDED；未作废的都已上 SERVED；都已出或已上 READY；
     * 有在做、已出或已上 MAKING；有排队 QUEUED；其余 HELD。
     */
    static String kitchenStatus(List<String> statuses) {
        if (statuses.isEmpty()) return "NOT_SENT";
        var live = statuses.stream().filter(status -> !"VOIDED".equals(status)).toList();
        if (live.isEmpty()) return "VOIDED";
        if (live.stream().allMatch("SERVED"::equals)) return "SERVED";
        if (live.stream().allMatch(status -> "READY".equals(status) || "SERVED".equals(status))) return "READY";
        if (live.stream().anyMatch(status -> Set.of("MAKING", "READY", "SERVED").contains(status))) return "MAKING";
        if (live.contains("QUEUED")) return "QUEUED";
        return "HELD";
    }

    @Override
    public CheckResultVO saveSeats(
            String entity,
            String store,
            String number,
            String actor,
            SaveCheckSeatsReq req,
            String key) {
        id(number);
        if (req == null || req.partySize() == null || req.partySize() < 1) bad();
        version(req.version());
        String reason = text(req.reason(), 255);
        var desired = seatInputs(req.seats(), req.partySize());
        String hash =
                FoodCommandFingerprint.hash(
                        number,
                        req.version().toString(),
                        req.partySize().toString(),
                        reason,
                        json.writeValueAsString(desired));
        commandScope(entity, store, actor, key);
        String operationNo = CommandBusinessKey.derive("FOPR", "SAVE_SEATS", entity, store, actor, key);
        // ① 业务域：按新人数重新分配各桌座位（容量是这里的约束）；账单只读一次比对版本与交易事实。
        var before = new java.util.concurrent.atomic.AtomicReference<CheckVO>();
        var beforeSeats = new java.util.concurrent.atomic.AtomicReference<List<SeatReq>>();
        if (!applied(entity, number, operationNo))
            reseat(entity, store, number, actor, req.version(), req.partySize(), before, beforeSeats);
        try {
            // ② 订单域：座位、人数、账单版本、日志与事件。
            return orderStep(
                    "SAVE_SEATS",
                    entity,
                    store,
                    actor,
                    key,
                    hash,
                    CheckResultVO.class,
                    number,
                    operationNo,
                    check -> {
                        if (check.getVersion() != req.version()
                                || !"OPEN".equals(check.getStatus())
                                || !"OPEN".equals(check.getServiceState()))
                            throw BizException.of(ErrorCode.CONFLICT);
                        partyChangeable(check);
                        saveSeatRows(check, desired, actor);
                        check.setPartySize(req.partySize());
                        update(check, actor);
                        changed(
                                check,
                                actor,
                                "SAVE_SEATS",
                                reason,
                                before.get() == null ? view(check) : before.get(),
                                key,
                                operationNo,
                                beforeSeats.get() == null ? List.of() : beforeSeats.get(),
                                null);
                        return new CheckResultVO(view(check));
                    },
                    check -> new CheckResultVO(view(check)));
        } catch (RuntimeException failure) {
            // 补偿：按账单当前人数把座位分配回去（订单域为准）；补偿自己失败不掩盖原错误（L2）。
            try {
                var current = find(entity, store, number, false);
                if (current.getPartySize() != null && !current.getPartySize().equals(req.partySize()))
                    reseat(entity, store, number, actor, null, current.getPartySize(), null, null);
            } catch (RuntimeException compensation) {
                failure.addSuppressed(compensation);
            }
            throw failure;
        }
    }

    /** 订单域日志里已有这个操作号：这次请求已经做完（重放）。 */
    private boolean applied(String entity, String number, String operationNo) {
        return actions.selectCount(
                        Wrappers.<FnbOperationReceipt>lambdaQuery()
                                .eq(FnbOperationReceipt::getEntityNo, entity)
                                .eq(FnbOperationReceipt::getObjectType, "CHECK")
                                .eq(FnbOperationReceipt::getObjectNo, number)
                                .eq(FnbOperationReceipt::getOperationNo, operationNo))
                > 0;
    }

    /**
     * 桌台一侧按人数重新分配这张预点单各桌的座位；expectedVersion 为空时不比对（补偿用），
     * 补偿也不要求桌台仍启用（桌在两步之间被停用，座位照样要分回去）。
     */
    private void reseat(
            String entity,
            String store,
            String number,
            String actor,
            Long expectedVersion,
            int partySize,
            java.util.concurrent.atomic.AtomicReference<CheckVO> before,
            java.util.concurrent.atomic.AtomicReference<List<SeatReq>> beforeSeats) {
        if (expectedVersion != null) askTableChange(entity, store, number, null, true);
        tableOps.reseat(
                entity,
                store,
                number,
                actor,
                partySize,
                expectedVersion != null,
                () -> {
                    if (expectedVersion == null) return;
                    if (businessGuard != null) businessGuard.assertTableChangeNow(entity, store, number, true);
                    var check = find(entity, store, number, false);
                    if (check.getVersion() != expectedVersion.longValue()
                            || !"OPEN".equals(check.getStatus())
                            || !"OPEN".equals(check.getServiceState()))
                        throw BizException.of(ErrorCode.CONFLICT);
                    partyChangeable(check);
                    before.set(view(check));
                    beforeSeats.set(seatViews(check));
                });
    }

    /**
     * 开桌台事务之前问一次「这张预点单还能不能动」。这一问自己开事务，放在桌台事务里会握着一条连接又去要第二条。
     * 问完到桌台事务之间预点单还可能变，所以桌台事务里要再核对一遍，不能只靠这一次。
     * 桌台那一步已经做过的（同一操作号重送）不再问，照旧接着做完。
     */
    private void askTableChange(String entity, String store, String number, String operationNo, boolean partyChange) {
        if (businessGuard == null
                || operationNo != null && tableOps.findOperation(entity, store, operationNo) != null) return;
        try {
            businessGuard.admitTableChange(entity, store, number, partyChange);
        } catch (ConcurrencyFailureException busy) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    @Override
    public OperationVO clearCheck(
            String entity,
            String store,
            String number,
            String actor,
            ClearCheckReq req,
            String key) {
        id(number);
        if (req == null) bad();
        version(req.version());
        unverified(req.approvalRef());
        String reason = text(req.reason(), 255);
        var requested = numbers(req.occupancyNos(), 100);
        String hash =
                FoodCommandFingerprint.hash(
                        number,
                        req.version().toString(),
                        reason,
                        json.writeValueAsString(requested));
        commandScope(entity, store, actor, key);
        String operationNo = CommandBusinessKey.derive("FOPR", "CLEAR", entity, store, actor, key);
        if (applied(entity, number, operationNo)) {
            // 交易步已落：全量清台的行业步可能没做完（L1），补跑；部分清台的行业步在前，操作记录必在，这里跳过。
            tableOps.step(entity, operationNo, () -> endCleared(entity, store, number, operationNo, key, hash, actor, reason, null));
            land(entity, operationNo);
            var check = find(entity, store, number, false);
            if (!CheckSettlementState.live(check.getStatus())) {
                closeCarts(entity, store, number, actor);
                unseat(entity, store, number, actor);
            }
            return new OperationVO(operationNo, "SUCCEEDED", check.getVersion(), number);
        }
        var current = find(entity, store, number, false);
        var active = active(current);
        var chosen = active.stream().filter(o -> requested.contains(o.getOccupancyNo())).toList();
        if (chosen.size() != requested.size()) throw BizException.of(ErrorCode.NOT_FOUND);
        if (chosen.isEmpty() && !active.isEmpty()) bad();
        Map<String, Object> expected = Map.of("checkVersion", req.version(), "occupancyNos", requested);
        // 状态、版本不对的先回，不用去问零售；没落定的点菜当场补查一次，不握锁、不在事务里
        clearable(current, req.version());
        if (unsettled != null) unsettled.recheck(entity, store, number);
        // 先在两边各读一次：还有没收的钱、待处理或外部占用的不清台。应收要问零售，只能在事务外算；锁住后只比有没有变。
        String facts = closable(current, actor);
        TableOccupancyOperations.localResources(active, tableOps.tableRows(entity, store, tableNos(active)));
        if (chosen.size() == active.size()) {
            // 全部清台、账单作废：订单域先（以订单为准），业务域随后结束占台；没做成的由清台补做扫描结束。
            var result =
                    orderStep(
                            "CLEAR",
                            entity,
                            store,
                            actor,
                            key,
                            hash,
                            OperationVO.class,
                            number,
                            operationNo,
                            check -> {
                                clearable(check, req.version());
                                if (businessGuard != null)
                                    notCheckingOut(() -> businessGuard.assertMutable(entity, store, number));
                                stillClosable(check, facts);
                                var before = view(check);
                                check.setServiceState("RELEASED");
                                check.setStatus("VOIDED");
                                check.setClosedAt(UtcTime.nowTruncatedToMillis());
                                // 不在这里撤顾客会话：下面发出的变更事件由入桌一侧收了去撤（开发方案 §3.3）。
                                update(check, actor);
                                changed(check, actor, "CLEAR", reason, before, key, operationNo);
                                return new OperationVO(operationNo, "SUCCEEDED", check.getVersion(), number);
                            },
                            check -> new OperationVO(operationNo, "SUCCEEDED", check.getVersion(), number));
            tableOps.step(
                    entity,
                    operationNo,
                    () -> endCleared(entity, store, number, operationNo, key, hash, actor, reason, expected));
            closeCarts(entity, store, number, actor);
            unseat(entity, store, number, actor);
            return result;
        }
        // 部分清台：只改业务域（结束选中的占台、其余重新分配座位），订单域随后给账单加版本、记事件。
        var before = new java.util.concurrent.atomic.AtomicReference<CheckVO>();
        askTableChange(entity, store, number, operationNo, false);
        tableOps.step(
                entity,
                operationNo,
                () -> {
                    var check = find(entity, store, number, false);
                    clearable(check, req.version());
                    if (businessGuard != null)
                        notCheckingOut(() -> businessGuard.assertTableChangeNow(entity, store, number, false));
                    stillClosable(check, facts);
                    before.set(view(check));
                    tableOps.clearPartially(
                            owner(check),
                            check.getVersion() + 1,
                            requested,
                            operationNo,
                            key,
                            hash,
                            expected,
                            actor,
                            reason);
                });
        return landed(entity, operationNo, orderStep(
                "CLEAR",
                entity,
                store,
                actor,
                key,
                hash,
                OperationVO.class,
                number,
                operationNo,
                check -> {
                    // 交易步复核（M3）：账单在两步之间被结掉或作废，就不再加版本、记事件。
                    stillOpen(check);
                    update(check, actor);
                    changed(check, actor, "CLEAR", reason, before.get(), key, operationNo);
                    return new OperationVO(operationNo, "SUCCEEDED", check.getVersion(), number);
                },
                check -> new OperationVO(operationNo, "SUCCEEDED", check.getVersion(), number)));
    }

    /**
     * 作废已放台、还开着的帐单：客人走了，剩下的不收了。没收的金额与帐单作废写在同一个事务的操作记录里；
     * 桌台在放台时已经空出来，这里只把没做完的收尾再做一遍。零售那边的待付订单不动。
     */
    @Override
    public CheckCancelVO cancelCheck(
            String entity,
            String store,
            String number,
            String actor,
            CancelCheckReq req,
            String key) {
        id(number);
        if (req == null) bad();
        version(req.version());
        String reason = text(req.reason(), 255);
        boolean writeOff = Boolean.TRUE.equals(req.writeOff());
        String hash =
                FoodCommandFingerprint.hash(
                        number, req.version().toString(), reason, Boolean.toString(writeOff));
        commandScope(entity, store, actor, key);
        String operationNo = CommandBusinessKey.derive("FOPR", "CANCEL", entity, store, actor, key);
        // 已经作废过（重放）就不再算欠款，直接进下面那一步拿原结果。
        DiningPostpayCheckout.Outstanding owed = null;
        if (!applied(entity, number, operationNo)) {
            var current = find(entity, store, number, false);
            cancellable(current, req.version());
            owed = tradeFacts(current) == 0 ? null : owed(current, actor);
            if (owed != null && (owed.owedMinor() > 0 || owed.feesUnknown()) && !writeOff)
                throw BizException.of(ErrorCode.CONFLICT);
        }
        String facts = owed == null ? null : owed.facts();
        var unpaid = new Unpaid(owed == null ? 0 : owed.owedMinor(), owed == null ? null : owed.currency(),
                owed != null && owed.feesUnknown() ? true : null);
        var result =
                orderStep(
                        "CANCEL",
                        entity,
                        store,
                        actor,
                        key,
                        hash,
                        CheckCancelVO.class,
                        number,
                        operationNo,
                        check -> {
                            cancellable(check, req.version());
                            unchanged(check, facts);
                            var before = view(check);
                            check.setStatus("VOIDED");
                            check.setClosedAt(UtcTime.nowTruncatedToMillis());
                            update(check, actor);
                            changed(
                                    check,
                                    actor,
                                    "CANCEL",
                                    reason,
                                    before,
                                    key,
                                    operationNo,
                                    seatViews(check),
                                    json.writeValueAsString(unpaid));
                            return new CheckCancelVO(
                                    number, check.getVersion(), operationNo, unpaid.unpaidMinor(), unpaid.currency(),
                                    unpaid.feesUnknown());
                        },
                        check -> {
                            var original = unpaid(action(entity, number, operationNo));
                            return new CheckCancelVO(number, check.getVersion(), operationNo,
                                    original.unpaidMinor(), original.currency(), original.feesUnknown());
                        });
        tableOps.release(entity, store, number, actor);
        closeCarts(entity, store, number, actor);
        unseat(entity, store, number, actor);
        return result;
    }

    /** 只作废已放台、还开着的：还在用餐的先放台或取消开台，正在结帐的先取消结帐。 */
    private static void cancellable(FnbCheck row, long version) {
        if (row.getVersion() != version
                || !"OPEN".equals(row.getStatus())
                || !"RELEASED".equals(row.getServiceState())) throw BizException.of(ErrorCode.CONFLICT);
    }

    /** 作废时没收的钱，存在操作记录的 result_json；{@code feesUnknown} 为真时只有菜钱。 */
    private record Unpaid(long unpaidMinor, String currency,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean feesUnknown) {}

    private Unpaid unpaid(FnbOperationReceipt row) {
        return json.readValue(row.getResultJson(), Unpaid.class);
    }

    private FnbOperationReceipt action(String entity, String number, String operationNo) {
        return actions.selectOne(
                Wrappers.<FnbOperationReceipt>lambdaQuery()
                        .eq(FnbOperationReceipt::getEntityNo, entity)
                        .eq(FnbOperationReceipt::getObjectType, "CHECK")
                        .eq(FnbOperationReceipt::getObjectNo, number)
                        .eq(FnbOperationReceipt::getOperationNo, operationNo));
    }

    @Override
    public OperationResultVO transferCheck(
            String entity,
            String store,
            String number,
            String actor,
            TransferCheckReq req,
            String key) {
        id(number);
        if (req == null) bad();
        version(req.version());
        unverified(req.approvalRef());
        var targets = numbers(req.targetTableNos(), 100);
        if (targets.isEmpty()) bad();
        var versions = versions(req.tableVersions(), 200);
        String reason = text(req.reason(), 255);
        return move(
                entity,
                store,
                number,
                actor,
                req.version(),
                targets,
                versions,
                reason,
                key,
                "TRANSFER");
    }

    @Override
    public OperationResultVO combineTables(
            String entity,
            String store,
            String number,
            String actor,
            CombineTablesReq req,
            String key) {
        id(number);
        if (req == null) bad();
        version(req.version());
        String reason = text(req.reason(), 255);
        var versions = versions(req.tableVersions(), 100);
        if (versions.isEmpty()) bad();
        return move(
                entity,
                store,
                number,
                actor,
                req.version(),
                List.copyOf(versions.keySet()),
                versions,
                reason,
                key,
                "COMBINE_TABLES");
    }

    /**
     * 换台、并台只改业务域的占台（ADR-068 修订二）：
     * ① 业务域（行业库）挪占台、更新翻台、写操作记录，操作号由请求键派生，已做过就跳过；账单只读一次比对版本；
     * ② 订单域（交易库）给账单加版本、记日志与事件，日志里已有这个操作号就按重放返回。
     * ② 失败不补偿：占台已经挪好，用同一请求重试补上账单这一步。
     * 操作记录先记为 RECOVERING，② 落地后才改成 APPLIED；未落地的操作挡住这张账单的其他桌台操作（M3），
     * 没人重试的由 {@link #recoverTableOperations} 补上或记为失败。
     */
    private OperationResultVO move(
            String entity,
            String store,
            String number,
            String actor,
            long version,
            List<String> targets,
            Map<String, Long> versions,
            String reason,
            String key,
            String action) {
        String hash =
                FoodCommandFingerprint.hash(
                        number,
                        Long.toString(version),
                        reason,
                        json.writeValueAsString(targets),
                        json.writeValueAsString(versions));
        commandScope(entity, store, actor, key);
        String operationNo = CommandBusinessKey.derive("FOPR", action, entity, store, actor, key);
        var before = new java.util.concurrent.atomic.AtomicReference<CheckVO>();
        askTableChange(entity, store, number, operationNo, false);
        tableOps.step(
                entity,
                operationNo,
                () -> {
                    if (businessGuard != null) businessGuard.assertTableChangeNow(entity, store, number, false);
                    var check = find(entity, store, number, false);
                    if (check.getVersion() != version) throw BizException.of(ErrorCode.CONFLICT);
                    movable(check);
                    before.set(view(check));
                    // 操作记录里的结果版本是预点单那一步加版本之后的值（只加一次）。
                    tableOps.move(
                            owner(check),
                            check.getVersion() + 1,
                            targets,
                            versions,
                            action,
                            operationNo,
                            key,
                            hash,
                            Map.of("checkVersion", version, "tableVersions", versions),
                            actor,
                            reason);
                });
        return landed(entity, operationNo, orderStep(
                action,
                entity,
                store,
                actor,
                key,
                hash,
                OperationResultVO.class,
                number,
                operationNo,
                check -> {
                    stillOpen(check);
                    update(check, actor);
                    changed(check, actor, action, reason, before.get(), key, operationNo);
                    return new OperationResultVO(
                            new OperationVO(operationNo, "SUCCEEDED", check.getVersion(), number));
                },
                check ->
                        new OperationResultVO(
                                new OperationVO(operationNo, "SUCCEEDED", check.getVersion(), number))));
    }

    private void commandScope(String entity, String store, String actor, String key) {
        scope(entity, store);
        if (actor == null || actor.isBlank() || actor.length() > 32)
            throw BizException.of(ErrorCode.FORBIDDEN);
        text(key, 128);
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Check command cannot join an existing transaction");
    }

    /**
     * 订单域一步：锁账单、执行；账单日志里已有这个操作号（重放、或请求防重已过期）就不再执行，按当前账单返回。
     */
    private <T> T orderStep(
            String action,
            String entity,
            String store,
            String actor,
            String key,
            String hash,
            Class<T> type,
            String number,
            String operationNo,
            java.util.function.Function<FnbCheck, T> work,
            java.util.function.Function<FnbCheck, T> replay) {
        return write(
                action,
                entity,
                store,
                actor,
                key,
                hash,
                type,
                () -> {
                    var check = find(entity, store, number, true);
                    if (actions.selectCount(
                                    Wrappers.<FnbOperationReceipt>lambdaQuery()
                                            .eq(FnbOperationReceipt::getEntityNo, entity)
                                            .eq(FnbOperationReceipt::getObjectType, "CHECK")
                                            .eq(FnbOperationReceipt::getObjectNo, number)
                                            .eq(FnbOperationReceipt::getOperationNo, operationNo))
                            > 0) return replay.apply(check);
                    return work.apply(check);
                });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER, readOnly = true)
    public OperationResultVO getTableOperation(String entity, String store, String operation) {
        scope(entity, store);
        id(operation);
        var row = tableOps.findOperation(entity, store, operation);
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        String state = row.getStatus();
        if (state == null
                || !Set.of("PREPARED", "CLAIMING", "APPLIED", "RECOVERING", "FAILED")
                        .contains(state)) throw BizException.of(ErrorCode.CONFLICT);
        long resultVersion = row.getVersion();
        if ("APPLIED".equals(state)) {
            var snapshot = json.readTree(row.getTargetScope());
            var value = snapshot == null ? null : snapshot.get("resultVersion");
            if (value == null
                    || !value.isIntegralNumber()
                    || !value.canConvertToLong()
                    || value.asLong() < 0) throw BizException.of(ErrorCode.CONFLICT);
            resultVersion = value.asLong();
        }
        return new OperationResultVO(
                new OperationVO(
                        operation,
                        "APPLIED".equals(state) ? "SUCCEEDED" : state,
                        resultVersion,
                        row.getCheckNo()));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER, readOnly = true)
    public PageData<ActionLogVO> listActions(
            String entity, String store, String number, ListCheckActionsQuery query) {
        scope(entity, store);
        id(number);
        find(entity, store, number, false);
        int page = page(query == null ? null : query.page());
        int size = size(query == null ? null : query.size());
        var result =
                actions.selectPage(
                        new Page<FnbOperationReceipt>(page, size),
                        Wrappers.<FnbOperationReceipt>lambdaQuery()
                                .eq(FnbOperationReceipt::getEntityNo, entity)
                                .eq(FnbOperationReceipt::getStoreNo, store)
                                .eq(FnbOperationReceipt::getObjectType, "CHECK")
                                .eq(FnbOperationReceipt::getObjectNo, number)
                                .orderByDesc(FnbOperationReceipt::getCreatedAt)
                                .orderByDesc(FnbOperationReceipt::getOperationNo));
        return PageData.of(
                result.getRecords().stream()
                        .map(
                                a -> {
                                    var unpaid = "CANCEL".equals(a.getAction()) ? unpaid(a) : null;
                                    return new ActionLogVO(
                                            a.getOperationNo(),
                                            a.getAction(),
                                            a.getOperatorNo(),
                                            RowTimes.instant(a.getCreatedAt()),
                                            a.getReason(),
                                            unpaid == null ? null : unpaid.unpaidMinor(),
                                            unpaid == null ? null : unpaid.currency(),
                                            unpaid == null ? null : unpaid.feesUnknown());
                                })
                        .toList(),
                result.getTotal(),
                page,
                size);
    }

    private <T> T write(
            String action,
            String entity,
            String store,
            String actor,
            String key,
            String hash,
            Class<T> type,
            Supplier<T> work) {
        scope(entity, store);
        if (actor == null || actor.isBlank() || actor.length() > 32)
            throw BizException.of(ErrorCode.FORBIDDEN);
        text(key, 128);
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Check command cannot join an existing transaction");
        try {
            return ownStep(action, entity, store, actor, key, hash, type, work);
        } catch (StepFailed failed) {
            throw failed.unwrap();
        }
    }

    /**
     * 回执在最外层、交易事务在内（A 组）：回执表在平台库，交易事务提交后才写结果；交易步失败由回执端口释放占位。
     * 交易步本身（含提交）失败时抛 {@link StepFailed}；回执端口自己的拒绝（处理中、请求体不同、换人）原样抛出。
     */
    private <T> T ownStep(
            String action,
            String entity,
            String store,
            String actor,
            String key,
            String hash,
            Class<T> type,
            Supplier<T> work) {
        return idem.execute(
                key,
                FoodCommandFingerprint.scope(action, entity, store),
                actor,
                hash,
                type,
                () -> {
                    try {
                        return tx.execute(status -> work.get());
                    } catch (RuntimeException failure) {
                        throw new StepFailed(failure);
                    }
                });
    }

    /** 本请求自己的交易步失败了（交易事务已回滚）：只有这种情况才能补偿本请求的占台。 */
    private static final class StepFailed extends RuntimeException {
        StepFailed(RuntimeException cause) {
            super(cause.getMessage(), cause, false, false);
        }

        RuntimeException unwrap() {
            var cause = (RuntimeException) getCause();
            if (cause instanceof ConcurrencyFailureException || cause instanceof DuplicateKeyException)
                return BizException.of(ErrorCode.CONFLICT);
            return cause;
        }
    }

    private FnbCheck find(String entity, String store, String number, boolean lock) {
        var rows =
                checks.selectList(
                        Wrappers.<FnbCheck>lambdaQuery()
                                .eq(FnbCheck::getEntityNo, entity)
                                .eq(FnbCheck::getStoreNo, store)
                                .eq(FnbCheck::getCheckNo, number)
                                .last(lock ? "LIMIT 1 FOR UPDATE" : "LIMIT 1"));
        if (rows.isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
        return rows.getFirst();
    }

    private FnbCheck locked(String entity, String store, String number, long version) {
        var row = find(entity, store, number, true);
        if (businessGuard != null) businessGuard.assertMutable(entity, store, number);
        if (row.getVersion() != version
                || !"OPEN".equals(row.getStatus())
                || !"OPEN".equals(row.getServiceState())) throw BizException.of(ErrorCode.CONFLICT);
        return row;
    }

    /**
     * Same-check topology preserves trade identities; check settlement states and pending external
     * operations stay closed.
     */
    private void movable(FnbCheck row) {
        if (!"OPEN".equals(row.getStatus())
                || !"OPEN".equals(row.getServiceState())
                || !("PREPAY".equals(row.getPayMode()) || "POSTPAY".equals(row.getPayMode()))
                || tableOps.externalOrPending(row.getEntityNo(), row.getCheckNo()) > 0) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    /** 改人数只看桌台与放题：有没有点菜都能改，先付后付都一样。正在结帐、有服务单的由帐单守卫挡。 */
    private void partyChangeable(FnbCheck row) {
        if (!("PREPAY".equals(row.getPayMode()) || "POSTPAY".equals(row.getPayMode())) || occupiedBy(row) != null)
            throw BizException.of(ErrorCode.CONFLICT);
    }

    /** 放题没结束、换桌并桌没做完；都没有为空 */
    private ClearRefusal occupiedBy(FnbCheck row) {
        if (industry.buffetEntitlements(row.getEntityNo(), formNos(row), false) > 0) return ClearRefusal.SERVICE_ACTIVE;
        if (tableOps.externalOrPending(row.getEntityNo(), row.getCheckNo()) > 0) return ClearRefusal.TABLE_OPERATING;
        return null;
    }

    /** 帐单还开着，版本也是端上看到的那个 */
    private static void clearable(FnbCheck row, long version) {
        if ("SETTLING".equals(row.getStatus())) throw ClearRefusal.CHECKOUT.refused();
        if (!"OPEN".equals(row.getStatus()) || !"OPEN".equals(row.getServiceState()))
            throw ClearRefusal.CHECK_CLOSED.refused();
        if (row.getVersion() != version) throw ClearRefusal.CHECK_CHANGED.refused();
    }

    /** 帐单开着时守卫只会因为结帐拦下 */
    private static void notCheckingOut(Runnable guard) {
        try {
            guard.run();
        } catch (BizException refused) {
            throw refused.errorCode() == ErrorCode.CONFLICT ? ClearRefusal.CHECKOUT.refused() : refused;
        }
    }

    /** 桌子没被别的事占着，车里也没有要留的菜 */
    private void vacant(FnbCheck row) {
        var occupied = occupiedBy(row);
        if (occupied != null) throw occupied.refused();
        if (checks.cartFacts(row.getEntityNo(), row.getCheckNo()) == 0) return;
        var blocking = checks.cartsBlockingClear(row.getEntityNo(), row.getCheckNo());
        if (blocking.contains("OPEN")) throw ClearRefusal.CART_NOT_EMPTY.refused();
        if (!blocking.isEmpty()) throw ClearRefusal.ORDER_UNSETTLED.refused();
    }

    private long tradeFacts(FnbCheck row) {
        return checks.orderFacts(row.getEntityNo(), row.getCheckNo())
                + (settlements == null ? 0 : settlements.checkFacts(row.getEntityNo(), row.getCheckNo()));
    }

    /**
     * 能不能取消开台（事务外）：没点过菜，或者后付的一分钱都不欠、厨房也没有没做完的菜（{@link UnfinishedDishes}）。
     * 返回当时的交易状态摘要，没点过菜为空；锁住帐单后用 {@link #stillClosable} 再比一次。
     */
    private String closable(FnbCheck row, String actor) {
        vacant(row);
        if (tradeFacts(row) == 0) return null;
        if ("PREPAY".equals(row.getPayMode())) throw ClearRefusal.ORDERED.refused();
        var owed = owed(row, actor);
        if (owed.owedMinor() != 0) throw ClearRefusal.ORDERED.refused();
        if (owed.feesUnknown()) throw ClearRefusal.FEES_UNKNOWN.refused();
        dishesFinished(row);
        return owed.facts();
    }

    /** 不欠钱不等于没有菜：全部赠送的桌，厨房可能还在做。 */
    private void dishesFinished(FnbCheck row) {
        if (unfinished == null) throw BizException.of(ErrorCode.CONFLICT);
        if (unfinished.any(row)) throw BizException.of(ErrorCode.FOOD_DISHES_UNFINISHED);
    }

    private void stillClosable(FnbCheck row, String facts) {
        vacant(row);
        unchanged(row, facts);
        if (facts != null) dishesFinished(row);
    }

    /** 交易状态与事务外算欠款时一样（{@code facts} 空 = 那时没有交易）。 */
    private void unchanged(FnbCheck row, String facts) {
        boolean same = facts == null
                ? tradeFacts(row) == 0
                : facts.equals(postpay.get().facts(row.getEntityNo(), row.getStoreNo(), row.getCheckNo()));
        if (!same) throw ClearRefusal.CHECK_CHANGED.refused();
    }

    /** 有过交易的帐单还欠多少。先付的不走这里：付没付清由订单自己管。 */
    private DiningPostpayCheckout.Outstanding owed(FnbCheck row, String actor) {
        var service = postpay.get();
        if (service == null || !"POSTPAY".equals(row.getPayMode())) throw BizException.of(ErrorCode.CONFLICT);
        return service.outstanding(row.getEntityNo(), row.getStoreNo(), actor, row.getCheckNo());
    }

    private List<FnbTableOccupancy> active(FnbCheck row) {
        return tableOps.active(row.getEntityNo(), row.getCheckNo());
    }

    /** 全量清台的桌台一步：预点单已不在营业时结束其占台、更新翻台、写操作记录（expected 为空表示重放补跑）。 */
    private void endCleared(
            String entity,
            String store,
            String number,
            String operationNo,
            String key,
            String hash,
            String actor,
            String reason,
            Object expected) {
        var check = find(entity, store, number, false);
        if (CheckSettlementState.live(check.getStatus()) && "OPEN".equals(check.getServiceState())) return;
        tableOps.clearAll(
                owner(check),
                check.getVersion(),
                operationNo,
                key,
                hash,
                expected == null ? Map.of("replay", true) : expected,
                actor,
                reason);
    }

    private static TableOccupancyOperations.Owner owner(FnbCheck check) {
        return new TableOccupancyOperations.Owner(
                check.getEntityNo(), check.getStoreNo(), check.getCheckNo(), check.getPartySize());
    }

    private boolean checkExists(String entity, String checkNo) {
        return checks.selectCount(
                        Wrappers.<FnbCheck>lambdaQuery()
                                .eq(FnbCheck::getEntityNo, entity)
                                .eq(FnbCheck::getCheckNo, checkNo))
                > 0;
    }

    /** 一桌空出来：撤掉这桌还没入单的扫码会话。会话不在行业库，由桌台一侧在行业事务提交后通知。 */
    private Supplier<DiningSessionService> sessionService;

    /** 会话表归入桌模块：桌空出来后要撤未入单的会话，经入桌服务去写。 */
    @Autowired(required = false)
    public void setSessionService(ObjectProvider<DiningSessionService> provider) {
        sessionService = provider::getIfAvailable;
    }

    private void revokeUnseatedSessions(String entity, String store, String table, String actor) {
        sessionService.get().revokeUnseatedSessions(entity, store, table, actor);
    }

    /**
     * 交易步复核：账单仍在营业。不比版本：行业步已按版本放行，未落地期间同帐单的桌台操作都被挡住（M3-a），
     * 其间只有点单等交易侧动作可能加版本，那不该让已挪好的占台落不了地。
     */
    private static void stillOpen(FnbCheck check) {
        if (!"OPEN".equals(check.getStatus())
                || !"OPEN".equals(check.getServiceState())) throw BizException.of(ErrorCode.CONFLICT);
    }

    /** 交易步已落地：把还在 RECOVERING 的操作记录改成 APPLIED。失败不影响本次结果，补做扫描会再改。 */
    private <T> T landed(String entity, String operationNo, T result) {
        try {
            land(entity, operationNo);
        } catch (RuntimeException ignored) {
            // 交由 recoverTableOperations 收尾。
        }
        return result;
    }

    private void land(String entity, String operationNo) {
        tableOps.mark(entity, operationNo, "APPLIED");
    }

    /**
     * 桌台操作补做的扫描（M3）：行业步已做、交易步超过 {@code olderThan} 仍没落地的换台、并台、部分清台。
     * 账单仍在营业就补上交易步（加版本、记日志与事件）；账单已结或作废就记为 FAILED，
     * 不改账单，占台交给清台扫描。返回处理的操作数。
     */
    public int recoverTableOperations(java.time.Duration olderThan, int limit) {
        var cutoff = RowTimes.local(Instant.now().minus(olderThan));
        var pending = tableOps.stalled(cutoff, limit);
        int done = 0;
        for (var row : pending) {
            String entity = row.getEntityNo(), store = row.getStoreNo(), number = row.getCheckNo();
            String outcome =
                    tx.execute(
                            status -> {
                                var check = find(entity, store, number, true);
                                if (applied(entity, number, row.getOperationNo())) return "APPLIED";
                                // 桌台一步已经做了：客人还在桌上（含结帐中）就把预点单这一步补上。
                                if (!CheckSettlementState.live(check.getStatus())
                                        || !"OPEN".equals(check.getServiceState())) return "FAILED";
                                update(check, "SYSTEM");
                                changed(
                                        check,
                                        "SYSTEM",
                                        row.getKind(),
                                        row.getReason(),
                                        null,
                                        row.getOperationNo(),
                                        row.getOperationNo());
                                return "APPLIED";
                            });
            tableOps.mark(entity, row.getOperationNo(), outcome);
            done++;
        }
        return done;
    }

    private void saveSeatRows(FnbCheck check, List<SeatReq> desired, String actor) {
        var history = seats.history(check.getEntityNo(), check.getCheckNo());
        // 有菜占着的座位不能删、不能改名：菜记的是座位号，改了就送错人。
        var used = checks.usedSeats(check.getEntityNo(), check.getCheckNo());
        var retained = new HashSet<String>();
        for (var input : desired) {
            FnbSeat row = null;
            if (input.seatNo() != null)
                row =
                        history.stream()
                                .filter(s -> s.getSeatNo().equals(input.seatNo()))
                                .findFirst()
                                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
            else
                row =
                        history.stream()
                                .filter(s -> s.getLabel().equals(input.label()))
                                .findFirst()
                                .orElse(null);
            if (row == null) {
                row = new FnbSeat();
                row.setEntityNo(check.getEntityNo());
                row.setCheckNo(check.getCheckNo());
                row.setSeatNo(BizKey.next("FSET"));
                row.setLabel(input.label());
                initialize(row, actor);
                seats.insert(row);
            } else {
                // Untraded free-label changes keep seat identity; uniqueness conflicts roll back
                // the whole request.
                if (!row.getLabel().equals(input.label()) || row.getDeleted() != 0) {
                    if (used.contains(row.getSeatNo()) && !row.getLabel().equals(input.label()))
                        throw BizException.of(ErrorCode.CONFLICT);
                    if (row.getVersion() == Long.MAX_VALUE
                            || seats.save(
                                            check.getEntityNo(),
                                            check.getCheckNo(),
                                            row.getSeatNo(),
                                            row.getVersion(),
                                            input.label(),
                                            0,
                                            actor,
                                            LocalDateTime.now())
                                    != 1) throw BizException.of(ErrorCode.CONFLICT);
                }
            }
            if (!retained.add(row.getSeatNo())) bad();
        }
        for (var row : history)
            if (row.getDeleted() == 0 && !retained.contains(row.getSeatNo())) {
                if (used.contains(row.getSeatNo())
                        || row.getVersion() == Long.MAX_VALUE
                        || seats.save(
                                        check.getEntityNo(),
                                        check.getCheckNo(),
                                        row.getSeatNo(),
                                        row.getVersion(),
                                        row.getLabel(),
                                        1,
                                        actor,
                                        LocalDateTime.now())
                                != 1) throw BizException.of(ErrorCode.CONFLICT);
            }
    }

    private void changed(
            FnbCheck check,
            String actor,
            String action,
            String reason,
            CheckVO before,
            String key,
            String operation) {
        changed(
                check,
                actor,
                action,
                reason,
                before,
                key,
                operation,
                before == null ? List.of() : seatViews(check),
                null);
    }

    private void changed(
            FnbCheck check,
            String actor,
            String action,
            String reason,
            CheckVO before,
            String key,
            String operation,
            List<SeatReq> beforeSeats,
            String resultJson) {
        var after = view(check);
        var afterSeats = seatViews(check);
        var row = new FnbOperationReceipt();
        row.setEntityNo(check.getEntityNo());
        row.setStoreNo(check.getStoreNo());
        row.setObjectType("CHECK");
        row.setObjectNo(check.getCheckNo());
        row.setOperationNo(operation);
        row.setAction(action);
        row.setOperatorNo(actor);
        row.setReason(reason);
        row.setRequestNo(
                FoodCommandFingerprint.hash(
                        FoodCommandFingerprint.scope(
                                action, check.getEntityNo(), check.getStoreNo()),
                        key));
        row.setRequestHash(
                before == null
                        ? null
                        : FoodCommandFingerprint.hash(
                                json.writeValueAsString(before),
                                json.writeValueAsString(beforeSeats)));
        row.setResultHash(
                FoodCommandFingerprint.hash(
                        json.writeValueAsString(after), json.writeValueAsString(afterSeats)));
        row.setResultJson(resultJson);
        initialize(row, actor);
        actions.insert(row);
        publisher.publish(
                new CheckChanged(
                        check.getEntityNo(),
                        check.getStoreNo(),
                        check.getCheckNo(),
                        action,
                        check.getVersion(),
                        operation,
                        before,
                        after,
                        reason,
                        beforeSeats,
                        afterSeats),
                new PublishOptions("FOOD_CHECK:" + check.getCheckNo(), 1));
    }

    private List<SeatReq> seatViews(FnbCheck check) {
        return seats
                .selectList(
                        Wrappers.<FnbSeat>lambdaQuery()
                                .eq(FnbSeat::getEntityNo, check.getEntityNo())
                                .eq(FnbSeat::getCheckNo, check.getCheckNo())
                                .orderByAsc(FnbSeat::getSeatNo))
                .stream()
                .map(row -> new SeatReq(row.getSeatNo(), row.getLabel(), null))
                .toList();
    }

    private void update(FnbCheck row, String actor) {
        if (row.getVersion() == Long.MAX_VALUE || checks.updateById(row) != 1)
            throw BizException.of(ErrorCode.CONFLICT);
    }

    private CheckVO view(FnbCheck check) {
        return view(check, active(check));
    }

    private CheckVO view(FnbCheck check, List<FnbTableOccupancy> active) {
        return new CheckVO(
                check.getCheckNo(),
                check.getStoreNo(),
                check.getBusinessDate(),
                check.getStatus(),
                check.getPayMode(),
                check.getPartySize(),
                tableNos(active),
                check.getVersion(),
                check.getServiceState());
    }

    private static List<String> tableNos(List<FnbTableOccupancy> active) {
        return TableOccupancyOperations.tableNos(active);
    }

    private static List<SeatReq> seatInputs(List<SeatReq> inputs, int party) {
        if (inputs == null || inputs.size() > 1000 || inputs.size() > party) bad();
        var normalized = new ArrayList<SeatReq>();
        var labels = new HashSet<String>();
        var ids = new HashSet<String>();
        for (var input : inputs) {
            if (input == null) bad();
            unverified(input.guestRef());
            String label = text(input.label(), 32);
            String number = input.seatNo();
            if (number != null) id(number);
            if (!labels.add(label) || number != null && !ids.add(number)) bad();
            normalized.add(new SeatReq(number, label, null));
        }
        normalized.sort(Comparator.comparing(SeatReq::label));
        return List.copyOf(normalized);
    }

    private static Map<String, Long> versions(List<TableVersionReq> inputs, int max) {
        if (inputs == null || inputs.size() > max) bad();
        var result = new TreeMap<String, Long>();
        for (var input : inputs) {
            if (input == null) bad();
            id(input.tableNo());
            version(input.version());
            if (result.put(input.tableNo(), input.version()) != null) bad();
        }
        return result;
    }

    private static List<String> numbers(Collection<String> inputs, int max) {
        if (inputs == null || inputs.size() > max) bad();
        var copy = new ArrayList<String>();
        for (String input : inputs) {
            id(input);
            copy.add(input);
        }
        if (new HashSet<>(copy).size() != copy.size()) bad();
        return copy.stream().sorted().toList();
    }

    private static void initialize(BaseEntity row, String actor) {
        row.setVersion(0L);
        row.setDeleted(0);
    }

    private static void payMode(String mode) {
        if (!"PREPAY".equals(mode) && !"POSTPAY".equals(mode)) bad();
    }

    private static void unverified(String ref) {
        if (ref != null && !ref.isBlank()) throw BizException.of(ErrorCode.FORBIDDEN);
    }

    private static void scope(String entity, String store) {
        id(entity);
        id(store);
    }

    private static void id(String value) {
        text(value, 32);
    }

    private static void version(Long value) {
        if (value == null || value < 0) bad();
    }

    private static int page(Integer value) {
        if (value != null && value < 1) bad();
        return value == null ? 1 : value;
    }

    private static int size(Integer value) {
        if (value != null && (value < 1 || value > 100)) bad();
        return value == null ? 20 : value;
    }

    private static String text(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max) bad();
        return value.trim();
    }

    private static void bad() {
        throw BizException.of(ErrorCode.BAD_REQUEST);
    }
}

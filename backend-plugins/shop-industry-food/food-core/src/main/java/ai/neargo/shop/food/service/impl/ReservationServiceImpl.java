package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.food.service.support.ReservationRefusal;
import ai.neargo.shop.food.service.support.RowTimes;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.food.service.support.ReservationPreorderLifecycle;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.dto.CheckVO;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.GetPolicyQuery;
import ai.neargo.shop.food.dto.ListReservationsQuery;
import ai.neargo.shop.food.dto.OpenCheckReq;
import ai.neargo.shop.food.dto.ReservationContracts.ArriveReq;
import ai.neargo.shop.food.dto.ReservationContracts.ChangeReq;
import ai.neargo.shop.food.dto.ReservationContracts.CreateReq;
import ai.neargo.shop.food.dto.ReservationContracts.DetailVO;
import ai.neargo.shop.food.dto.ReservationContracts.TransitionReq;
import ai.neargo.shop.food.dto.ReservationVO;
import ai.neargo.shop.food.dto.TableVersionReq;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbReservation;
import ai.neargo.shop.food.entity.FnbReservationTable;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReservationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableAreaMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.mapper.ReservationTableMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.policy.TableResourceLocks;
import ai.neargo.shop.food.service.CheckService;
import ai.neargo.shop.food.service.ReservationService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.job.RecoveryBatch;
import ai.neargo.shop.job.RecoveryBatch.Outcome;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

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

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Bounded local FOOD allocations share the existing real table arbiter; external holds stay outside
 * this authority.
 */
@Service
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
public class ReservationServiceImpl implements ReservationService {
    private ServiceFormServiceImpl serviceForms;

    @Autowired(required = false)
    public void setServiceForms(ServiceFormServiceImpl forms) {
        serviceForms = forms;
    }

    private ReservationPreorderLifecycle preorderLifecycle;

    @Autowired(required = false)
    public void setPreorderLifecycle(ReservationPreorderLifecycle lifecycle) {
        this.preorderLifecycle = lifecycle;
    }

    private final ReservationMapper reservations;
    private final ReservationTableMapper memberships;
    private final TableMapper tables;
    private final TableOccupancyMapper occupancies;
    private final OperationReceiptMapper actions;
    private final CheckService checks;
    private final StoreOperationService policies;
    private final RequestIdempotencyPort idem;
    private final ObjectMapper json;
    private final StoreCardQueryPort stores;
    private final TableResourceLocks locks;
    private final Clock clock;
    /** 订位、订位桌、桌台锁：行业库（ADR-068 修订二）。 */
    private final TransactionTemplate tx;
    /** 预点单、服务单、请求回执与审计：交易侧（今天交易句柄未绑定时即主库）。 */
    private final TransactionTemplate tradeTx;

    public ReservationServiceImpl(
            ReservationMapper reservations,
            ReservationTableMapper memberships,
            TableAreaMapper areas,
            TableMapper tables,
            TableOccupancyMapper occupancies,
            OperationReceiptMapper actions,
            CheckService checks,
            StoreOperationService policies,
            RequestIdempotencyPort idem,
            ObjectMapper json,
            StoreCardQueryPort stores,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager tradeManager,
            Clock clock) {
        this.reservations = reservations;
        this.clock = clock;
        this.memberships = memberships;
        this.occupancies = occupancies;
        this.actions = actions;
        this.checks = checks;
        this.policies = policies;
        this.idem = idem;
        this.json = json;
        this.stores = stores;
        this.tables = tables;
        locks = new TableResourceLocks(areas, tables);
        tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tradeTx = new TransactionTemplate(tradeManager);
        tradeTx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER, readOnly = true)
    public DetailVO get(String entity, String store, String number) {
        scope(entity, store);
        id(number);
        var row = find(entity, store, number, false);
        return new DetailVO(view(row, true), tableNos(row));
    }

    @Override
    public DetailVO create(String entity, String store, String actor, CreateReq req, String key) {
        validate(req);
        return write(
                "RESERVATION_CREATE",
                entity,
                store,
                actor,
                key,
                req,
                () -> {
                    var created = transaction(() -> {
                        String requestKey =
                                FoodCommandFingerprint.hash(
                                        FoodCommandFingerprint.scope(
                                                "RESERVATION_CREATE", entity, store),
                                        actor,
                                        key);
                        String requestHash = FoodCommandFingerprint.hash(json.writeValueAsString(req));
                        var previous =
                                reservations.selectList(
                                        Wrappers.<FnbReservation>lambdaQuery()
                                                .eq(FnbReservation::getEntityNo, entity)
                                                .eq(FnbReservation::getStoreNo, store)
                                                .eq(FnbReservation::getRequestKey, requestKey));
                        if (!previous.isEmpty()) {
                            if (!requestHash.equals(previous.getFirst().getRequestHash())) conflict();
                            return new Written(previous.getFirst(), false);
                        }
                        future(req);
                        allocate(entity, store, req, null);
                        var row = new FnbReservation();
                        row.setEntityNo(entity);
                        row.setStoreNo(store);
                        row.setCreatedBy(actor);
                        row.setUpdatedBy(actor);
                        row.setRequestKey(requestKey);
                        row.setRequestHash(requestHash);
                        row.setReservationNo(BizKey.next("FRSV"));
                        row.setStatus("CONFIRMED");
                        row.setVersion(0L);
                        apply(row, req);
                        reservations.insert(row);
                        replace(row, chosen(req), actor);
                        return new Written(row, true);
                    });
                    if (created.fresh()) audit(created.row(), actor, "RESERVATION_CREATE", null, key);
                    return transaction(() -> detail(created.row()));
                });
    }

    @Override
    public DetailVO change(
            String entity, String store, String actor, String number, ChangeReq req, String key) {
        id(number);
        if (req == null) bad();
        version(req.version());
        validate(req.appointment());
        text(req.reason(), 255);
        return write(
                "RESERVATION_CHANGE",
                entity,
                store,
                actor,
                key,
                List.of(number, req),
                () -> {
                    var row = transaction(() -> {
                        var current = mutable(entity, store, number, req.version());
                        // 已经过了预约时间、桌子还没空的，时间不动就还能换桌
                        if (!sameStart(current, req.appointment()) || !req.appointment().endAt().isAfter(clock.instant()))
                            future(req.appointment());
                        allocate(entity, store, req.appointment(), current);
                        apply(current, req.appointment());
                        update(current, actor);
                        replace(current, chosen(req.appointment()), actor);
                        return current;
                    });
                    audit(row, actor, "RESERVATION_CHANGE", req.reason(), key);
                    return transaction(() -> detail(row));
                });
    }

    @Override
    public DetailVO cancel(
            String entity,
            String store,
            String actor,
            String number,
            TransitionReq req,
            String key) {
        return transition(entity, store, actor, number, req, key, "CANCELLED");
    }

    @Override
    public DetailVO noShow(
            String entity,
            String store,
            String actor,
            String number,
            TransitionReq req,
            String key) {
        return transition(entity, store, actor, number, req, key, "NO_SHOW");
    }

    private DetailVO transition(
            String entity,
            String store,
            String actor,
            String number,
            TransitionReq req,
            String key,
            String target) {
        id(number);
        if (req == null) bad();
        version(req.version());
        text(req.reason(), 255);
        return write(
                "RESERVATION_" + target,
                entity,
                store,
                actor,
                key,
                List.of(number, req),
                () -> {
                    String operation = "RESERVATION_" + target;
                    var current = transaction(() -> find(entity, store, number, false));
                    // 上一次行业库已提交、交易侧（清理、审计、回执）回滚：版本恰好前进一步、没有这条审计，补做交易侧。
                    boolean resumed = target.equals(current.getStatus())
                            && current.getVersion() == req.version() + 1
                            && !audited(current, operation);
                    if (!resumed && ("NO_SHOW".equals(target) && UtcTime.nowTruncatedToMillis(clock).isBefore(noShowFrom(current))
                            || !req.version().equals(current.getVersion()))) conflict();
                    // 交易侧先做（在本交易事务里），行业库状态最后写；行业步失败时交易侧随之回滚。
                    if (preorderLifecycle != null)
                        preorderLifecycle.cancelled(entity, store, number, actor, req.reason());
                    if (serviceForms != null)
                        serviceForms.reservationTransition(entity, store, number, target, actor);
                    var row = resumed ? current : transaction(() -> {
                        var locked = mutable(entity, store, number, req.version());
                        locks.lock(entity, store, tableNos(locked), null, false);
                        if ("NO_SHOW".equals(target) && UtcTime.nowTruncatedToMillis(clock).isBefore(noShowFrom(locked))) conflict();
                        locked.setStatus(target);
                        update(locked, actor);
                        return locked;
                    });
                    audit(row, actor, operation, req.reason(), key);
                    return transaction(() -> detail(row));
                });
    }

    /**
     * 订位到店（ADR-068 修订二）：① 业务域把订位标为已到店（锁桌、核对时段与重叠）；② 补偿开台（先占桌、后建账单）；
     * ③ 业务域把账单号挂到订位上。开台被明确拒绝时把订位退回原状态并抛出；结果不明时订位保持已到店、未挂账单，
     * 用同一请求重试即可接上（开台按请求键重放）。
     */
    @Override
    public DetailVO arrive(
            String entity, String store, String actor, String number, ArriveReq req, String key) {
        id(number);
        if (req == null) bad();
        version(req.version());
        var supplied = versions(req.tables());
        var previous = new java.util.concurrent.atomic.AtomicReference<String>();
        var arrived =
                write(
                        "RESERVATION_ARRIVE",
                        entity,
                        store,
                        actor,
                        key,
                        List.of(number, req),
                        () -> transaction(() -> {
                            var pending = find(entity, store, number, true);
                            // 上次已标到店、开台结果不明（未挂帐单）：任何店员用当前版本都可以接着开台。
                            if ("ARRIVED".equals(pending.getStatus()) && pending.getCheckNo() == null
                                    && req.version().equals(pending.getVersion())) {
                                previous.set("CONFIRMED");
                                return detail(pending);
                            }
                            var row = mutable(entity, store, number, req.version());
                            var assigned = tableNos(row);
                            if (!supplied.keySet().equals(Set.copyOf(assigned))) bad();
                            var at = UtcTime.nowTruncatedToMillis(clock);
                            if (at.isBefore(row.getStartAt().minus(EARLIEST_ARRIVAL)) || !at.isBefore(row.getEndAt())) conflict();
                            locks.lock(entity, store, assigned, supplied, true);
                            // The original appointment interval remains the admission boundary for this
                            // bounded handoff.
                            for (String table : assigned) {
                                if (memberships.overlaps(
                                                entity,
                                                store,
                                                table,
                                                row.getStartAt(),
                                                row.getEndAt(),
                                                number)
                                        > 0) throw ReservationRefusal.TABLE_RESERVED.refused();
                            }
                            payPolicy(entity, store, at);
                            previous.set(row.getStatus());
                            row.setStatus("ARRIVED");
                            update(row, actor);
                            return detail(row);
                        }));
        var row = transaction(() -> find(entity, store, number, false));
        // 这次入座的桌后来被取消开桌，旧请求才重送过来：不再开台
        if (arrived.reservation().version() < unseatedAt(row)) return transaction(() -> detail(row));
        if (row.getCheckNo() != null) return transaction(() -> detail(find(entity, store, number, false)));
        String pay = payPolicy(entity, store, UtcTime.nowTruncatedToMillis(clock));
        // 帐单号按开台人 + 订位号派生：沿用标到店的人（换店员续开时也命中同一张帐单，回收也按它找）。
        String opener = row.getUpdatedBy() == null ? actor : row.getUpdatedBy();
        final CheckVO check;
        try {
            var opened =
                    checks.openReservedCheck(
                            entity,
                            store,
                            opener,
                            new OpenCheckReq(
                                    tableNos(row),
                                    row.getPartySize(),
                                    pay,
                                    null,
                                    req.tables(),
                                    "EXCLUSIVE",
                                    List.of(),
                                    null),
                            openingKey(row),
                            row.getEndAt().toInstant(ZoneOffset.UTC));
            check = opened == null ? null : opened.check();
        } catch (BizException rejected) {
            if (previous.get() != null)
                transaction(
                        () -> {
                            var current = find(entity, store, number, true);
                            if ("ARRIVED".equals(current.getStatus()) && current.getCheckNo() == null) {
                                current.setStatus(previous.get());
                                update(current, actor);
                            }
                            return null;
                        });
            throw whyNotSeated(row, rejected);
        }
        if (check == null
                || !store.equals(check.storeNo())
                || check.partySize() != row.getPartySize()
                || !pay.equals(check.payMode())) conflict();
        return transaction(
                () -> {
                    var current = find(entity, store, number, true);
                    if (current.getCheckNo() == null) {
                        // 开台后、挂帐单前，别人已经接着入座又取消了
                        if (unseatedAt(current) > row.getVersion()) return detail(current);
                        // 第 ① 步可能是按回执重放的（开台曾被拒、订位已退回）：只给仍有效的订位挂帐单，并标为已到店。
                        if (!Set.of("HELD", "CONFIRMED", "ARRIVED").contains(current.getStatus())) conflict();
                        current.setStatus("ARRIVED");
                        current.setCheckNo(check.checkNo());
                        update(current, actor);
                        audit(current, actor, "RESERVATION_ARRIVE", null, key);
                    } else if (!check.checkNo().equals(current.getCheckNo())) conflict();
                    return detail(current);
                });
    }

    private final java.util.concurrent.atomic.AtomicReference<String> arrivalCursor =
            new java.util.concurrent.atomic.AtomicReference<>("");

    /**
     * 到店回收：已标到店、超过 {@code grace} 仍没挂帐单的订位（第 ② 步开台后进程中断、无人重试）。
     * 按标到店的人派生的帐单号去找：帐单在就挂上，不在就退回 CONFIRMED（占台由开台补偿结束）。
     * 按订位号游标逐页扫，返回处理的订位数。
     */
    public int recoverArrivals(Duration grace, int limit) {
        var cutoff = RowTimes.local(clock.instant().minus(grace));
        var page =
                reservations.selectList(
                        Wrappers.<FnbReservation>lambdaQuery()
                                .eq(FnbReservation::getStatus, "ARRIVED")
                                .isNull(FnbReservation::getCheckNo)
                                .lt(FnbReservation::getUpdatedAt, cutoff)
                                .gt(FnbReservation::getReservationNo, arrivalCursor.get())
                                .orderByAsc(FnbReservation::getReservationNo)
                                .last("LIMIT " + limit));
        arrivalCursor.set(page.size() < limit ? "" : page.getLast().getReservationNo());
        int handled = 0;
        for (var pending : page) {
            String entity = pending.getEntityNo(), store = pending.getStoreNo();
            String number = pending.getReservationNo();
            String opener = pending.getUpdatedBy();
            if (opener == null) continue;
            String reserved =
                    ai.neargo.shop.food.service.support.CommandBusinessKey.derive(
                            "FCHK", "OPEN_RESERVED_CHECK", entity, store, opener, openingKey(pending));
            final boolean exists;
            try {
                exists = present(entity, store, reserved);
            } catch (BizException unknown) {
                continue;
            }
            var done =
                    transaction(
                            () -> {
                                var row = find(entity, store, number, true);
                                if (!"ARRIVED".equals(row.getStatus())
                                        || row.getCheckNo() != null
                                        || !pending.getVersion().equals(row.getVersion())) return null;
                                if (exists) row.setCheckNo(reserved);
                                else row.setStatus("CONFIRMED");
                                update(row, "SYSTEM");
                                return row;
                            });
            if (done == null) continue;
            if (exists)
                tradeTx.executeWithoutResult(
                        status -> audit(done, "SYSTEM", "RESERVATION_ARRIVE", "RECOVERED", "recover:" + reserved));
            handled++;
        }
        return handled;
    }

    /**
     * 没点过菜就取消开桌：坐在这张帐单上的预订回到待到店，之后能再入座、取消、标未到。
     * 帐单作废由帐单一侧先做完再叫这里；预订已经不在这张帐单上的不动，所以重送、同时做都只退回一次。
     */
    public boolean unseat(String entity, String store, String checkNo, String actor) {
        var seated = seatedOn(entity, List.of(checkNo)).stream()
                .filter(row -> store.equals(row.getStoreNo())).findFirst().orElse(null);
        if (seated == null) return false;
        return transaction(() -> {
            var row = find(entity, store, seated.getReservationNo(), true);
            if (!"ARRIVED".equals(row.getStatus()) || !checkNo.equals(row.getCheckNo())) return false;
            var held = tableNos(row);
            locks.lock(entity, store, held, null, false);
            // 坐着的这段时间订给别人的桌不抢回来：两笔同时占一张桌，谁都入不了座
            var kept = held.stream()
                    .filter(table -> memberships.overlaps(entity, store, table, row.getStartAt(), row.getEndAt(),
                            row.getReservationNo()) == 0)
                    .toList();
            if (kept.size() < held.size()) replace(row, kept, actor);
            row.setStatus("CONFIRMED");
            row.setCheckNo(null);
            update(row, actor);
            if (preorderLifecycle != null)
                preorderLifecycle.unseated(entity, store, row.getReservationNo(), actor);
            audit(row, actor, UNSEATED, null, checkNo + ":" + row.getVersion(),
                    json.writeValueAsString(new Unseated(row.getVersion())));
            return true;
        });
    }

    /** 这些帐单里，还有预订坐着的 */
    Set<String> seatedChecks(String entity, List<String> checkNos) {
        return seatedOn(entity, checkNos).stream().map(FnbReservation::getCheckNo)
                .collect(java.util.stream.Collectors.toSet());
    }

    private List<FnbReservation> seatedOn(String entity, List<String> checkNos) {
        return reservations.selectList(
                Wrappers.<FnbReservation>lambdaQuery()
                        .eq(FnbReservation::getEntityNo, entity)
                        .in(FnbReservation::getCheckNo, checkNos)
                        .eq(FnbReservation::getStatus, "ARRIVED"));
    }

    private static final String UNSEATED = "RESERVATION_UNSEATED";

    /** 退回待到店那一刻的版本，存在操作记录里 */
    private record Unseated(long version) { }

    /** 最近一次取消开桌退回时的版本；没退回过是 0 */
    private long unseatedAt(FnbReservation row) {
        var last = actions.selectList(audits(row, UNSEATED).orderByDesc(FnbOperationReceipt::getId).last("LIMIT 1"));
        return last.isEmpty() ? 0 : json.readValue(last.getFirst().getResultJson(), Unseated.class).version();
    }

    /** 开台的请求键：同一次入座重送、后台接着做都一样；取消开桌之后再入座要换一把，不然拿回的是作废的那张帐单 */
    private String openingKey(FnbReservation row) {
        long back = unseatedAt(row);
        return "RSV-" + row.getReservationNo() + (back == 0 ? "" : "-" + back);
    }

    private final java.util.concurrent.atomic.AtomicReference<String> transitionCursor =
            new java.util.concurrent.atomic.AtomicReference<>("");

    /**
     * 取消、未到的交易侧回收：行业库已是 CANCELLED / NO_SHOW、却没有对应审计的订位（行业步提交后交易事务回滚、
     * 店员没有重试）。在交易事务里补做预点单清理、到店单取消与审计（{@code SYSTEM}），之后它们占的时段容量照常释放。
     * 只看一天内变动、超过 {@code grace} 的；按订位号游标逐页扫，单条失败留到下一轮。返回补做的订位数。
     */
    public int recoverTransitions(Duration grace, int limit) {
        var cutoff = RowTimes.local(clock.instant().minus(grace));
        var page =
                reservations.selectList(
                        Wrappers.<FnbReservation>lambdaQuery()
                                .in(FnbReservation::getStatus, List.of("CANCELLED", "NO_SHOW"))
                                .lt(FnbReservation::getUpdatedAt, cutoff)
                                .gt(FnbReservation::getUpdatedAt, cutoff.minusDays(1))
                                .gt(FnbReservation::getReservationNo, transitionCursor.get())
                                .orderByAsc(FnbReservation::getReservationNo)
                                .last("LIMIT " + limit));
        transitionCursor.set(page.size() < limit ? "" : page.getLast().getReservationNo());
        return RecoveryBatch.run(page, ended -> {
            String operation = "RESERVATION_" + ended.getStatus();
            String entity = ended.getEntityNo(), store = ended.getStoreNo(), number = ended.getReservationNo();
            if (audited(ended, operation)) return Outcome.SKIPPED;
            tradeTx.executeWithoutResult(
                    status -> {
                        if (preorderLifecycle != null)
                            preorderLifecycle.cancelled(entity, store, number, "SYSTEM", "RECOVERED");
                        if (serviceForms != null)
                            serviceForms.reservationTransition(entity, store, number, ended.getStatus(), "SYSTEM");
                        audit(ended, "SYSTEM", operation, "RECOVERED", "recover:" + number);
                    });
            return Outcome.DONE;
        }, (ended, failed) -> LOG.warn("reservation {} trade cleanup recovery skipped", ended.getReservationNo(), failed))
                .done();
    }

    /** 客人最多早到多久还能标到店（2026-12-23 用户确认）；桌子能不能坐由开台那一步按现在到订位结束查。 */
    private static final Duration EARLIEST_ARRIVAL = Duration.ofHours(1);
    /** 过了预约开始时间多久可以标「未到」（用户 2026-12-26）；标了之后桌子就放出来 */
    private static final Duration NO_SHOW_AFTER = Duration.ofMinutes(15);
    /** 桌上有客人时，多久以内开始的预订不收；正好这么久照收（用户 2026-12-26） */
    private static final Duration SEATED_TABLE_BLOCKS = Duration.ofHours(3);
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(ReservationServiceImpl.class);

    /** 帐单不存在返回 false；其它失败（结果不明）原样抛出，本轮跳过。 */
    private boolean present(String entity, String store, String checkNo) {
        try {
            return checks.getCheck(entity, store, checkNo) != null;
        } catch (BizException missing) {
            if (missing.errorCode() == ErrorCode.NOT_FOUND) return false;
            throw missing;
        }
    }

    private String payPolicy(String entity, String store, LocalDateTime at) {
        var policy = policies.getPolicy(entity, store, new GetPolicyQuery(at.toInstant(ZoneOffset.UTC)));
        if (policy == null
                || !("PREPAY".equals(policy.payPolicy()) || "POSTPAY".equals(policy.payPolicy())))
            conflict();
        return policy.payPolicy();
    }

    private <T> T transaction(Supplier<T> work) {
        try {
            return tx.execute(status -> work.get());
        } catch (ConcurrencyFailureException | DuplicateKeyException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private DetailVO write(
            String operation,
            String entity,
            String store,
            String actor,
            String key,
            Object input,
            Supplier<DetailVO> body) {
        scope(entity, store);
        text(actor, 32);
        text(key, 128);
        var card = stores.cards(List.of(store)).get(store);
        boolean requiresActive =
                !Set.of("RESERVATION_CANCELLED", "RESERVATION_NO_SHOW").contains(operation);
        if (card == null || !entity.equals(card.entityNo()) || requiresActive && !card.active())
            throw BizException.of(ErrorCode.FORBIDDEN);
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Reservation commands own the primary transaction");
        String hash = FoodCommandFingerprint.hash(json.writeValueAsString(input));
        try {
            // 回执在最外层（平台库）、交易事务在内：交易提交后才写结果，交易步失败由回执端口释放占位（A 组）。
            return idem.execute(
                    key,
                    FoodCommandFingerprint.scope(operation, entity, store),
                    actor,
                    hash,
                    DetailVO.class,
                    () -> tradeTx.execute(status -> body.get()));
        } catch (ConcurrencyFailureException | DuplicateKeyException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private record Written(FnbReservation row, boolean fresh) { }

    private boolean audited(FnbReservation row, String operation) {
        return actions.selectCount(audits(row, operation)) > 0;
    }

    private static com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FnbOperationReceipt> audits(
            FnbReservation row, String operation) {
        return Wrappers.<FnbOperationReceipt>lambdaQuery()
                .eq(FnbOperationReceipt::getEntityNo, row.getEntityNo())
                .eq(FnbOperationReceipt::getStoreNo, row.getStoreNo())
                .eq(FnbOperationReceipt::getObjectType, "RESERVATION")
                .eq(FnbOperationReceipt::getObjectNo, row.getReservationNo())
                .eq(FnbOperationReceipt::getAction, operation);
    }

    private FnbReservation find(String entity, String store, String number, boolean lock) {
        var rows =
                reservations.selectList(
                        Wrappers.<FnbReservation>lambdaQuery()
                                .eq(FnbReservation::getEntityNo, entity)
                                .eq(FnbReservation::getStoreNo, store)
                                .eq(FnbReservation::getReservationNo, number)
                                .last(lock ? "LIMIT 1 FOR UPDATE" : "LIMIT 1"));
        if (rows.isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
        return rows.getFirst();
    }

    private FnbReservation mutable(String entity, String store, String number, Long version) {
        var row = find(entity, store, number, true);
        if (!version.equals(row.getVersion())) conflict();
        if (!Set.of("HELD", "CONFIRMED").contains(row.getStatus())) conflict();
        // Historical rows without a real local allocation cannot be promoted into this authority.
        if (row.getResourceHoldNo() != null
                || row.getDepositRef() != null
                || row.getBuyerNo() != null
                // 取消开桌退回来时桌已订给别人的，桌位可以是空的：能改桌、取消、标未到
                || tableNos(row).isEmpty() && unseatedAt(row) == 0) throw BizException.of(ErrorCode.FORBIDDEN);
        return row;
    }

    private List<String> tableNos(FnbReservation row) {
        return memberships
                .selectList(
                        Wrappers.<FnbReservationTable>lambdaQuery()
                                .eq(FnbReservationTable::getEntityNo, row.getEntityNo())
                                .eq(FnbReservationTable::getStoreNo, row.getStoreNo())
                                .eq(FnbReservationTable::getReservationNo, row.getReservationNo())
                                .orderByAsc(FnbReservationTable::getTableNo))
                .stream()
                .map(FnbReservationTable::getTableNo)
                .toList();
    }

    /** @param own 正在改的那笔；新建为空 */
    private void allocate(String entity, String store, CreateReq req, FnbReservation own) {
        var supplied = versions(req.tables());
        var previous = own == null ? List.<String>of() : tableNos(own);
        // 桌上的客人不知道几点走，只挡快要开始的（用户 2026-12-26，清单第 117 项）
        boolean soon = req.startAt().isBefore(clock.instant().truncatedTo(ChronoUnit.MILLIS).plus(SEATED_TABLE_BLOCKS));
        boolean sameStart = own != null && sameStart(own, req);
        var locked =
                locks.lock(
                        entity,
                        store,
                        Stream.concat(previous.stream(), supplied.keySet().stream())
                                .distinct()
                                .toList(),
                        null,
                        true);
        long capacity = 0;
        for (var table : locked) {
            if (!supplied.containsKey(table.getTableNo())) continue;
            if (!table.getVersion().equals(supplied.get(table.getTableNo())))
                throw ReservationRefusal.TABLE_CHANGED.refused();
            if (table.getResourceNo() != null) throw BizException.of(ErrorCode.FORBIDDEN);
            if (table.getCapacity() == null || table.getCapacity() < 1) conflict();
            // 时间没动、桌也没换的（只改人数、姓名）不算新占一张桌
            boolean held = sameStart && previous.contains(table.getTableNo());
            if (soon && !held && seated(entity, table.getTableNo())) throw ReservationRefusal.TABLE_IN_USE.refused();
            if (memberships.overlaps(
                            entity,
                            store,
                            table.getTableNo(),
                            UtcTime.of(req.startAt()),
                            UtcTime.of(req.endAt()),
                            own == null ? null : own.getReservationNo())
                    > 0) throw ReservationRefusal.TABLE_RESERVED.refused();
            capacity += table.getCapacity();
        }
        if (capacity < req.partySize()) throw ReservationRefusal.TABLE_TOO_SMALL.refused();
    }

    private static boolean sameStart(FnbReservation row, CreateReq req) {
        return UtcTime.of(req.startAt()).equals(row.getStartAt());
    }

    private boolean seated(String entity, String table) {
        return occupancies.selectCount(
                        Wrappers.<FnbTableOccupancy>lambdaQuery()
                                .eq(FnbTableOccupancy::getEntityNo, entity)
                                .eq(FnbTableOccupancy::getTableNo, table)
                                .isNull(FnbTableOccupancy::getEndedAt))
                > 0;
    }

    /** 开台被拒时告诉店员是哪一种：桌上有客人、待清。说不出原因的原样抛。 */
    private BizException whyNotSeated(FnbReservation row, BizException rejected) {
        if (rejected.errorCode() != ErrorCode.CONFLICT) return rejected;
        var assigned = tableNos(row);
        if (assigned.stream().anyMatch(table -> seated(row.getEntityNo(), table)))
            return ReservationRefusal.TABLE_IN_USE.refused();
        boolean toClean = !assigned.isEmpty() && tables.selectList(
                        Wrappers.<FnbTable>lambdaQuery()
                                .eq(FnbTable::getEntityNo, row.getEntityNo())
                                .eq(FnbTable::getStoreNo, row.getStoreNo())
                                .in(FnbTable::getTableNo, assigned)).stream()
                .anyMatch(table -> FnbTable.TO_CLEAN.equals(table.getTurnoverState()));
        return toClean ? ReservationRefusal.TABLE_TO_CLEAN.refused() : rejected;
    }

    private static List<String> chosen(CreateReq req) {
        return req.tables().stream().map(TableVersionReq::tableNo).toList();
    }

    private void replace(FnbReservation row, List<String> selected, String actor) {
        // Membership is derived configuration; transactional outbox facts retain prior selections.
        memberships.clear(row.getEntityNo(), row.getStoreNo(), row.getReservationNo());
        for (var table : selected) {
            var membership = new FnbReservationTable();
            membership.setEntityNo(row.getEntityNo());
            membership.setStoreNo(row.getStoreNo());
            membership.setReservationNo(row.getReservationNo());
            membership.setTableNo(table);
            membership.setVersion(0L);
            membership.setCreatedBy(actor);
            membership.setUpdatedBy(actor);
            memberships.insert(membership);
        }
    }

    private void apply(FnbReservation row, CreateReq req) {
        row.setPartySize(req.partySize());
        row.setStartAt(UtcTime.of(req.startAt()));
        row.setEndAt(UtcTime.of(req.endAt()));
        row.setContactRef(req.contactRef().trim());
        if (req.contactPhone() != null)
            row.setContactPhone(req.contactPhone().isBlank() ? null : req.contactPhone().trim());
        if (req.note() != null) row.setNote(req.note().isBlank() ? null : req.note().trim());
    }

    private void update(FnbReservation row, String actor) {
        row.setUpdatedBy(actor);
        if (row.getVersion() == Long.MAX_VALUE || reservations.updateById(row) != 1) conflict();
    }

    /** 写接口与操作记录用的：不带姓名、电话、备注。 */
    private DetailVO detail(FnbReservation row) {
        return new DetailVO(view(row, false), tableNos(row));
    }

    private static ReservationVO view(FnbReservation row, boolean contact) {
        return new ReservationVO(
                row.getReservationNo(),
                row.getPartySize(),
                row.getStartAt().toInstant(ZoneOffset.UTC),
                row.getEndAt().toInstant(ZoneOffset.UTC),
                row.getStatus(),
                row.getDepositRef(),
                row.getCheckNo(),
                row.getVersion(),
                contact ? row.getContactRef() : null,
                contact ? row.getContactPhone() : null,
                noShowFrom(row).toInstant(ZoneOffset.UTC),
                contact ? row.getNote() : null);
    }

    /** 不等到时段结束之后：时段比 15 分钟短的，结束就能标。 */
    private static LocalDateTime noShowFrom(FnbReservation row) {
        var late = row.getStartAt().plus(NO_SHOW_AFTER);
        return late.isBefore(row.getEndAt()) ? late : row.getEndAt();
    }

    private void audit(
            FnbReservation row, String actor, String operation, String reason, String key) {
        audit(row, actor, operation, reason, key, null);
    }

    private void audit(
            FnbReservation row, String actor, String operation, String reason, String key, String result) {
        var action = new FnbOperationReceipt();
        action.setEntityNo(row.getEntityNo());
        action.setStoreNo(row.getStoreNo());
        action.setOperationNo(BizKey.next("FACT"));
        action.setObjectType("RESERVATION");
        action.setCreatedBy(actor);
        action.setUpdatedBy(actor);
        action.setObjectNo(row.getReservationNo());
        action.setAction(operation);
        action.setOperatorNo(actor);
        action.setRequestNo(
                FoodCommandFingerprint.hash(
                        FoodCommandFingerprint.scope(
                                operation, row.getEntityNo(), row.getStoreNo()),
                        key));
        action.setReason(reason);
        action.setResultHash(FoodCommandFingerprint.hash(json.writeValueAsString(detail(row))));
        action.setResultJson(result);
        actions.insert(action);
    }

    private static Map<String, Long> versions(List<TableVersionReq> rows) {
        if (rows == null || rows.isEmpty() || rows.size() > 100) bad();
        var result = new HashMap<String, Long>();
        for (var row : rows) {
            if (row == null) bad();
            id(row.tableNo());
            version(row.version());
            if (result.put(row.tableNo(), row.version()) != null) bad();
        }
        return result;
    }

    private static void validate(CreateReq req) {
        if (req == null
                || req.partySize() == null
                || req.partySize() < 1
                || req.partySize() > 1000
                || !timestamp(req.startAt())
                || !timestamp(req.endAt())
                || !req.startAt().isBefore(req.endAt())
                || Duration.between(req.startAt(), req.endAt()).compareTo(Duration.ofDays(1)) > 0)
            bad();
        text(req.contactRef(), 64);
        versions(req.tables());
    }

    private void future(CreateReq req) {
        if (!req.startAt().isAfter(clock.instant())) bad();
    }


    private static void scope(String entity, String store) {
        if (entity == null
                || entity.isBlank()
                || entity.length() > 32
                || store == null
                || store.isBlank()
                || store.length() > 32) throw BizException.of(ErrorCode.FORBIDDEN);
    }

    private static void id(String value) {
        text(value, 32);
    }

    private static void text(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max) bad();
    }

    private static void version(Long value) {
        if (value == null || value < 0) bad();
    }

    private static void bad() {
        throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static void conflict() {
        throw BizException.of(ErrorCode.CONFLICT);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER, readOnly = true)
    public PageData<ReservationVO> listReservations(
            String entity, String store, ListReservationsQuery query) {
        if (entity == null
                || entity.isBlank()
                || entity.length() > 32
                || store == null
                || store.isBlank()
                || store.length() > 32
                || query == null
                || !timestamp(query.from())
                || !timestamp(query.to())
                || !query.from().isBefore(query.to())) throw BizException.of(ErrorCode.BAD_REQUEST);
        int page = query.page() == null ? 1 : query.page();
        int size = query.size() == null ? 20 : query.size();
        if (page < 1
                || size < 1
                || size > 100
                || query.status() != null
                        && !Set.of("HELD", "CONFIRMED", "ARRIVED", "CANCELLED", "NO_SHOW")
                                .contains(query.status()))
            throw BizException.of(ErrorCode.BAD_REQUEST);
        var filter =
                Wrappers.<FnbReservation>lambdaQuery()
                        .eq(FnbReservation::getEntityNo, entity)
                        .eq(FnbReservation::getStoreNo, store)
                        .lt(FnbReservation::getStartAt, UtcTime.of(query.to()))
                        .gt(FnbReservation::getEndAt, UtcTime.of(query.from()))
                        .eq(query.status() != null, FnbReservation::getStatus, query.status())
                        .orderByAsc(FnbReservation::getStartAt)
                        .orderByAsc(FnbReservation::getReservationNo);
        var result = reservations.selectPage(new Page<FnbReservation>(page, size), filter);
        return PageData.of(
                result.getRecords().stream()
                        .map(row -> view(row, true))
                        .toList(),
                result.getTotal(),
                page,
                size);
    }

    private static boolean timestamp(Instant at) {
        return at != null
                && at.getNano() % 1_000_000 == 0
                && !at.isBefore(Instant.parse("1000-01-01T00:00:00Z"))
                && !at.isAfter(Instant.parse("9999-12-31T23:59:59.999Z"));
    }
}

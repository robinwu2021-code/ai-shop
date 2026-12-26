package ai.neargo.shop.food.service.impl;

import java.util.stream.Collectors;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.food.dto.BusinessCloseContracts.DaysReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.DayClosing;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.food.dto.BusinessCloseContracts;
import ai.neargo.shop.food.dto.BusinessCloseContracts.AdjustmentReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.AdjustmentVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ApproveCarryReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CloseVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.DayVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryCheck;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryItem;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CarryList;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ExceptionVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.Issue;
import ai.neargo.shop.food.dto.BusinessCloseContracts.PosSales;
import ai.neargo.shop.food.dto.BusinessCloseContracts.PreviewReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ProposeCarryReq;
import ai.neargo.shop.food.dto.BusinessCloseContracts.ReportVO;
import ai.neargo.shop.food.dto.BusinessCloseContracts.Closing;
import ai.neargo.shop.food.dto.BusinessCloseContracts.CurrencyClose;
import ai.neargo.shop.food.dto.BusinessCloseContracts.SignReq;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.entity.FnbBusinessDay;
import ai.neargo.shop.food.entity.FnbCloseAdjustment;
import ai.neargo.shop.food.entity.FnbCloseBalance;
import ai.neargo.shop.food.entity.FnbCloseException;
import ai.neargo.shop.food.entity.FnbCloseRun;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.BusinessDayMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CloseAdjustmentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CloseBalanceMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CloseExceptionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CloseRunMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StorePolicyMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.service.support.RowTimes;
import ai.neargo.shop.food.service.BusinessCloseService;
import ai.neargo.shop.food.service.support.BusinessDayFacts;
import ai.neargo.shop.food.service.support.CarriedItems;
import ai.neargo.shop.food.service.support.CarryRecheck;
import ai.neargo.shop.food.service.support.PosSalesFacts;
import ai.neargo.shop.food.service.support.ReleasingIdempotency;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.trade.StoreMoneyPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * 餐饮日结：开营业日、看报表、预览、签核、结转、更正（TDD-餐饮日结收尾）。
 *
 * <p>五张日结表在行业库，写它们用行业库自己的事务；「现在是什么样子」由 {@link BusinessDayFacts} 在事务外读。
 */
public class BusinessCloseServiceImpl implements BusinessCloseService {
    /** 批准栏的写法：只看库也分得出同意人是提出者选的，不是本人确认 */
    private static final String CHOSEN = BusinessCloseContracts.CHOSEN_BY_PROPOSER + ":";
    private final BusinessDayMapper days;
    private final CloseRunMapper runs;
    private final CloseBalanceMapper balances;
    private final CloseExceptionMapper exceptions;
    private final CloseAdjustmentMapper adjustments;
    private final StorePolicyMapper policies;
    private final BusinessDayFacts facts;
    private final FoodBusinessOperationsMapper operationSources;
    private final PosSalesFacts posSales;
    private final StoreCardQueryPort stores;
    private final RequestIdempotencyPort idem;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    public BusinessCloseServiceImpl(
            BusinessDayMapper days,
            CloseRunMapper runs,
            CloseBalanceMapper balances,
            CloseExceptionMapper exceptions,
            CloseAdjustmentMapper adjustments,
            StorePolicyMapper policies,
            BusinessDayFacts facts,
            FoodBusinessOperationsMapper operationSources,
            Supplier<StoreMoneyPort> storeMoney,
            StoreCardQueryPort stores,
            RequestIdempotencyPort idem,
            ObjectMapper json,
            PlatformTransactionManager manager) {
        this.days = days;
        this.runs = runs;
        this.balances = balances;
        this.exceptions = exceptions;
        this.adjustments = adjustments;
        this.policies = policies;
        this.facts = facts;
        this.operationSources = operationSources;
        this.posSales = new PosSalesFacts(balances, storeMoney);
        this.stores = stores;
        this.idem = ReleasingIdempotency.wrap(idem);
        this.json = json;
        tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
    }

    @Override
    public DayVO open(String entity, String store, String actor, LocalDate date, String key) {
        scope(entity, store, actor);
        date(date);
        return write(
                entity,
                store,
                actor,
                key,
                "OPEN_DAY",
                date.toString(),
                DayVO.class,
                () -> day(openDay(entity, store, actor, date)));
    }

    /** 这天的营业日，没有就按现在的门店策略建。要在行业库事务里调。 */
    private FnbBusinessDay openDay(String entity, String store, String actor, LocalDate date) {
        var existing =
                days.selectList(
                        Wrappers.<FnbBusinessDay>lambdaQuery()
                                .eq(FnbBusinessDay::getEntityNo, entity)
                                .eq(FnbBusinessDay::getStoreNo, store)
                                .eq(FnbBusinessDay::getBusinessDate, date)
                                .last("FOR UPDATE"));
        if (!existing.isEmpty()) return existing.getFirst();
        // Freeze policy already effective at the beginning of this local business day.
        // 门店策略在行业库：只读一次，不跨库加锁；建日的串行由上面锁住的营业日行保证。
        // 不保留策略历史（TDD §2.5）：按门店当前策略冻结本营业日的起止，营业日自己存着起止时间。
        var policy = policies.current(entity, store);
        if (policy == null) throw BizException.of(ErrorCode.NOT_FOUND);
        var bounds = boundaries(date, policy.getTimezone(), policy.getCutoverMinute());
        var row = new FnbBusinessDay();
        row.setEntityNo(entity);
        row.setStoreNo(store);
        row.setDayNo(BizKey.next("FDAY"));
        row.setBusinessDate(date);
        row.setPolicyNo(policy.getPolicyNo());
        row.setStartsAt(bounds.getFirst());
        row.setEndsAt(bounds.getLast());
        row.setStatus("OPEN");
        row.setCurrentCloseRefs("{}");
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        row.setVersion(0L);
        days.insert(row);
        return row;
    }

    /** Uses local date arithmetic, preserving 23/25 hour days and the store's existing cutover. */
    public static List<LocalDateTime> boundaries(LocalDate date, String timezone, Integer cutover) {
        if (date == null || timezone == null || cutover == null || cutover < 0 || cutover >= 1440)
            throw BizException.of(ErrorCode.BAD_REQUEST);
        try {
            var calendar = BusinessCalendar.current().in(ZoneId.of(timezone)).cutover(cutover);
            return List.of(calendar.startUtc(date), calendar.endUtc(date));
        } catch (DateTimeException failure) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    @Override
    public ReportVO report(String entity, String store, String actor, PreviewReq req) {
        scope(entity, store, actor);
        validate(req);
        // 签了的那天不再变，之后才收、才退的不改它
        var opened = dayOf(entity, store, req.businessDate());
        var done = opened == null ? null : transaction(() -> signed(opened, req.currency()));
        var report = done == null ? read(entity, store, actor, req, opened) : close(done).report();
        return report.withClosing(closing(opened, report.currencies()))
                .withPosSales(done == null
                        ? posSales(entity, store, req.currency(), bounds(entity, store, req.businessDate(), opened))
                        : posSales.saved(entity, done.getCloseNo()));
    }

    /**
     * 补上收银另收。在事务外、也在幂等记录之外补：重送拿到的是现在的数，关了的拿到存下的。
     */
    private CloseVO withPosSales(String entity, String store, CloseVO close) {
        var day = days.selectOne(Wrappers.<FnbBusinessDay>lambdaQuery()
                .eq(FnbBusinessDay::getEntityNo, entity)
                .eq(FnbBusinessDay::getStoreNo, store)
                .eq(FnbBusinessDay::getDayNo, close.dayNo()));
        var signed = json.readTree(day.getCurrentCloseRefs()).path(close.currency());
        return close.withPosSales(signed.isMissingNode()
                ? posSales(entity, store, close.currency(), List.of(day.getStartsAt(), day.getEndsAt()))
                : posSales.saved(entity, signed.asString()));
    }

    /** @param bounds 门店还没有营业策略时为空，说不出是哪段时间 */
    private PosSales posSales(String entity, String store, String currency, List<LocalDateTime> bounds) {
        return bounds == null ? null : posSales.read(entity, store, currency, bounds.getFirst(), bounds.getLast());
    }

    /** 这天关到哪了：营业日状态，每个币种签了没有。 */
    private Closing closing(FnbBusinessDay day, List<String> currencies) {
        var signed = new HashMap<String, FnbCloseRun>();
        if (day != null)
            runs.selectList(
                            Wrappers.<FnbCloseRun>lambdaQuery()
                                    .eq(FnbCloseRun::getEntityNo, day.getEntityNo())
                                    .eq(FnbCloseRun::getDayNo, day.getDayNo())
                                    .eq(FnbCloseRun::getStatus, "SIGNED"))
                    .forEach(run -> signed.put(run.getCurrency(), run));
        var all = new TreeSet<>(currencies);
        all.addAll(signed.keySet());
        return new Closing(
                day == null ? null : day.getStatus(),
                all.stream()
                        .map(
                                currency -> {
                                    var run = signed.get(currency);
                                    return run == null
                                            ? new CurrencyClose(currency, false, null, null, null, null)
                                            : closed(run);
                                })
                        .toList());
    }

    private static CurrencyClose closed(FnbCloseRun run) {
        return new CurrencyClose(run.getCurrency(), true, run.getCloseNo(), run.getSignedAt(), run.getSignedBy(), null);
    }

    @Override
    public List<DayClosing> closings(String entity, String store, String actor, DaysReq req) {
        scope(entity, store, actor);
        if (req == null || req.from() == null || req.to() == null || req.to().isBefore(req.from())
                || ChronoUnit.DAYS.between(req.from(), req.to()) >= MAX_DAYS) throw BizException.of(ErrorCode.BAD_REQUEST);
        var opened = days.selectList(Wrappers.<FnbBusinessDay>lambdaQuery()
                .eq(FnbBusinessDay::getEntityNo, entity)
                .eq(FnbBusinessDay::getStoreNo, store)
                .between(FnbBusinessDay::getBusinessDate, req.from(), req.to())
                .orderByAsc(FnbBusinessDay::getBusinessDate));
        if (opened.isEmpty()) return List.of();
        var signed = runs.selectList(Wrappers.<FnbCloseRun>lambdaQuery()
                        .eq(FnbCloseRun::getEntityNo, entity)
                        .in(FnbCloseRun::getDayNo, opened.stream().map(FnbBusinessDay::getDayNo).toList())
                        .eq(FnbCloseRun::getStatus, "SIGNED")
                        .orderByAsc(FnbCloseRun::getCurrency))
                .stream().collect(Collectors.groupingBy(FnbCloseRun::getDayNo,
                        Collectors.mapping(BusinessCloseServiceImpl::closed, Collectors.toList())));
        return opened.stream().map(day -> new DayClosing(day.getBusinessDate(), day.getStatus(),
                signed.getOrDefault(day.getDayNo(), List.of()))).toList();
    }

    /** 日历一次最多看两个月。 */
    private static final int MAX_DAYS = 62;

    private ReportVO read(String entity, String store, String actor, PreviewReq req) {
        return read(entity, store, actor, req, dayOf(entity, store, req.businessDate()));
    }

    /** 还没开的那天，起止按现在的门店策略算。 */
    private ReportVO read(String entity, String store, String actor, PreviewReq req, FnbBusinessDay day) {
        return facts.read(entity, store, actor, req, day, bounds(entity, store, req.businessDate(), day));
    }

    private List<LocalDateTime> bounds(String entity, String store, LocalDate date, FnbBusinessDay day) {
        if (day != null) return List.of(day.getStartsAt(), day.getEndsAt());
        var policy = policies.current(entity, store);
        return policy == null ? null : boundaries(date, policy.getTimezone(), policy.getCutoverMinute());
    }

    /** 不加锁地看一眼；还没开就为空。 */
    private FnbBusinessDay dayOf(String entity, String store, LocalDate date) {
        return days.selectOne(
                Wrappers.<FnbBusinessDay>lambdaQuery()
                        .eq(FnbBusinessDay::getEntityNo, entity)
                        .eq(FnbBusinessDay::getStoreNo, store)
                        .eq(FnbBusinessDay::getBusinessDate, date));
    }

    /** 这个营业日、这个币种已经签好的那一份；还没签就为空。 */
    private FnbCloseRun signed(FnbBusinessDay day, String currency) {
        var no = json.readTree(day.getCurrentCloseRefs()).path(currency);
        return no.isMissingNode() ? null : findRun(day.getEntityNo(), day.getStoreNo(), no.asString());
    }

    @Override
    public CloseVO preview(
            String entity,
            String store,
            String actor,
            PreviewReq req,
            Collection<String> carryOwners,
            String key) {
        scope(entity, store, actor);
        validate(req);
        return withPosSales(entity, store, previewed(entity, store, actor, req, carryOwners, key));
    }

    private CloseVO previewed(
            String entity, String store, String actor, PreviewReq req, Collection<String> carryOwners, String key) {
        var prior =
                replay(
                        entity,
                        store,
                        actor,
                        key,
                        "PREVIEW_CLOSE",
                        json.writeValueAsString(req),
                        CloseVO.class);
        if (prior != null) return prior;
        var found = dayOf(entity, store, req.businessDate());
        var opened = found != null ? found : transaction(() -> openDay(entity, store, actor, req.businessDate()));
        // 签过的不再变：再预览回原来那份，不产生新版本
        var done = transaction(() -> signed(opened, req.currency()));
        if (done != null) return close(done);
        var report = read(entity, store, actor, req);
        // 结转要去的那几天也要看，与提出、同意按同一个次序锁，免得互相等
        var involved = transaction(() -> targetDays(entity, opened.getDayNo(), req.currency()));
        return write(
                entity,
                store,
                actor,
                key,
                "PREVIEW_CLOSE",
                json.writeValueAsString(req),
                CloseVO.class,
                () -> {
                    involved.forEach(dayNo -> findDayNo(entity, store, dayNo));
                    var day = findDay(entity, store, req.businessDate());
                    var concurrent = signed(day, req.currency());
                    if (concurrent != null) return close(concurrent);
                    if ("CLOSED".equals(day.getStatus())) conflict();
                    var history =
                            runs.selectList(
                                    Wrappers.<FnbCloseRun>lambdaQuery()
                                            .eq(FnbCloseRun::getEntityNo, entity)
                                            .eq(FnbCloseRun::getDayNo, day.getDayNo())
                                            .eq(FnbCloseRun::getCurrency, req.currency())
                                            .orderByDesc(FnbCloseRun::getRevision)
                                            .last("FOR UPDATE"));
                    String snapshotHash = snapshotHash(day.getDayNo(), req.currency(), report);
                    // 只看最新那份：更早的上面已经不算数的提案，不能又带回来
                    var latest = history.isEmpty() ? null : history.getFirst();
                    var proposals = latest == null ? List.<FnbCloseException>of() : proposals(entity, latest);
                    var standing = proposals.stream()
                            .filter(row -> stands(entity, store, row, req.currency(), carryOwners)).toList();
                    // 内容没变、提案都还算数就沿用：结转要两个人，后一个人得找得到前一个人提的那条
                    if (latest != null
                            && "REVIEW".equals(latest.getStatus())
                            && snapshotHash.equals(latest.getSnapshotHash())
                            && standing.size() == proposals.size()) return close(latest);
                    int revision =
                            history.isEmpty()
                                    ? 1
                                    : Math.addExact(history.getFirst().getRevision(), 1);
                    var run = new FnbCloseRun();
                    run.setEntityNo(entity);
                    run.setCloseNo(BizKey.next("FCLS"));
                    run.setDayNo(day.getDayNo());
                    run.setCurrency(req.currency());
                    run.setRevision(revision);
                    run.setStatus("REVIEW");
                    run.setSourceWatermark(json.writeValueAsString(report));
                    run.setSnapshotHash(snapshotHash);
                    run.setCreatedBy(actor);
                    run.setUpdatedBy(actor);
                    run.setVersion(0L);
                    runs.insert(run);
                    metric(
                            entity,
                            actor,
                            run,
                            "ORDER_BATCH_COUNT",
                            null,
                            BigDecimal.valueOf(report.batchCount()));
                    metric(
                            entity,
                            actor,
                            run,
                            "SETTLEMENT_REQUESTED_DUE",
                            report.requestedDueMinor(),
                            null);
                    metric(
                            entity,
                            actor,
                            run,
                            "RETURN_REQUEST_COUNT",
                            null,
                            BigDecimal.valueOf(report.returnCount()));
                    var money = report.money();
                    metric(entity, actor, run, "COLLECTED", money.collectedMinor(), null);
                    metric(entity, actor, run, "REFUNDED", money.refundedMinor(), null);
                    metric(entity, actor, run, "UNCOLLECTED", money.uncollectedMinor(), null);
                    metric(entity, actor, run, "WRITTEN_OFF", money.writtenOffMinor(), null);
                    metric(entity, actor, run, "LATE_COLLECTED", money.lateCollectedMinor(), null);
                    metric(entity, actor, run, "LATE_REFUNDED", money.lateRefundedMinor(), null);
                    for (var issue : report.issues()) {
                        var row = new FnbCloseException();
                        row.setEntityNo(entity);
                        row.setCloseNo(run.getCloseNo());
                        row.setExceptionNo(BizKey.next("FCEX"));
                        row.setKind(issue.kind());
                        row.setSourceRef(issue.sourceRef());
                        if ("SYNC".equals(issue.kind())) {
                            var inherited =
                                    exceptions.selectList(
                                            Wrappers.<FnbCloseException>lambdaQuery()
                                                    .eq(FnbCloseException::getEntityNo, entity)
                                                    .eq(
                                                            FnbCloseException::getExceptionNo,
                                                            issue.sourceRef())
                                                    .eq(FnbCloseException::getStatus, "CARRIED"));
                            if (!inherited.isEmpty() && CarriedItems.approved(inherited.getFirst()))
                                row.setOwnerNo(inherited.getFirst().getOwnerNo());
                        }
                        row.setCreatedBy(actor);
                        row.setUpdatedBy(actor);
                        row.setStatus("OPEN");
                        standing.stream()
                                .filter(old -> old.getKind().equals(issue.kind())
                                        && old.getSourceRef().equals(issue.sourceRef()))
                                .findFirst().ifPresent(old -> keepProposal(row, old));
                        exceptions.insert(row);
                    }
                    return close(run);
                });
    }

    @Override
    public CloseVO get(String entity, String store, String actor, String closeNo) {
        scope(entity, store, actor);
        key(closeNo, 32);
        return withPosSales(entity, store, transaction(() -> close(findRun(entity, store, closeNo))));
    }

    @Override
    public CloseVO sign(String entity, String store, String actor, SignReq req, String key) {
        scope(entity, store, actor);
        if (req == null
                || req.snapshotHash() == null
                || !req.snapshotHash().matches("[a-f0-9]{64}")) bad();
        key(req.closeNo(), 32);
        return withPosSales(entity, store, signedClose(entity, store, actor, req, key));
    }

    private CloseVO signedClose(String entity, String store, String actor, SignReq req, String key) {
        var prior =
                replay(
                        entity,
                        store,
                        actor,
                        key,
                        "SIGN_CLOSE",
                        json.writeValueAsString(req),
                        CloseVO.class);
        if (prior != null) return prior;
        var original = transaction(() -> findRun(entity, store, req.closeNo()));
        if (!req.snapshotHash().equals(original.getSnapshotHash())) throw BizException.of(ErrorCode.FOOD_DAY_CHANGED);
        var target = transaction(() -> findDayNo(entity, store, original.getDayNo()));
        var done = transaction(() -> signed(target, original.getCurrency()));
        if (done != null) return close(done);
        // 签之前重新读一次，和预览时的比：中间有变就要重新预览
        var current =
                read(entity, store, actor, new PreviewReq(target.getBusinessDate(), original.getCurrency()));
        // 只存下来给人看：不进快照、不比对，变了或读不到都照样能关
        var pos = posSales(entity, store, original.getCurrency(), List.of(target.getStartsAt(), target.getEndsAt()));
        return write(
                entity,
                store,
                actor,
                key,
                "SIGN_CLOSE",
                json.writeValueAsString(req),
                CloseVO.class,
                () -> {
                    // Lock source and carry target days in canonical order before freezing
                    // operational evidence.
                    var run = lockSignDays(entity, store, req.closeNo());
                    var day = findDayNo(entity, store, run.getDayNo());
                    if (!req.snapshotHash().equals(run.getSnapshotHash())
                            || !run.getSnapshotHash()
                                    .equals(
                                            snapshotHash(
                                                    run.getDayNo(),
                                                    run.getCurrency(),
                                                    json.readValue(
                                                            run.getSourceWatermark(),
                                                            ReportVO.class)))) conflict();
                    var concurrent = signed(day, run.getCurrency());
                    if (concurrent != null) return close(concurrent);
                    if (!"REVIEW".equals(run.getStatus())) conflict();
                    if (day.getEndsAt().isAfter(UtcTime.now()))
                        throw new BizDetailedException(ErrorCode.FOOD_DAY_NOT_ENDED, Map.of("endsAt", day.getEndsAt()));
                    var report = json.readValue(run.getSourceWatermark(), ReportVO.class);
                    if (!report.sourceHash().equals(current.sourceHash()))
                        throw BizException.of(ErrorCode.FOOD_DAY_CHANGED);
                    // Local work carry never clears financial uncertainty or changes the frozen
                    // source snapshot.
                    var issues =
                            exceptions.selectList(
                                    Wrappers.<FnbCloseException>lambdaQuery()
                                            .eq(FnbCloseException::getEntityNo, entity)
                                            .eq(FnbCloseException::getCloseNo, run.getCloseNo()));
                    var blocking =
                            current.issues().stream()
                                    .filter(issue -> !carried(issue, issues))
                                    .toList();
                    if (!blocking.isEmpty())
                        throw new BizDetailedException(ErrorCode.FOOD_DAY_UNRESOLVED, Map.of("issues", blocking));
                    if (issues.stream().anyMatch(i -> !CarriedItems.approved(i))) conflict();
                    // 这天的未收要签的人确认；更早的前几天已经确认过，只提示
                    var unpaid =
                            current.uncollected().stream()
                                    .filter(i -> day.getBusinessDate().equals(i.businessDate()))
                                    .toList();
                    if (!unpaid.isEmpty() && !Boolean.TRUE.equals(req.acceptUncollected()))
                        throw new BizDetailedException(
                                ErrorCode.FOOD_DAY_UNCOLLECTED, Map.of("uncollected", unpaid));
                    var pointers = new TreeMap<String, String>();
                    json.readTree(day.getCurrentCloseRefs())
                            .properties()
                            .forEach(e -> pointers.put(e.getKey(), e.getValue().asText()));
                    run.setStatus("SIGNED");
                    run.setUpdatedBy(actor);
                    run.setSignedBy(actor);
                    run.setSignedAt(UtcTime.nowTruncatedToMillis());
                    if (runs.updateById(run) != 1) conflict();
                    posSales.save(run, actor, pos);
                    pointers.put(run.getCurrency(), run.getCloseNo());
                    day.setCurrentCloseRefs(json.writeValueAsString(pointers));
                    // 这天出现过的币种都签完才算关闭
                    day.setStatus(
                            pointers.keySet().containsAll(current.currencies()) ? "CLOSED" : "CLOSING");
                    day.setUpdatedBy(actor);
                    if (days.updateById(day) != 1) conflict();
                    return close(run);
                });
    }

    @Override
    public List<ExceptionVO> exceptions(String entity, String store, String actor, String closeNo) {
        scope(entity, store, actor);
        key(closeNo, 32);
        return transaction(
                () -> {
                    findRun(entity, store, closeNo);
                    return exceptions
                            .selectList(
                                    Wrappers.<FnbCloseException>lambdaQuery()
                                            .eq(FnbCloseException::getEntityNo, entity)
                                            .eq(FnbCloseException::getCloseNo, closeNo)
                                            .orderByAsc(FnbCloseException::getExceptionNo))
                            .stream()
                            .map(this::exception)
                            .toList();
                });
    }

    @Override
    public ExceptionVO proposeCarry(
            String entity,
            String store,
            String actor,
            String closeNo,
            String exceptionNo,
            ProposeCarryReq req,
            String key) {
        scope(entity, store, actor);
        key(closeNo, 32);
        key(exceptionNo, 32);
        if (req == null || req.version() == null || req.version() < 0) bad();
        key(req.ownerNo(), 32);
        key(req.nextDayNo(), 32);
        key(req.reason(), 255);
        return write(
                entity,
                store,
                actor,
                key,
                "PROPOSE_NONPAY_CARRY",
                json.writeValueAsString(List.of(closeNo, exceptionNo, req)),
                ExceptionVO.class,
                () -> {
                    var run = lockCarryDays(entity, store, closeNo, req.nextDayNo());
                    if (!"REVIEW".equals(run.getStatus())) conflict();
                    onlyLatest(entity, run);
                    var row = findException(entity, closeNo, exceptionNo);
                    if (!"SYNC".equals(row.getKind())) conflict();
                    if (!"OPEN".equals(row.getStatus())) {
                        if (actor.equals(row.getProposedBy())
                                && req.ownerNo().equals(row.getOwnerNo())
                                && req.nextDayNo().equals(row.getNextDayNo())
                                && req.reason().equals(row.getDispositionReason())
                                && ("ASSIGNED".equals(row.getStatus()) || CarriedItems.approved(row)))
                            return exception(row);
                        conflict();
                    }
                    if (!req.version().equals(row.getVersion())) conflict();
                    row.setStatus("ASSIGNED");
                    row.setOwnerNo(req.ownerNo());
                    row.setNextDayNo(req.nextDayNo());
                    row.setDispositionReason(req.reason());
                    row.setProposedBy(actor);
                    row.setUpdatedBy(actor);
                    if (exceptions.updateById(row) != 1) conflict();
                    return exception(row);
                });
    }

    @Override
    public ExceptionVO approveCarry(
            String entity,
            String store,
            String actor,
            String closeNo,
            String exceptionNo,
            ApproveCarryReq req,
            String key) {
        scope(entity, store, actor);
        key(closeNo, 32);
        key(exceptionNo, 32);
        if (req == null || req.version() == null || req.version() < 0) bad();
        return write(
                entity,
                store,
                actor,
                key,
                "APPROVE_NONPAY_CARRY",
                json.writeValueAsString(List.of(closeNo, exceptionNo, req)),
                ExceptionVO.class,
                () -> {
                    assertCloseStore(entity, store, closeNo);
                    var pending = findException(entity, closeNo, exceptionNo);
                    if (blank(pending.getNextDayNo())) conflict();
                    var run = lockCarryDays(entity, store, closeNo, pending.getNextDayNo());
                    if (!"REVIEW".equals(run.getStatus())) conflict();
                    onlyLatest(entity, run);
                    var row = findException(entity, closeNo, exceptionNo);
                    if (CarriedItems.approved(row) && actor.equals(row.getApprovedBy()))
                        return exception(row);
                    if (!"SYNC".equals(row.getKind())
                            || !"ASSIGNED".equals(row.getStatus())
                            || blank(row.getProposedBy())) conflict();
                    if (actor.equals(row.getProposedBy())) throw BizException.of(ErrorCode.FOOD_CARRY_SAME_PERSON);
                    if (!req.version().equals(row.getVersion())) conflict();
                    row.setStatus("CARRIED");
                    row.setApprovedBy(actor);
                    row.setApprovedAt(UtcTime.nowTruncatedToMillis());
                    row.setApprovalRef("LOCAL_NONPAY:" + BizKey.next("FCPA"));
                    row.setUpdatedBy(actor);
                    if (exceptions.updateById(row) != 1) conflict();
                    return exception(row);
                });
    }

    /** 这一天、这个币种最新那份上，提过结转的各件要去的营业日，连同这一天自己，按编号排好。 */
    private TreeSet<String> targetDays(String entity, String dayNo, String currency) {
        var result = new TreeSet<String>(List.of(dayNo));
        var latest = latest(entity, dayNo, currency);
        if (latest != null) proposals(entity, latest).forEach(row -> result.add(row.getNextDayNo()));
        return result;
    }

    private FnbCloseRun latest(String entity, String dayNo, String currency) {
        return runs.selectOne(
                Wrappers.<FnbCloseRun>lambdaQuery()
                        .eq(FnbCloseRun::getEntityNo, entity)
                        .eq(FnbCloseRun::getDayNo, dayNo)
                        .eq(FnbCloseRun::getCurrency, currency)
                        .orderByDesc(FnbCloseRun::getRevision)
                        .last("LIMIT 1"));
    }

    /** 这份上已经提出、已经同意的结转。 */
    private List<FnbCloseException> proposals(String entity, FnbCloseRun run) {
        return exceptions.selectList(
                Wrappers.<FnbCloseException>lambdaQuery()
                        .eq(FnbCloseException::getEntityNo, entity)
                        .eq(FnbCloseException::getCloseNo, run.getCloseNo())
                        .eq(FnbCloseException::getKind, "SYNC")
                        .in(FnbCloseException::getStatus, "ASSIGNED", "CARRIED")
                        .isNotNull(FnbCloseException::getNextDayNo));
    }

    /** 提案现在还算不算数：负责人还能跟，要去的那天这个币种还没签；同意过的还得真是两个不同的人。 */
    private boolean stands(
            String entity, String store, FnbCloseException row, String currency, Collection<String> carryOwners) {
        if (row.getOwnerNo() == null || !carryOwners.contains(row.getOwnerNo()) || blank(row.getProposedBy()))
            return false;
        if ("CARRIED".equals(row.getStatus()) && !CarriedItems.approved(row)) return false;
        var target = findDayNo(entity, store, row.getNextDayNo());
        return !"CLOSED".equals(target.getStatus())
                && !json.readTree(target.getCurrentCloseRefs()).has(currency);
    }

    private static void keepProposal(FnbCloseException row, FnbCloseException old) {
        row.setStatus(old.getStatus());
        row.setOwnerNo(old.getOwnerNo());
        row.setNextDayNo(old.getNextDayNo());
        row.setDispositionReason(old.getDispositionReason());
        row.setProposedBy(old.getProposedBy());
        row.setApprovedBy(old.getApprovedBy());
        row.setApprovedAt(old.getApprovedAt());
        row.setApprovalRef(old.getApprovalRef());
    }

    /** 已经有新的一份，就不能再写旧的：写了也没人看得到。营业日锁着，看完到写完之间不会又多一份。 */
    private void onlyLatest(String entity, FnbCloseRun run) {
        if (!run.getCloseNo().equals(latest(entity, run.getDayNo(), run.getCurrency()).getCloseNo()))
            throw BizException.of(ErrorCode.FOOD_DAY_CHANGED);
    }

    /** 只有要跟进的事项能结转，而且要两个人都确认过 */
    private static boolean carried(Issue issue, List<FnbCloseException> rows) {
        return "SYNC".equals(issue.kind())
                && rows.stream()
                        .anyMatch(
                                row ->
                                        issue.kind().equals(row.getKind())
                                                && issue.sourceRef().equals(row.getSourceRef())
                                                && CarriedItems.approved(row));
    }

    private FnbCloseRun lockSignDays(String entity, String store, String closeNo) {
        var candidate = assertCloseStore(entity, store, closeNo);
        if ("SIGNED".equals(candidate.getStatus())) return findRun(entity, store, closeNo);
        var rows =
                exceptions.selectList(
                        Wrappers.<FnbCloseException>lambdaQuery()
                                .eq(FnbCloseException::getEntityNo, entity)
                                .eq(FnbCloseException::getCloseNo, closeNo));
        var dayNos = new TreeSet<String>();
        dayNos.add(candidate.getDayNo());
        rows.stream().filter(CarriedItems::approved).forEach(row -> dayNos.add(row.getNextDayNo()));
        for (var dayNo : dayNos) findDayNo(entity, store, dayNo);
        for (var row : rows)
            if (CarriedItems.approved(row)) lockCarryDays(entity, store, closeNo, row.getNextDayNo());
        return findRun(entity, store, closeNo);
    }

    private FnbCloseRun assertCloseStore(String entity, String store, String closeNo) {
        var candidates =
                runs.selectList(
                        Wrappers.<FnbCloseRun>lambdaQuery()
                                .eq(FnbCloseRun::getEntityNo, entity)
                                .eq(FnbCloseRun::getCloseNo, closeNo));
        if (candidates.isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
        var scoped =
                days.selectList(
                        Wrappers.<FnbBusinessDay>lambdaQuery()
                                .eq(FnbBusinessDay::getEntityNo, entity)
                                .eq(FnbBusinessDay::getStoreNo, store)
                                .eq(FnbBusinessDay::getDayNo, candidates.getFirst().getDayNo()));
        if (scoped.isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
        return candidates.getFirst();
    }

    private FnbCloseRun lockCarryDays(
            String entity, String store, String closeNo, String nextDayNo) {
        var candidates =
                runs.selectList(
                        Wrappers.<FnbCloseRun>lambdaQuery()
                                .eq(FnbCloseRun::getEntityNo, entity)
                                .eq(FnbCloseRun::getCloseNo, closeNo));
        if (candidates.isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
        String sourceDayNo = candidates.getFirst().getDayNo();
        for (var dayNo : List.of(sourceDayNo, nextDayNo).stream().distinct().sorted().toList())
            findDayNo(entity, store, dayNo);
        var source = findDayNo(entity, store, sourceDayNo);
        var target = findDayNo(entity, store, nextDayNo);
        if (!target.getBusinessDate().isAfter(source.getBusinessDate())
                || "CLOSED".equals(target.getStatus())) conflict();
        var run = findRun(entity, store, closeNo);
        if (!"REVIEW".equals(run.getStatus())) conflict();
        // A target currency already signed cannot receive late additions under its frozen snapshot.
        if (json.readTree(target.getCurrentCloseRefs()).has(run.getCurrency())) conflict();
        return run;
    }

    private FnbCloseException findException(String entity, String closeNo, String exceptionNo) {
        var rows =
                exceptions.selectList(
                        Wrappers.<FnbCloseException>lambdaQuery()
                                .eq(FnbCloseException::getEntityNo, entity)
                                .eq(FnbCloseException::getCloseNo, closeNo)
                                .eq(FnbCloseException::getExceptionNo, exceptionNo));
        if (rows.isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
        return rows.getFirst();
    }

    private ExceptionVO exception(FnbCloseException row) {
        return new ExceptionVO(
                row.getExceptionNo(),
                row.getCloseNo(),
                row.getKind(),
                row.getSourceRef(),
                row.getStatus(),
                row.getOwnerNo(),
                row.getNextDayNo(),
                row.getDispositionReason(),
                row.getProposedBy(),
                row.getApprovedBy(),
                row.getApprovedAt(),
                row.getApprovalRef(),
                row.getVersion(),
                null,
                null,
                null);
    }

    @Override
    public OperationVO adjust(
            String entity, String store, String actor, AdjustmentReq req, String key) {
        scope(entity, store, actor);
        if (req == null) bad();
        key(req.originalCloseNo(), 32);
        key(req.currentDayNo(), 32);
        key(req.coreReference(), 64);
        key(req.reason(), 255);
        key(req.approverNo(), 32);
        String approval = CHOSEN + req.approverNo();
        return write(
                entity,
                store,
                actor,
                key,
                "APPEND_CLOSE_CORRECTION",
                json.writeValueAsString(req),
                OperationVO.class,
                () -> {
                    var snapshots =
                            runs.selectList(
                                    Wrappers.<FnbCloseRun>lambdaQuery()
                                            .eq(FnbCloseRun::getEntityNo, entity)
                                            .eq(FnbCloseRun::getCloseNo, req.originalCloseNo()));
                    if (snapshots.isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
                    // Cross-day corrections acquire both stable day resources in one deterministic
                    // order.
                    for (var no :
                            List.of(snapshots.getFirst().getDayNo(), req.currentDayNo()).stream()
                                    .distinct()
                                    .sorted()
                                    .toList()) findDayNo(entity, store, no);
                    var original = findRun(entity, store, req.originalCloseNo());
                    if (!"SIGNED".equals(original.getStatus())) conflict();
                    // Replay by immutable original fact reference, even if a caller changes its
                    // idempotency key.
                    var found =
                            adjustments.selectList(
                                    Wrappers.<FnbCloseAdjustment>lambdaQuery()
                                            .eq(FnbCloseAdjustment::getEntityNo, entity)
                                            .eq(
                                                    FnbCloseAdjustment::getOriginalCloseNo,
                                                    req.originalCloseNo())
                                            .eq(
                                                    FnbCloseAdjustment::getCoreReference,
                                                    req.coreReference()));
                    if (!found.isEmpty()) {
                        var r = found.getFirst();
                        if (!req.reason().equals(r.getReason())
                                || !approval.equals(r.getApprovalRef())
                                || !req.currentDayNo().equals(r.getCurrentDayNo())) conflict();
                        return new OperationVO(
                                r.getAdjustmentNo(),
                                "SUCCEEDED",
                                r.getVersion(),
                                r.getOriginalCloseNo());
                    }
                    var originalDay = findDayNo(entity, store, original.getDayNo());
                    var currentDay = findDayNo(entity, store, req.currentDayNo());
                    var now = UtcTime.now();
                    if (!currentDay.getBusinessDate().isAfter(originalDay.getBusinessDate())
                            || currentDay.getStartsAt().isAfter(now)
                            || !currentDay.getEndsAt().isAfter(now)
                            || "CLOSED".equals(currentDay.getStatus())
                            || json.readTree(currentDay.getCurrentCloseRefs())
                                    .has(original.getCurrency())) conflict();
                    String verifiedHash = null;
                    if (operationSources != null) {
                        var evidence =
                                operationSources.closeSourceReference(
                                        entity,
                                        store,
                                        req.coreReference(),
                                        originalDay.getBusinessDate());
                        if (evidence.isEmpty())
                            throw BizException.of(ErrorCode.FOOD_ADJUST_ORDER_MISSING);
                        verifiedHash =
                                FoodCommandFingerprint.hash(json.writeValueAsString(evidence));
                    }
                    var row = new FnbCloseAdjustment();
                    row.setSourceHash(verifiedHash);
                    row.setEntityNo(entity);
                    row.setAdjustmentNo(BizKey.next("FCAD"));
                    row.setOriginalCloseNo(req.originalCloseNo());
                    row.setCurrentDayNo(req.currentDayNo());
                    row.setCoreReference(req.coreReference());
                    row.setReason(req.reason());
                    row.setApprovalRef(approval);
                    row.setCreatedBy(actor);
                    row.setUpdatedBy(actor);
                    row.setVersion(0L);
                    if (adjustments.insert(row) != 1) conflict();
                    return new OperationVO(
                            row.getAdjustmentNo(), "SUCCEEDED", 0, original.getCloseNo());
                });
    }

    @Override
    public List<AdjustmentVO> adjustments(String entity, String store, String actor, String closeNo) {
        scope(entity, store, actor);
        key(closeNo, 32);
        return transaction(
                () -> {
                    findRun(entity, store, closeNo);
                    return adjustments
                            .selectList(
                                    Wrappers.<FnbCloseAdjustment>lambdaQuery()
                                            .eq(FnbCloseAdjustment::getEntityNo, entity)
                                            .eq(FnbCloseAdjustment::getOriginalCloseNo, closeNo)
                                            .orderByAsc(FnbCloseAdjustment::getId))
                            .stream()
                            .map(BusinessCloseServiceImpl::adjustment)
                            .toList();
                });
    }

    private static AdjustmentVO adjustment(FnbCloseAdjustment row) {
        boolean chosen = row.getApprovalRef().startsWith(CHOSEN);
        return new AdjustmentVO(
                row.getAdjustmentNo(),
                row.getOriginalCloseNo(),
                row.getCurrentDayNo(),
                row.getCoreReference(),
                row.getReason(),
                row.getCreatedBy(),
                null,
                chosen ? row.getApprovalRef().substring(CHOSEN.length()) : row.getApprovalRef(),
                null,
                chosen ? BusinessCloseContracts.CHOSEN_BY_PROPOSER : null,
                RowTimes.instant(row.getCreatedAt()));
    }

    private <T> T replay(
            String entity,
            String store,
            String actor,
            String key,
            String action,
            String payload,
            Class<T> type) {
        key(key, 128);
        return transaction(
                () ->
                        idem.findCompleted(
                                        key,
                                        FoodCommandFingerprint.scope(action, entity, store),
                                        actor,
                                        FoodCommandFingerprint.hash(payload),
                                        type)
                                .orElse(null));
    }

    private void metric(
            String entity,
            String actor,
            FnbCloseRun run,
            String code,
            Long amount,
            BigDecimal count) {
        var row = new FnbCloseBalance();
        row.setEntityNo(entity);
        row.setBalanceNo(BizKey.next("FCBL"));
        row.setCloseNo(run.getCloseNo());
        row.setMetricCode(code);
        row.setAmountMinor(amount);
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        row.setCountValue(count);
        row.setSourceRef("FNB_SOURCE:" + run.getSnapshotHash());
        balances.insert(row);
    }

    private FnbBusinessDay findDay(String entity, String store, LocalDate date) {
        var rows =
                days.selectList(
                        Wrappers.<FnbBusinessDay>lambdaQuery()
                                .eq(FnbBusinessDay::getEntityNo, entity)
                                .eq(FnbBusinessDay::getStoreNo, store)
                                .eq(FnbBusinessDay::getBusinessDate, date)
                                .last("FOR UPDATE"));
        if (rows.isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
        return rows.getFirst();
    }

    private FnbBusinessDay findDayNo(String entity, String store, String no) {
        var rows =
                days.selectList(
                        Wrappers.<FnbBusinessDay>lambdaQuery()
                                .eq(FnbBusinessDay::getEntityNo, entity)
                                .eq(FnbBusinessDay::getStoreNo, store)
                                .eq(FnbBusinessDay::getDayNo, no)
                                .last("FOR UPDATE"));
        if (rows.isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
        return rows.getFirst();
    }

    private FnbCloseRun findRun(String entity, String store, String no) {
        var rows =
                runs.selectList(
                        Wrappers.<FnbCloseRun>lambdaQuery()
                                .eq(FnbCloseRun::getEntityNo, entity)
                                .eq(FnbCloseRun::getCloseNo, no));
        if (rows.isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
        findDayNo(entity, store, rows.getFirst().getDayNo());
        var locked =
                runs.selectList(
                        Wrappers.<FnbCloseRun>lambdaQuery()
                                .eq(FnbCloseRun::getEntityNo, entity)
                                .eq(FnbCloseRun::getCloseNo, no)
                                .last("FOR UPDATE"));
        return locked.getFirst();
    }

    private DayVO day(FnbBusinessDay r) {
        return new DayVO(
                r.getDayNo(),
                r.getBusinessDate(),
                r.getPolicyNo(),
                r.getStartsAt(),
                r.getEndsAt(),
                r.getStatus(),
                r.getCurrentCloseRefs(),
                r.getVersion());
    }

    public static String snapshotHash(String day, String currency, ReportVO report) {
        return PricingSnapshotHash.of(List.of("FOOD_CLOSE_SNAPSHOT_V1", day, currency, report));
    }

    private CloseVO close(FnbCloseRun r) {
        return new CloseVO(
                r.getCloseNo(),
                r.getDayNo(),
                r.getCurrency(),
                r.getRevision(),
                r.getStatus(),
                r.getSnapshotHash(),
                r.getPreviousCloseNo(),
                r.getCreatedBy(),
                r.getSignedBy(),
                r.getSignedAt(),
                json.readValue(r.getSourceWatermark(), ReportVO.class),
                r.getVersion(),
                null,
                null);
    }

    private CarryRecheck recheck;

    /** 装上才能「再查一次」送单没落定的 */
    public BusinessCloseServiceImpl withRecheck(CarryRecheck value) {
        recheck = value;
        return this;
    }

    @Override
    public CarryList openCarries(String entity, String store, String actor, boolean all) {
        scope(entity, store, actor);
        var open = facts.carried().open(entity, store);
        if (!all) open.keySet().removeIf(one -> !actor.equals(one.row().getOwnerNo()));
        var states = facts.carried().glance(entity, store, actor, open.keySet());
        return new CarryList(all, open.entrySet().stream()
                .map(one -> carryItem(actor, one.getKey(), one.getValue(), CarriedItems.of(states, one.getKey())))
                .filter(item -> !item.outcome().resolved())
                .sorted(Comparator.comparing(CarryItem::originalDate).thenComparing(CarryItem::exceptionNo)).toList());
    }

    @Override
    public CarryCheck checkCarry(String entity, String store, String actor, boolean all, String exceptionNo) {
        scope(entity, store, actor);
        var carried = facts.carried();
        var found = carried.find(entity, store, exceptionNo);
        if (found == null || !all && !actor.equals(found.row().getOwnerNo())) throw BizException.of(ErrorCode.NOT_FOUND);
        boolean checked = !found.order() || recheck != null && recheck.check(entity, store, found.ref());
        var state = CarriedItems.of(carried.glance(entity, store, actor, List.of(found)), found);
        var item = carryItem(actor, found, carried.day(entity, store, found.row().getNextDayNo()), state);
        return new CarryCheck(state.resolved(), checked && state.known(), state.outcome(), state.state(), item);
    }

    private static CarryItem carryItem(
            String actor, CarriedItems.Carried one, FnbBusinessDay to, CarriedItems.State state) {
        var row = one.row();
        return new CarryItem(row.getExceptionNo(), one.run().getCurrency(), one.ref(), one.date(), one.reason(),
                row.getOwnerNo(), null, row.getProposedBy(), null, row.getDispositionReason(), to.getBusinessDate(),
                state.outcome(), state.state(), actor.equals(row.getOwnerNo()));
    }

    private void scope(String entity, String store, String actor) {
        if (blank(entity)
                || blank(store)
                || blank(actor)
                || entity.length() > 32
                || store.length() > 32
                || actor.length() > 32) throw BizException.of(ErrorCode.FORBIDDEN);
        var card = stores.cards(List.of(store)).get(store);
        if (card == null || !entity.equals(card.entityNo()))
            throw BizException.of(ErrorCode.FORBIDDEN);
    }

    private void validate(PreviewReq req) {
        if (req == null || req.currency() == null || !req.currency().matches("[A-Z]{3}")) bad();
        date(req.businessDate());
    }

    private void date(LocalDate date) {
        if (date == null || date.getYear() < 1000 || date.getYear() > 9999) bad();
    }

    private void key(String value, int max) {
        if (blank(value) || value.length() > max) bad();
    }

    private boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private void bad() {
        throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private void conflict() {
        throw BizException.of(ErrorCode.CONFLICT);
    }


    private <T> T transaction(Supplier<T> work) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Closing requires its own serializable transaction");
        return guarded(() -> tx.execute(status -> work.get()));
    }

    private static <T> T guarded(Supplier<T> work) {
        try {
            return work.get();
        } catch (ConcurrencyFailureException | DuplicateKeyException failure) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private <T> T write(
            String entity,
            String store,
            String actor,
            String key,
            String action,
            String payload,
            Class<T> type,
            Supplier<T> work) {
        key(key, 128);
        var scope = FoodCommandFingerprint.scope(action, entity, store);
        return guarded(
                () ->
                        idem.execute(
                                key,
                                scope,
                                actor,
                                FoodCommandFingerprint.hash(payload),
                                type,
                                () -> transaction(work)));
    }
}

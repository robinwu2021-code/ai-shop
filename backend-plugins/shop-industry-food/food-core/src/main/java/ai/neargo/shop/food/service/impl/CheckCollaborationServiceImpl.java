package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.food.service.support.LinePortions;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.food.service.support.BusinessCommandJournal;
import ai.neargo.shop.food.service.support.TableOccupancyOperations;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CheckCollaborationContracts.CheckVersion;
import ai.neargo.shop.food.dto.CheckCollaborationContracts.FreezeReq;
import ai.neargo.shop.food.dto.CheckCollaborationContracts.FreezeVO;
import ai.neargo.shop.food.dto.CheckCollaborationContracts.LineMoveReq;
import ai.neargo.shop.food.dto.CheckCollaborationContracts.LineMoveVO;
import ai.neargo.shop.food.dto.CheckCollaborationContracts.MoveReq;
import ai.neargo.shop.food.dto.CheckCollaborationContracts.MoveVO;
import ai.neargo.shop.food.dto.CheckCollaborationContracts.ReceivableBatch;
import ai.neargo.shop.food.dto.CheckCollaborationContracts.ReceivablePreview;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.service.CheckBusinessGuardService;
import ai.neargo.shop.food.service.CheckCollaborationService;
import ai.neargo.shop.food.service.support.CheckSettlementState;
import ai.neargo.shop.food.service.support.UnbilledBatchReceivable;
import ai.neargo.shop.food.service.support.UnfinishedDishes;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Allocation;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Result;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import ai.neargo.shop.spi.food.CheckChanged;
import java.util.TreeSet;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Collection;
import java.util.Set;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Atomic current-service membership; source batches, core bindings and seats remain historical
 * facts.
 */
public class CheckCollaborationServiceImpl implements CheckCollaborationService {
    private final ThreadLocal<List<ReceivableBatch>> returnPreview = new ThreadLocal<>();
    private final TransactionTemplate tx;
    private Supplier<IndustryOrderPort> orderSources;

    @Autowired(required = false)
    public void setOrderSources(ObjectProvider<IndustryOrderPort> provider) {
        orderSources = provider::getIfAvailable;
    }

    private Supplier<DiningSessionService> sessions;
    private Supplier<CheckCartService> carts;

    /** 放台提交后要撤会话、关购物车：那两张表归入桌、购物车两个模块，经它们的服务去写。 */
    @Autowired(required = false)
    public void setParties(ObjectProvider<DiningSessionService> sessions, ObjectProvider<CheckCartService> carts) {
        this.sessions = sessions::getIfAvailable;
        this.carts = carts::getIfAvailable;
    }

    private UnfinishedDishes unfinished;

    /** 厨房还有没有没做完的菜；没装配时一律不能放台。 */
    @Autowired(required = false)
    public void setUnfinished(UnfinishedDishes unfinished) {
        this.unfinished = unfinished;
    }

    private Supplier<TableOccupancyOperations> tableOps;

    /** 结束占台、改桌台状态、通知空桌都归桌台模块，经它的写入口做。 */
    @Autowired(required = false)
    public void setTables(ObjectProvider<TableOccupancyOperations> tables) {
        this.tableOps = tables::getIfAvailable;
    }

    private final BusinessCommandJournal journal;
    private final FoodBusinessOperationsMapper mapper;
    private final FoodIndustryOperationsMapper industry;
    private final CheckBusinessGuardService guard;
    private final RequestIdempotencyPort idem;
    private final ObjectMapper json;
    private UnbilledBatchReceivable unbilled;
    private CheckSettlementState checkEvents;

    /** 装上后，挪批次、挪行、冻结、解冻在同一个事务里发「预点单变了」；不装时不发。 */
    @Autowired(required = false)
    public void setCheckEvents(@Qualifier("foodOutboxPublisher") OutboxPublisher publisher, CheckMapper checks) {
        checkEvents = new CheckSettlementState(checks).withEvents(publisher, tx.getTransactionManager());
    }

    private void changed(String entity, String store, String check, String action, String operation) {
        if (checkEvents != null) checkEvents.publish(entity, store, check, action, operation, null);
    }

    /** 菜搬去的那张多带一份「从哪桌到哪桌、搬了什么」，打印据此出移菜单。 */
    private void moved(String entity, String store, CheckVersion source, CheckVersion target, String action,
            String operation, List<CheckChanged.Dish> dishes) {
        changed(entity, store, source.checkNo(), action, operation);
        var tables = tableOps == null ? null : tableOps.get();
        if (checkEvents != null) checkEvents.publish(entity, store, target.checkNo(), action, operation, null,
                tables == null ? null : new CheckChanged.Moved(
                        TableOccupancyOperations.tableNos(tables.active(entity, source.checkNo())),
                        TableOccupancyOperations.tableNos(tables.active(entity, target.checkNo())), dishes));
    }

    private LinePortions portions;

    /** 装上后，分过份的菜移桌时份跟着走，应收预览按份算、不含赠送 */
    @Autowired(required = false)
    public void setPortions(LinePortions portions) {
        this.portions = portions;
    }

    private List<LinePortions.Portion> portionsOf(String entity, Collection<String> batchNos) {
        return portions == null ? List.of() : portions.load(entity, batchNos).all();
    }

    private OrderBatchMapper batches;
    private CoreOrderBindingMapper bindings;

    /** 装上后，一桌应收预览、冻结、来源哈希把后付不建零售订单的批次也算进去；不装时这种批次不计（旧行为）。 */
    @Autowired(required = false)
    public void setUnbilledSources(OrderBatchMapper batches, CoreOrderBindingMapper bindings, OrderLineMapper lines,
            OrderComponentMapper components, ReturnMapper returns, ReturnItemMapper returnItems) {
        this.batches = batches;
        this.bindings = bindings;
        this.unbilled = new UnbilledBatchReceivable(lines, components, returns, returnItems, json);
    }

    public CheckCollaborationServiceImpl(
            FoodBusinessOperationsMapper mapper,
            FoodIndustryOperationsMapper industry,
            CheckBusinessGuardService guard,
            RequestIdempotencyPort idem,
            ObjectMapper json,
            PlatformTransactionManager manager) {
        this.tx = new TransactionTemplate(manager);
        this.mapper = mapper;
        this.industry = industry;
        journal = new BusinessCommandJournal(mapper, json);
        this.guard = guard;
        this.idem = idem;
        this.json = json;
    }

    @Override
    public String sourceHash(String e, String store, String check) {
        var before = coreSources(e, store, check);
        String hash = economicHash(before);
        String result = tx.execute(t -> localSourceHash(e, store, check, hash));
        if (!hash.equals(economicHash(coreSources(e, store, check)))) conflict();
        return result;
    }

    @Override
    public ReceivablePreview previewReceivable(String e, String store, String check) {
        var sources = coreSources(e, store, check);
        returnPreview.set(null);
        String hash =
                tx.execute(
                        t -> {
                            var owned = mapper.checkCollaborationSelectOrderLine(e, store, check);
                            var rows = new ArrayList<ReceivableBatch>();
                            sources.core().forEach(
                                    (batch, result) -> {
                                        var refs =
                                                owned.stream()
                                                        .filter(
                                                                row ->
                                                                        batch.equals(
                                                                                row.text(
                                                                                        "batch_no")))
                                                        .map(row -> row.text("source_line_ref"))
                                                        .collect(Collectors.toSet());
                                        long original =
                                                result.allocations().stream()
                                                        .filter(
                                                                line ->
                                                                        refs.contains(
                                                                                line
                                                                                        .sourceLineNo()))
                                                        .mapToLong(Allocation::amountMinor)
                                                        .reduce(0, Math::addExact);
                                        long effective =
                                                result.actualAllocations().stream()
                                                        .filter(
                                                                line ->
                                                                        refs.contains(
                                                                                line
                                                                                        .sourceLineNo()))
                                                        .mapToLong(Allocation::amountMinor)
                                                        .reduce(0, Math::addExact);
                                        rows.add(
                                                new ReceivableBatch(
                                                        batch,
                                                        result.orderNo(),
                                                        result.subOrderNo(),
                                                        result.currency(),
                                                        original,
                                                        effective,
                                                        Math.subtractExact(effective, original),
                                                        result.amendmentSourceHash()));
                                    });
                            // 没有零售订单的批次：本桌拥有的那些行，原始应收与扣掉已核准退菜后的应收
                            sources.unbilled().forEach(
                                    (batch, read) -> {
                                        var mine =
                                                owned.stream()
                                                        .filter(row -> batch.equals(row.text("batch_no")))
                                                        .map(row -> row.text("food_line_no"))
                                                        .collect(Collectors.toSet());
                                        long original = 0, effective = 0;
                                        var split = portionsOf(e, List.of(batch));
                                        for (var line : read.lines())
                                            if (mine.contains(line.foodLineNo())) {
                                                // 分过份的只算这桌没赠的份；分到几桌的，原始应收也只算这桌的份
                                                var all = split.stream()
                                                        .filter(p -> p.foodLineNo().equals(line.foodLineNo())).toList();
                                                var own = all.stream().filter(p -> p.checkNo().equals(check)).toList();
                                                original = Math.addExact(original, own.size() == all.size()
                                                        ? line.originalMinor() : own.stream()
                                                                .mapToLong(LinePortions.Portion::amountMinor)
                                                                .reduce(0, Math::addExact));
                                                effective = Math.addExact(effective, all.isEmpty() ? line.effectiveMinor()
                                                        : own.stream().filter(p -> !p.gifted())
                                                                .mapToLong(LinePortions.Portion::keptMinor)
                                                                .reduce(0, Math::addExact));
                                            }
                                        rows.add(new ReceivableBatch(batch, null, null, read.currency(), original,
                                                effective, Math.subtractExact(effective, original), null));
                                    });
                            returnPreview.set(rows);
                            return localSourceHash(e, store, check, economicHash(sources));
                        });
        var rows = returnPreview.get();
        returnPreview.remove();
        if (!economicHash(sources).equals(economicHash(coreSources(e, store, check)))) conflict();
        return new ReceivablePreview(check, rows, hash, false);
    }

    /** 一桌的应收来源：有零售订单的批次读零售；后付不建零售订单的批次读 {@link UnbilledBatchReceivable}。 */
    private record Sources(Map<String, Result> core, Map<String, UnbilledBatchReceivable.Batch> unbilled) { }

    private Sources coreSources(String e, String store, String check) {
        return new Sources(retailSources(e, store, check), unbilledSources(e, store, check));
    }

    private Map<String, UnbilledBatchReceivable.Batch> unbilledSources(String e, String store, String check) {
        if (unbilled == null) return Map.of();
        return DataScopeContext.executeWithoutScope(() -> {
            var result = new TreeMap<String, UnbilledBatchReceivable.Batch>();
            var accepted = mapper.checkCollaborationSelectOrderLine(e, store, check).stream()
                    .filter(row -> "ACCEPTED".equals(row.text("status")))
                    .map(row -> row.text("batch_no"))
                    .collect(Collectors.toCollection(TreeSet::new));
            for (var number : accepted) {
                if (bindings.selectCount(Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                        .eq(FnbCoreOrderBinding::getEntityNo, e)
                        .eq(FnbCoreOrderBinding::getBatchNo, number)) > 0) continue;
                var batch = batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                        .eq(FnbOrderBatch::getEntityNo, e)
                        .eq(FnbOrderBatch::getStoreNo, store)
                        .eq(FnbOrderBatch::getBatchNo, number));
                if (batch == null || !"POSTPAY".equals(batch.getPayMode())
                        || !"DINE_IN".equals(batch.getFulfillment())) continue;
                result.put(number, unbilled.read(batch));
            }
            return result;
        });
    }

    private Map<String, Result> retailSources(String e, String store, String check) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Business source owner calls must not hold FOOD locks");
        if (orderSources == null) return Map.of();
        var owner = orderSources.get();
        if (owner == null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        var result = new TreeMap<String, Result>();
        for (var row : mapper.currentCoreBindings(e, store, check)) {
            var actual =
                    owner.getForStore(
                            new Scope("MAIN", e, store), "SYSTEM", row.text("payment_root_no"));
            if (!row.text("store_order_no").equals(actual.subOrderNo())) conflict();
            result.put(row.text("batch_no"), actual);
        }
        return result;
    }

    private String economicHash(Sources sources) {
        var rows = new TreeMap<String, Object>();
        sources.unbilled().forEach(
                (batch, read) ->
                        rows.put(batch, Arrays.asList("UNBILLED", read.currency(), read.lines())));
        sources.core().forEach(
                (batch, result) ->
                        rows.put(
                                batch,
                                Arrays.asList(
                                        result.orderNo(),
                                        result.subOrderNo(),
                                        result.actualReceivableMinor(),
                                        result.actualAllocations(),
                                        result.amendmentSourceHash())));
        return FoodCommandFingerprint.hash(json.writeValueAsString(rows));
    }

    private String localSourceHash(String e, String store, String check, String coreHash) {
        long version = version(e, store, check);
        var source = mapper.checkCollaborationSelectOrderLine(e, store, check);
        return FoodCommandFingerprint.hash(
                "CHECK_SERVICE_SOURCE_V1",
                e,
                store,
                check,
                Long.toString(version),
                json.writeValueAsString(source),
                json.writeValueAsString(mapper.checkFormEvidence(e, store, check)),
                Objects.toString(coreHash, ""));
    }

    @Override
    public String currentLineOwner(String e, String store, String line) {
        var rows = mapper.checkCollaborationSelectOrderLine2(e, store, line);
        if (rows.size() > 1) throw BizException.of(ErrorCode.FOOD_LINE_SPLIT);
        if (rows.size() != 1 || rows.getFirst().text("current_check_no") == null)
            throw BizException.of(ErrorCode.CONFLICT);
        return (String) rows.getFirst().text("current_check_no");
    }

    @Override
    public OperationVO releaseService(
            String e,
            String store,
            String actor,
            String check,
            long expected,
            String reason,
            String key) {
        validate(e, store, actor, check, key);
        if (reason == null || reason.isBlank()) bad();
        OperationVO result =
                tx.execute(
                t ->
                        journal.execute(
                                key,
                                "RELEASE_CHECK_SERVICE", e, store,
                                actor,
                                FoodCommandFingerprint.hash(check, Long.toString(expected), reason),
                                OperationVO.class,
                                () -> {
                                    // 先锁帐单行，下面的读才都在锁之后：送单提交「准备中」的批次后也要锁这一行问一次，
                                    // 所以批次要么在这里数得到，要么问的时候已经放台、被作废。
                                    guard.assertPartyMutable(e, store, check);
                                    if (version(e, store, check) != expected) conflict();
                                    var lines =
                                            mapper.checkCollaborationSelectOrderLine3(
                                                    e, store, check);
                                    if (mapper.checkCollaborationCountOrderBatch(e, store, check)
                                            > 0) conflict();
                                    if (unfinished == null) conflict();
                                    if (unfinished.any(e, store, check))
                                        throw BizException.of(ErrorCode.FOOD_DISHES_UNFINISHED);
                                    for (var row : lines) {
                                        String line = (String) row.get("food_line_no");
                                        if (mapper.checkCollaborationCountReturnItem(e, line) > 0)
                                            conflict();
                                    }
                                    // 堂食权益在行业库：只读判断，不跨库加锁。
                                    if (industry.buffetEntitlements(
                                                    e, mapper.formNosForCheck(e, check), true)
                                            > 0) conflict();
                                    if (industry.checkCollaborationCountTableOccupancy(e, check) > 0)
                                        conflict();
                                    // 占台在行业库：放台提交后再结束（见方法末尾），这里不跨库写。
                                    // Service release is independent of receivable/payment
                                    // completion; status and closed_at stay untouched.
                                    mapper.checkCollaborationUpdateCheck(actor, e, store, check);
                                    guard.invalidateShares(e, store, check, actor, reason);
                                    String op = BizKey.next("FCOP");
                                    audit(
                                            e,
                                            store,
                                            actor,
                                            op,
                                            "CHECK_SERVICE_RELEASE",
                                            check,
                                            reason,
                                            key,
                                            "SERVICE_RELEASED");
                                    return new OperationVO(op, "SUCCEEDED", expected + 1, check);
                                }));
        // 订单域先（放台已提交），业务域随后结束占台、更新翻台、通知空桌；都可重复执行，没做成的由清台补做扫描结束。
        // 放台已提交，这里起每一步只动还没动的。会话使用时不看服务状态，撤会话没有兜底：
        // 任何一步失败都让这次请求报错，同一个键重试时回执重放结果，再把这几步补做一遍。
        sessions.get().revokeCheckSessions(e, store, check, actor);
        carts.get().closeCheckCarts(e, store, check, actor);
        tableOps.get().release(e, store, check, actor);
        return result;
    }

    @Override
    public MoveVO moveBatches(String entity, String store, String actor, MoveReq req, String key) {
        validate(entity, store, actor, key);
        if (req == null
                || req.source() == null
                || req.target() == null
                || req.source().checkNo().equals(req.target().checkNo())
                || req.batchNos() == null
                || req.batchNos().isEmpty()
                || req.batchNos().size() > 100
                || new HashSet<>(req.batchNos()).size() != req.batchNos().size()
                || req.reason() == null
                || req.reason().isBlank()) bad();
        return tx.execute(
                t ->
                        journal.execute(
                                key,
                                "MOVE_CHECK_BATCHES", entity, store,
                                actor,
                                FoodCommandFingerprint.hash(json.writeValueAsString(req)),
                                MoveVO.class,
                                () -> {
                                    var ordered =
                                            List.of(req.source(), req.target()).stream()
                                                    .sorted(
                                                            Comparator.comparing(
                                                                    CheckVersion::checkNo))
                                                    .toList();
                                    for (var c : ordered) {
                                        guard.assertPartyMutable(entity, store, c.checkNo());
                                        if (version(entity, store, c.checkNo()) != c.version())
                                            conflict();
                                    }
                                    String op = BizKey.next("FCOP");
                                    var batches = req.batchNos().stream().sorted().toList();
                                    for (var batch : batches) {
                                        var origin =
                                                mapper.checkCollaborationSelectOrderBatch(
                                                        entity, store, batch);
                                        if (origin.size() != 1
                                                || !"ACCEPTED"
                                                        .equals(origin.getFirst().text("status")))
                                            conflict();
                                        if (mapper.checkCollaborationCountCheckLineMembership(
                                                        entity, batch)
                                                > 0) conflict();
                                        var memberships =
                                                mapper.checkCollaborationSelectCheckBatchMembership(
                                                        entity, batch);
                                        if (memberships.size() > 1) conflict();
                                        String owner =
                                                (String)
                                                        (memberships.isEmpty()
                                                                ? origin.getFirst().text("check_no")
                                                                : memberships
                                                                        .getFirst()
                                                                        .text("check_no"));
                                        if (!req.source().checkNo().equals(owner)) conflict();
                                        if (mapper.checkCollaborationCountReturn(
                                                        entity, store, batch)
                                                > 0) conflict();
                                        var split = portionsOf(entity, List.of(batch));
                                        if (split.stream().anyMatch(p -> !p.checkNo().equals(owner)))
                                            throw BizException.of(ErrorCode.FOOD_LINE_SPLIT);
                                        if (!split.isEmpty())
                                            portions.move(entity, split, req.target().checkNo(), actor);
                                        mapper.checkCollaborationUpdateCheckBatchMembership(
                                                actor, entity, batch);
                                        mapper.checkCollaborationInsertCheckBatchMembership(
                                                entity,
                                                BizKey.next("FCBM"),
                                                req.target().checkNo(),
                                                batch,
                                                op,
                                                actor,
                                                actor);
                                    }
                                    for (var c : ordered) {
                                        guard.invalidateShares(
                                                entity, store, c.checkNo(), actor, req.reason());
                                        mapper.checkCollaborationUpdateCheck2(
                                                actor, entity, store, c.checkNo(), c.version());
                                        // Draft lines refer to their historical seat/check. Requote
                                        // on a new cart rather than moving identities.
                                        mapper.checkCollaborationUpdateCheckCart2(
                                                actor, entity, store, c.checkNo());
                                    }
                                    var result =
                                            new MoveVO(
                                                    op,
                                                    req.source().checkNo(),
                                                    req.target().checkNo(),
                                                    batches,
                                                    req.source().version() + 1,
                                                    req.target().version() + 1,
                                                    "SUCCEEDED");
                                    audit(
                                            entity,
                                            store,
                                            actor,
                                            op,
                                            "CHECK_BATCH_MOVE",
                                            req.source().checkNo(),
                                            req.reason(),
                                            key,
                                            json.writeValueAsString(result));
                                    moved(entity, store, req.source(), req.target(), "MOVE_BATCH", op, batches.stream()
                                            .map(no -> new CheckChanged.Dish(no, null, null)).toList());
                                    return result;
                                }));
    }

    @Override
    public LineMoveVO moveLines(String e, String store, String actor, LineMoveReq req, String key) {
        validate(e, store, actor, key);
        if (req == null
                || req.source() == null
                || req.target() == null
                || req.source().checkNo().equals(req.target().checkNo())
                || req.foodLineNos() == null
                || req.foodLineNos().isEmpty()
                || req.foodLineNos().size() > 100
                || new HashSet<>(req.foodLineNos()).size() != req.foodLineNos().size()
                || req.reason() == null
                || req.reason().isBlank()) bad();
        return tx.execute(
                t ->
                        journal.execute(
                                key,
                                "MOVE_CHECK_LINES", e, store,
                                actor,
                                FoodCommandFingerprint.hash(json.writeValueAsString(req)),
                                LineMoveVO.class,
                                () -> {
                                    var ordered =
                                            List.of(req.source(), req.target()).stream()
                                                    .sorted(
                                                            Comparator.comparing(
                                                                    CheckVersion::checkNo))
                                                    .toList();
                                    for (var c : ordered) {
                                        guard.assertPartyMutable(e, store, c.checkNo());
                                        if (version(e, store, c.checkNo()) != c.version())
                                            conflict();
                                    }
                                    String op = BizKey.next("FCOP");
                                    var dishes = new ArrayList<CheckChanged.Dish>();
                                    // Whole original lines (including their complete component
                                    // tree) preserve original quantities and allocations.
                                    for (String line :
                                            req.foodLineNos().stream().sorted().toList()) {
                                        var rows =
                                                mapper.checkCollaborationSelectOrderLine4(
                                                        e, store, line);
                                        if (rows.size() != 1) conflict();
                                        var original = rows.getFirst();
                                        dishes.add(new CheckChanged.Dish(original.text("batch_no"), line, null));
                                        var owners =
                                                mapper.checkCollaborationSelectCheckLineMembership(
                                                        e, line);
                                        if (owners.isEmpty())
                                            owners =
                                                    mapper
                                                            .checkCollaborationSelectCheckBatchMembership2(
                                                                    e, original.text("batch_no"));
                                        if (owners.size() > 1) conflict();
                                        var split = portionsOf(e, List.of(original.text("batch_no"))).stream()
                                                .filter(p -> p.foodLineNo().equals(line)).toList();
                                        if (split.stream().map(LinePortions.Portion::checkNo).distinct().count() > 1)
                                            throw BizException.of(ErrorCode.FOOD_LINE_SPLIT);
                                        // 整道按份拆到别桌的，跟份走
                                        String owner = !split.isEmpty() ? split.getFirst().checkNo()
                                                : (String)
                                                        (owners.isEmpty()
                                                                ? original.text("check_no")
                                                                : owners.getFirst()
                                                                        .text("check_no"));
                                        if (!req.source().checkNo().equals(owner)) conflict();
                                        if (mapper.checkCollaborationCountReturnItem2(e, line) > 0)
                                            conflict();
                                        if (mapper.checkCollaborationCountSettlementItem(
                                                        e, original.text("batch_no"))
                                                > 0) conflict();
                                        if (!split.isEmpty())
                                            portions.move(e, split, req.target().checkNo(), actor);
                                        mapper.checkCollaborationUpdateCheckLineMembership(
                                                actor, e, line);
                                        mapper.checkCollaborationInsertCheckLineMembership(
                                                e,
                                                store,
                                                BizKey.next("FCLM"),
                                                req.target().checkNo(),
                                                original.text("batch_no"),
                                                line,
                                                line,
                                                original.text("seat_no"),
                                                original.decimal("qty"),
                                                original.text("unit"),
                                                op,
                                                actor,
                                                actor);
                                    }
                                    for (var c : ordered) {
                                        guard.invalidateShares(
                                                e, store, c.checkNo(), actor, req.reason());
                                        mapper.checkCollaborationUpdateCheck3(
                                                actor, e, store, c.checkNo(), c.version());
                                        mapper.checkCollaborationUpdateCheckCart3(
                                                actor, e, store, c.checkNo());
                                    }
                                    var result =
                                            new LineMoveVO(
                                                    op,
                                                    req.source().checkNo(),
                                                    req.target().checkNo(),
                                                    req.foodLineNos(),
                                                    "SUCCEEDED");
                                    audit(
                                            e,
                                            store,
                                            actor,
                                            op,
                                            "CHECK_LINE_MOVE",
                                            req.source().checkNo(),
                                            req.reason(),
                                            key,
                                            json.writeValueAsString(result));
                                    moved(e, store, req.source(), req.target(), "MOVE_LINES", op, dishes);
                                    return result;
                                }));
    }

    @Override
    public FreezeVO freeze(
            String entity, String store, String actor, String check, FreezeReq req, String key) {
        validate(entity, store, actor, key);
        if (req == null) bad();
        String coreHash = economicHash(coreSources(entity, store, check));
        return tx.execute(
                t ->
                        journal.execute(
                                key,
                                "FREEZE_CHECK", entity, store,
                                actor,
                                FoodCommandFingerprint.hash(check, json.writeValueAsString(req)),
                                FreezeVO.class,
                                () -> {
                                    guard.assertMutable(entity, store, check);
                                    guard.assertNoPendingChanges(entity, store, check);
                                    if (version(entity, store, check) != req.checkVersion()
                                            || !localSourceHash(entity, store, check, coreHash)
                                                    .equals(req.sourceHash())) conflict();
                                    String no = BizKey.next("FCFR");
                                    mapper.checkCollaborationInsertCheckFreeze(
                                            entity,
                                            store,
                                            no,
                                            check,
                                            check,
                                            req.sourceHash(),
                                            req.reason(),
                                            actor,
                                            actor);
                                    audit(
                                            entity,
                                            store,
                                            actor,
                                            no,
                                            "CHECK_FREEZE",
                                            check,
                                            req.reason(),
                                            key,
                                            req.sourceHash());
                                    changed(entity, store, check, "FREEZE", no);
                                    return new FreezeVO(no, check, req.sourceHash(), "ACTIVE", 0);
                                }));
    }

    @Override
    public FreezeVO release(
            String entity,
            String store,
            String actor,
            String no,
            long expected,
            String reason,
            String key) {
        validate(entity, store, actor, key);
        if (reason == null || reason.isBlank()) bad();
        return tx.execute(
                t ->
                        journal.execute(
                                key,
                                "RELEASE_CHECK_FREEZE", entity, store,
                                actor,
                                FoodCommandFingerprint.hash(no, Long.toString(expected), reason),
                                FreezeVO.class,
                                () -> {
                                    var initial =
                                            mapper.checkCollaborationSelectCheckFreeze(
                                                    entity, store, no);
                                    if (initial.size() != 1)
                                        throw BizException.of(ErrorCode.NOT_FOUND);
                                    String check = (String) initial.getFirst().text("check_no");
                                    version(entity, store, check);
                                    var rows =
                                            mapper.checkCollaborationSelectCheckFreeze2(
                                                    entity, store, no);
                                    var row = rows.getFirst();
                                    if (((Number) row.get("version")).longValue() != expected
                                            || !"ACTIVE".equals(row.text("status"))) conflict();
                                    if (mapper.checkCollaborationCountSettlementItem2(
                                                    entity, check, store)
                                            > 0) conflict();
                                    mapper.checkCollaborationUpdateCheckFreeze(actor, no, entity);
                                    changed(entity, store, check, "UNFREEZE", no);
                                    audit(
                                            entity,
                                            store,
                                            actor,
                                            no,
                                            "CHECK_UNFREEZE",
                                            check,
                                            reason,
                                            key,
                                            (String) row.text("source_hash"));
                                    return new FreezeVO(
                                            no,
                                            check,
                                            (String) row.text("source_hash"),
                                            "RELEASED",
                                            expected + 1);
                                }));
    }

    private long version(String e, String s, String c) {
        var rows = mapper.checkCollaborationSelectCheck(e, s, c);
        if (rows.size() != 1) throw BizException.of(ErrorCode.NOT_FOUND);
        return ((Number) rows.getFirst().get("version")).longValue();
    }

    private static final Set<String> MOVES = Set.of("CHECK_BATCH_MOVE", "CHECK_LINE_MOVE");

    private void audit(
            String e,
            String s,
            String actor,
            String no,
            String action,
            String object,
            String reason,
            String key,
            String after) {
        mapper.checkCollaborationInsertActionLog(
                e,
                s,
                // 移菜、移批次记归属表同一个操作号，查得出移到了哪张单；冻结与解冻共用一个号，另取
                MOVES.contains(action) ? no : BizKey.next("FCAC"),
                object,
                action,
                actor,
                reason,
                FoodCommandFingerprint.hash(key),
                FoodCommandFingerprint.hash(after),
                actor,
                actor);
    }

    private static void validate(String... values) {
        for (var v : values) if (v == null || v.isBlank() || v.length() > 128) bad();
    }

    private static void bad() {
        throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static void conflict() {
        throw BizException.of(ErrorCode.CONFLICT);
    }
}

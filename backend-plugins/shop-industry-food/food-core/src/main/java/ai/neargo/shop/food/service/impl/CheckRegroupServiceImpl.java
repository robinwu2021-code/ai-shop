package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CheckCollaborationContracts.CheckVersion;
import ai.neargo.shop.food.dto.CheckRegroupContracts.CheckMergeVO;
import ai.neargo.shop.food.dto.CheckRegroupContracts.LineSplitVO;
import ai.neargo.shop.food.dto.CheckRegroupContracts.MergeReq;
import ai.neargo.shop.food.dto.CheckRegroupContracts.SplitPortion;
import ai.neargo.shop.food.dto.CheckRegroupContracts.SplitReq;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper.OwnedLine;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.service.CheckBusinessGuardService;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.CheckRegroupService;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.food.service.support.BusinessCommandJournal;
import ai.neargo.shop.food.service.support.CheckOperationLog;
import ai.neargo.shop.food.service.support.CheckSettlementState;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout.Outstanding;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout.Remaining;
import ai.neargo.shop.food.service.support.LinePortions;
import ai.neargo.shop.food.service.support.LinePortions.Portion;
import ai.neargo.shop.food.service.support.TableOccupancyOperations;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import ai.neargo.shop.spi.food.CheckChanged;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 两桌合并、按份拆给别桌（TDD-餐饮赠菜合并与按份拆 §3.6）。
 *
 * <p>合并：先在事务外问清两桌都没收过钱、没有说不清的单；再在一个行业库事务里锁两张
 * 预点单、改归属、加人数、旧帐单转已并桌。提交之后才撤旧桌会话、关购物车、放台，每步可重复，没做成时同一个键重送会补做。
 *
 * <p>按份拆：几份改归别桌，厨房不重出单；分出去的向下取整，零头留在原来那桌，两桌合计不变。只写行业库，一个事务做完。
 */
public class CheckRegroupServiceImpl implements CheckRegroupService {
    /** 操作记录的动作名 */
    public static final String MERGE = "CHECK_MERGE";
    public static final String SPLIT = "CHECK_LINE_SPLIT";
    private static final String MERGE_COMMAND = "MERGE_CHECKS";
    private static final String SPLIT_COMMAND = "SPLIT_CHECK_LINES";

    private final DiningPostpayCheckout checkout;
    private final LinePortions portions;
    private final CheckMapper checks;
    private final OrderLineMapper lines;
    private final FoodBusinessOperationsMapper mapper;
    private final FoodIndustryOperationsMapper industry;
    private final CheckBusinessGuardService guard;
    private final CheckSettlementState state;
    private final Parties parties;
    private final BusinessCommandJournal journal;
    private final CheckOperationLog log;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    /** 入桌、购物车、桌台三个模块的写入口：那几张表归它们写 */
    public record Parties(Supplier<DiningSessionService> sessions, Supplier<CheckCartService> carts,
            Supplier<TableOccupancyOperations> tables) { }

    public CheckRegroupServiceImpl(DiningPostpayCheckout checkout, LinePortions portions, CheckMapper checks,
            OrderLineMapper lines, OperationReceiptMapper receipts, FoodBusinessOperationsMapper mapper,
            FoodIndustryOperationsMapper industry, CheckBusinessGuardService guard, CheckSettlementState state,
            Parties parties, ObjectMapper json, Clock clock, PlatformTransactionManager manager) {
        this.checkout = checkout;
        this.portions = portions;
        this.checks = checks;
        this.lines = lines;
        this.mapper = mapper;
        this.industry = industry;
        this.guard = guard;
        this.state = state;
        this.parties = parties;
        this.journal = new BusinessCommandJournal(mapper, json);
        this.log = new CheckOperationLog(receipts, json, clock);
        this.json = json;
        tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 操作记录的明细：两张帐单各记一条，内容相同 */
    public record Logged(String operationNo, String sourceCheckNo, String targetCheckNo, List<Dish> items) { }

    public record Dish(String batchNo, String foodLineNo, BigDecimal qty) { }

    @Override
    public CheckMergeVO merge(String entity, String store, String actor, MergeReq req, String key) {
        String source = req.source().checkNo(), target = req.target().checkNo();
        if (source.equals(target)) throw BizException.of(ErrorCode.BAD_REQUEST);
        String hash = FoodCommandFingerprint.hash("check-merge:v1", json.writeValueAsString(req));
        var prior = sql(() -> tx.execute(t -> journal.find(key, MERGE_COMMAND, entity, store, actor, hash,
                CheckMergeVO.class)));
        var result = prior != null ? prior : merged(entity, store, actor, req, key, hash);
        // 会话使用时不看帐单状态，撤会话没有别的兜底：哪一步失败都让这次请求报错，同一个键重送再补做
        parties.sessions().get().revokeCheckSessions(entity, store, source, actor);
        parties.carts().get().closeCheckCarts(entity, store, source, actor);
        parties.tables().get().mergedAway(entity, store, source, actor);
        reseat(entity, store, target, actor);
        return result;
    }

    @Override
    public LineSplitVO split(String entity, String store, String actor, SplitReq req, String key) {
        String source = req.source().checkNo(), target = req.target().checkNo();
        var asked = req.items().stream().map(i -> Arrays.asList(i.foodLineNo(), i.portionNo())).distinct().count();
        if (source.equals(target) || asked != req.items().size()) throw BizException.of(ErrorCode.BAD_REQUEST);
        String hash = FoodCommandFingerprint.hash("check-line-split:v1", json.writeValueAsString(req));
        var prior = sql(() -> tx.execute(t -> journal.find(key, SPLIT_COMMAND, entity, store, actor, hash,
                LineSplitVO.class)));
        if (prior != null) return prior;
        var read = checkout.remaining(entity, store, actor, source);
        return sql(() -> tx.execute(t -> journal.execute(key, SPLIT_COMMAND, entity, store, actor, hash,
                LineSplitVO.class, () -> {
                    for (var one : ordered(req.source(), req.target())) {
                        guard.assertPartyMutable(entity, store, one.checkNo());
                        var row = state.find(entity, store, one.checkNo());
                        if (row.getVersion() != one.version() || !"POSTPAY".equals(row.getPayMode()))
                            throw BizException.of(ErrorCode.CONFLICT);
                    }
                    if (!read.facts().equals(checkout.facts(entity, store, source)))
                        throw BizException.of(ErrorCode.CONFLICT);
                    return divide(entity, store, actor, req, key, read);
                })));
    }

    private LineSplitVO divide(String entity, String store, String actor, SplitReq req, String key, Remaining read) {
        String source = req.source().checkNo(), target = req.target().checkNo(), operation = BizKey.next("FACT");
        var given = new ArrayList<Portion>();
        for (var item : req.items()) {
            var dish = read.dishes().get(item.foodLineNo());
            // 不在这桌、还没受理、已退光、已单独付过的都不能拆
            if (dish == null || mapper.checkCollaborationCountSettlementItem(entity, dish.batch().getBatchNo()) > 0)
                throw BizException.of(ErrorCode.CONFLICT);
            if (mapper.checkCollaborationCountReturnItem(entity, item.foodLineNo()) > 0)
                throw BizException.of(ErrorCode.FOOD_RETURN_PENDING);
            given.addAll(portions.cut(new LinePortions.Cut(entity, store, actor, source, target,
                    checkout.step(dish.currency()), operation), dish, item.portionNo(), item.qty()));
        }
        var logged = new Logged(operation, source, target, given.stream()
                .map(p -> new Dish(p.batchNo(), p.foodLineNo(), p.kept())).toList());
        for (var one : List.of(req.source(), req.target())) {
            if (mapper.checkCollaborationUpdateCheck3(actor, entity, store, one.checkNo(), one.version()) != 1)
                throw BizException.of(ErrorCode.CONFLICT);
            finish(entity, store, actor, one.checkNo(), SPLIT, logged, req.reason(), key);
        }
        return new LineSplitVO(operation, source, target, req.source().version() + 1, req.target().version() + 1,
                given.stream().map(p -> new SplitPortion(p.foodLineNo(), p.portionNo(), p.checkNo(), p.kept(),
                        p.keptMinor())).toList());
    }

    /** 两张帐单各做一次：分帐方案作废、记操作记录、发「预点单变了」 */
    private void finish(String entity, String store, String actor, String check, String action, Logged logged,
            String reason, String key) {
        guard.invalidateShares(entity, store, check, actor, reason);
        log.write(entity, store, actor, check, action,
                check.equals(logged.sourceCheckNo()) ? logged.operationNo() : BizKey.next("FACT"), reason, key, logged);
        state.publish(entity, store, check, action, logged.operationNo(), reason,
                check.equals(logged.targetCheckNo()) ? moved(entity, logged) : null);
    }

    /** 打印移菜单要的：放台在提交之后，这时两桌的桌号都还在 */
    private CheckChanged.Moved moved(String entity, Logged logged) {
        var tables = parties.tables().get();
        return new CheckChanged.Moved(TableOccupancyOperations.tableNos(tables.active(entity, logged.sourceCheckNo())),
                TableOccupancyOperations.tableNos(tables.active(entity, logged.targetCheckNo())),
                logged.items().stream().map(d -> new CheckChanged.Dish(d.batchNo(), d.foodLineNo(), d.qty())).toList());
    }

    /** 锁的顺序 */
    private static List<CheckVersion> ordered(CheckVersion one, CheckVersion other) {
        return Stream.of(one, other).sorted(Comparator.comparing(CheckVersion::checkNo)).toList();
    }

    private CheckMergeVO merged(String entity, String store, String actor, MergeReq req, String key, String hash) {
        var ordered = ordered(req.source(), req.target());
        var facts = new HashMap<String, Outstanding>();
        for (var one : ordered) facts.put(one.checkNo(), mergeable(entity, store, actor, one));
        if (facts.values().stream().map(Outstanding::currency).filter(Objects::nonNull).distinct().count() > 1)
            throw BizException.of(ErrorCode.FOOD_CHECK_NOT_MERGEABLE);
        return sql(() -> tx.execute(t -> journal.execute(key, MERGE_COMMAND, entity, store, actor, hash,
                CheckMergeVO.class, () -> {
                    lock(entity, store, ordered, facts);
                    return move(entity, store, actor, req, key);
                })));
    }

    /** 能不能并：没在结帐、没收过钱、单都受理完、退菜都定案。要问零售，在事务外 */
    private Outstanding mergeable(String entity, String store, String actor, CheckVersion asked) {
        var row = sql(() -> state.find(entity, store, asked.checkNo()));
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (CheckSettlementState.SETTLING.equals(row.getStatus()) || !"POSTPAY".equals(row.getPayMode()))
            throw BizException.of(ErrorCode.FOOD_CHECK_NOT_MERGEABLE);
        if (row.getVersion() != asked.version() || !CheckSettlementState.OPEN.equals(row.getStatus())
                || !"OPEN".equals(row.getServiceState())) throw BizException.of(ErrorCode.CONFLICT);
        try {
            return checkout.outstandingDishes(entity, store, actor, asked.checkNo());
        } catch (BizException unclear) {
            if (unclear.errorCode() != ErrorCode.CONFLICT) throw unclear;
            throw BizException.of(ErrorCode.FOOD_CHECK_NOT_MERGEABLE);
        }
    }

    /** 按编号顺序锁两张；上面读完之后又下了单、退了菜、分了份的要重来 */
    private void lock(String entity, String store, List<CheckVersion> ordered, Map<String, Outstanding> facts) {
        for (var one : ordered) {
            guard.assertPartyMutable(entity, store, one.checkNo());
            if (state.find(entity, store, one.checkNo()).getVersion() != one.version()
                    || !facts.get(one.checkNo()).facts().equals(checkout.facts(entity, store, one.checkNo())))
                throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private CheckMergeVO move(String entity, String store, String actor, MergeReq req, String key) {
        String source = req.source().checkNo(), target = req.target().checkNo();
        // 放题没结束、桌由外部占用：同放台一样不能空出来
        if (industry.buffetEntitlements(entity, mapper.formNosForCheck(entity, source), true) > 0
                || industry.checkCollaborationCountTableOccupancy(entity, source) > 0)
            throw BizException.of(ErrorCode.FOOD_CHECK_NOT_MERGEABLE);
        String operation = BizKey.next("FACT");
        var logged = new Logged(operation, source, target, dishes(entity, source, checks.owned(entity, store, source)));
        for (var line : mapper.checkRegroupOwnedLines(entity, store, source)) {
            String no = line.text("food_line_no");
            mapper.checkCollaborationUpdateCheckLineMembership(actor, entity, no);
            mapper.checkCollaborationInsertCheckLineMembership(entity, store, BizKey.next("FCLM"), target,
                    line.text("batch_no"), no, no, line.text("source_seat_no"), line.decimal("qty"), line.text("unit"),
                    operation, actor, actor);
        }
        for (var batch : mapper.checkRegroupOwnedBatches(entity, store, source)) {
            mapper.checkCollaborationUpdateCheckBatchMembership(actor, entity, batch);
            mapper.checkCollaborationInsertCheckBatchMembership(entity, BizKey.next("FCBM"), target, batch, operation,
                    actor, actor);
        }
        portions.moveAll(entity, store, source, target, actor);
        FnbCheck from = state.find(entity, store, source), to = state.find(entity, store, target);
        int party = Math.addExact(from.getPartySize(), to.getPartySize());
        if (!state.merged(from, actor) || !state.joined(to, party, actor)) throw BizException.of(ErrorCode.CONFLICT);
        for (var check : List.of(source, target)) finish(entity, store, actor, check, MERGE, logged, req.reason(), key);
        return new CheckMergeVO(operation, source, target, req.target().version() + 1, party, "SUCCEEDED");
    }

    /** 这几道菜的批次与份数，给操作记录用 */
    private List<Dish> dishes(String entity, String check, List<OwnedLine> owned) {
        var numbers = owned.stream().map(OwnedLine::foodLineNo).filter(Objects::nonNull).toList();
        if (numbers.isEmpty()) return List.of();
        var split = portions.load(entity, owned.stream().map(OwnedLine::batchNo).distinct().toList());
        return lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                .eq(FnbOrderLine::getEntityNo, entity)
                .in(FnbOrderLine::getFoodLineNo, numbers)
                .orderByAsc(FnbOrderLine::getId)).stream()
                .map(l -> new Dish(l.getBatchNo(), l.getFoodLineNo(), split.dish(l.getFoodLineNo()).isEmpty()
                        ? l.getQty() : split.dish(l.getFoodLineNo()).stream().filter(p -> p.checkNo().equals(check))
                                .map(Portion::kept).reduce(BigDecimal.ZERO, BigDecimal::add))).toList();
    }

    /** 按加起来的人数重分留下那桌的座位；桌子坐不下时人数照记，占座留着原来的 */
    private void reseat(String entity, String store, String target, String actor) {
        var row = sql(() -> state.find(entity, store, target));
        if (!CheckSettlementState.live(row.getStatus())) return;
        try {
            parties.tables().get().reseat(entity, store, target, actor, row.getPartySize(), false, () -> { });
        } catch (BizException full) {
            // 坐不下
        }
    }

    private static <T> T sql(Supplier<T> body) {
        return DataScopeContext.executeWithoutScope(body);
    }
}

package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftReq;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftResultVO;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftVO;
import ai.neargo.shop.food.dto.CheckGiftContracts.Item;
import ai.neargo.shop.food.dto.CheckGiftContracts.ListReq;
import ai.neargo.shop.food.dto.CheckGiftContracts.RevokeReq;
import ai.neargo.shop.food.entity.FnbLineGift;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.LineGiftMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.service.CheckGiftService;
import ai.neargo.shop.food.service.support.BusinessCommandJournal;
import ai.neargo.shop.food.service.CheckBusinessGuardService;
import ai.neargo.shop.food.service.support.CheckOperationLog;
import ai.neargo.shop.food.service.support.CheckOperationRules;
import ai.neargo.shop.food.service.support.CheckSettlementState;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout.Remaining;
import ai.neargo.shop.food.service.support.GiftCosts;
import ai.neargo.shop.food.service.support.LinePortions;
import ai.neargo.shop.food.service.support.LinePortions.Portion;
import ai.neargo.shop.food.service.support.RowTimes;
import ai.neargo.shop.food.service.support.TableOccupancyOperations;
import ai.neargo.shop.spi.merchant.ManagerGrantPort;
import ai.neargo.shop.spi.merchant.ManagerGrantPort.Approval;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 赠菜（TDD-餐饮赠菜合并与按份拆 §3.6）：先在事务外问清各道菜还值多少、核销授权单，再在一个行业库事务里锁预点单、
 * 分份、记赠送、写操作记录、发「预点单变了」。
 */
public class CheckGiftServiceImpl implements CheckGiftService {
    /** 操作记录的动作名 */
    public static final String GIFT = "CHECK_LINE_GIFT";
    public static final String REVOKE = "CHECK_LINE_GIFT_REVOKE";
    private static final int MAX_DAYS = 31;

    private final DiningPostpayCheckout checkout;
    private final LinePortions portions;
    private final LineGiftMapper gifts;
    private final TableOccupancyMapper occupancies;
    private final CheckOperationLog log;
    private final FoodBusinessOperationsMapper mapper;
    private final CheckBusinessGuardService guard;
    private final BusinessCommandJournal journal;
    private final CheckSettlementState events;
    private final Supplier<ManagerGrantPort> grants;
    private final Supplier<GoodsCatalogQueryPort> goods;
    private final GiftCosts costs;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate tx;

    public CheckGiftServiceImpl(DiningPostpayCheckout checkout, LinePortions portions, LineGiftMapper gifts,
            TableOccupancyMapper occupancies, OperationReceiptMapper receipts, FoodBusinessOperationsMapper mapper,
            CheckBusinessGuardService guard, CheckSettlementState events, Supplier<ManagerGrantPort> grants,
            Supplier<GoodsCatalogQueryPort> goods, GiftCosts costs, ObjectMapper json, Clock clock, PlatformTransactionManager manager) {
        this.checkout = checkout;
        this.portions = portions;
        this.gifts = gifts;
        this.occupancies = occupancies;
        this.log = new CheckOperationLog(receipts, json, clock);
        this.mapper = mapper;
        this.guard = guard;
        this.journal = new BusinessCommandJournal(mapper, json);
        this.events = events;
        this.grants = grants;
        this.goods = goods;
        this.costs = costs;
        this.json = json;
        this.clock = clock;
        tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 操作记录里带的金额与菜，给整桌操作记录列出来 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Logged(long giftMinor, String currency, String approverNo, String grantNo, List<Dish> items) { }

    public record Dish(String foodLineNo, BigDecimal qty) { }

    @Override
    public GiftResultVO gift(String entity, String store, String actor, GiftReq req, String requesterNo, String key) {
        reason(req.reason());
        var asked = new HashSet<List<String>>();
        for (var item : req.items())
            if (!asked.add(Arrays.asList(item.foodLineNo(), item.portionNo())))
                throw BizException.of(ErrorCode.BAD_REQUEST);
        String hash = FoodCommandFingerprint.hash("check-gift:v1", json.writeValueAsString(req));
        var prior = sql(() -> tx.execute(t -> journal.find(key, "GIFT_CHECK_LINES", entity, store, actor, hash,
                GiftResultVO.class)));
        if (prior != null) return prior;
        var read = checkout.remaining(entity, store, actor, req.checkNo());
        var names = names(entity, store, read.dishes().values().stream()
                .collect(HashMap::new, (m, d) -> m.put(d.line().getFoodLineNo(), d.line().getGoodsNo()), Map::putAll));
        var approval = approve(entity, store, req.grantNo(), requesterNo, GIFT, req.checkNo(), hash, key);
        return sql(() -> tx.execute(t -> journal.execute(key, "GIFT_CHECK_LINES", entity, store, actor, hash,
                GiftResultVO.class, () -> {
                    lock(entity, store, req.checkNo(), req.version());
                    // 上面读完之后又下了单、退了菜、分了份：金额已经不对，重来
                    if (!read.facts().equals(checkout.facts(entity, store, req.checkNo())))
                        throw BizException.of(ErrorCode.CONFLICT);
                    String operation = BizKey.next("FACT");
                    var added = new ArrayList<FnbLineGift>();
                    for (var item : req.items())
                        for (var given : pick(entity, store, actor, req.checkNo(), item, read, operation))
                            added.add(insert(entity, store, actor, req, given, read, operation, approval));
                    return finish(entity, store, actor, req.checkNo(), req.version(), GIFT, operation, req.reason(), key,
                            approval, req.grantNo(), added, names);
                })));
    }

    /** 从这道菜里拿出要赠的那几份：没分过份的先分 */
    private List<Portion> pick(String entity, String store, String actor, String checkNo, Item item, Remaining read,
            String operation) {
        var dish = read.dishes().get(item.foodLineNo());
        // 不在这桌、还没受理、已退光、已单独付过的都不能赠
        if (dish == null) throw BizException.of(ErrorCode.CONFLICT);
        if (mapper.checkCollaborationCountReturnItem(entity, item.foodLineNo()) > 0)
            throw BizException.of(ErrorCode.FOOD_RETURN_PENDING);
        return portions.cut(new LinePortions.Cut(entity, store, actor, checkNo, checkNo,
                checkout.step(dish.currency()), operation), dish, item.portionNo(), item.qty());
    }

    private FnbLineGift insert(String entity, String store, String actor, GiftReq req, Portion given, Remaining read,
            String operation, Approval approval) {
        var row = new FnbLineGift();
        row.setTenantNo("MAIN");
        row.setVersion(0L);
        row.setDeleted(0);
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        row.setCreatedAt(RowTimes.local(clock.instant()));
        row.setUpdatedAt(row.getCreatedAt());
        row.setEntityNo(entity);
        row.setStoreNo(store);
        row.setGiftNo(BizKey.next("FLGF"));
        row.setCheckNo(req.checkNo());
        row.setBatchNo(given.batchNo());
        row.setFoodLineNo(given.foodLineNo());
        row.setPortionNo(given.portionNo());
        row.setActivePortionNo(given.portionNo());
        row.setBusinessDate(read.dishes().get(given.foodLineNo()).batch().getBusinessDate());
        row.setQty(given.kept());
        row.setGiftAmount(given.keptMinor());
        row.setCurrency(given.currency());
        row.setReason(req.reason());
        row.setOperatorNo(actor);
        if (approval != null) {
            row.setApproverNo(approval.approverNo());
            row.setGrantNo(approval.grantNo());
        }
        row.setOperationNo(operation);
        row.setStatus(FnbLineGift.ACTIVE);
        if (gifts.insert(row) != 1) throw BizException.of(ErrorCode.CONFLICT);
        return row;
    }

    @Override
    public GiftResultVO revoke(String entity, String store, String actor, RevokeReq req, String requesterNo,
            String key) {
        reason(req.reason());
        if (new HashSet<>(req.giftNos()).size() != req.giftNos().size()) throw BizException.of(ErrorCode.BAD_REQUEST);
        String hash = FoodCommandFingerprint.hash("check-gift-revoke:v1", json.writeValueAsString(req));
        var prior = sql(() -> tx.execute(t -> journal.find(key, "REVOKE_CHECK_GIFTS", entity, store, actor, hash,
                GiftResultVO.class)));
        if (prior != null) return prior;
        var asked = sql(() -> gifts.selectList(scoped(entity, store).in(FnbLineGift::getGiftNo, req.giftNos())));
        if (asked.size() != req.giftNos().size()) throw BizException.of(ErrorCode.NOT_FOUND);
        var names = names(asked);
        var approval = approve(entity, store, req.grantNo(), requesterNo, REVOKE, req.checkNo(), hash, key);
        return sql(() -> tx.execute(t -> journal.execute(key, "REVOKE_CHECK_GIFTS", entity, store, actor, hash,
                GiftResultVO.class, () -> {
                    lock(entity, store, req.checkNo(), req.version());
                    var rows = gifts.selectList(scoped(entity, store).in(FnbLineGift::getGiftNo, req.giftNos())
                            .orderByAsc(FnbLineGift::getId));
                    var held = portions.load(entity, rows.stream().map(FnbLineGift::getBatchNo).distinct().toList())
                            .all().stream().filter(p -> p.gifted() && p.checkNo().equals(req.checkNo()))
                            .collect(Collectors.toMap(Portion::giftNo, Function.identity()));
                    var now = RowTimes.local(clock.instant());
                    for (var row : rows) {
                        var portion = held.get(row.getGiftNo());
                        // 已撤销，或那一份已经移到别桌
                        if (portion == null) throw BizException.of(ErrorCode.CONFLICT);
                        if (portion.pending().signum() != 0) throw BizException.of(ErrorCode.FOOD_RETURN_PENDING);
                        if (gifts.update(null, Wrappers.<FnbLineGift>lambdaUpdate()
                                .eq(FnbLineGift::getId, row.getId())
                                .eq(FnbLineGift::getStatus, FnbLineGift.ACTIVE)
                                .set(FnbLineGift::getStatus, FnbLineGift.REVOKED)
                                .set(FnbLineGift::getActivePortionNo, null)
                                .set(FnbLineGift::getRevokedBy, actor)
                                .set(FnbLineGift::getRevokedAt, now)
                                .set(FnbLineGift::getRevokeReason, req.reason())
                                .set(FnbLineGift::getRevokeApproverNo, approval == null ? null : approval.approverNo())
                                .set(FnbLineGift::getUpdatedBy, actor)
                                .set(FnbLineGift::getUpdatedAt, now)
                                .setSql("version=version+1")) != 1) throw BizException.of(ErrorCode.CONFLICT);
                        row.setStatus(FnbLineGift.REVOKED);
                        row.setRevokedBy(actor);
                        row.setRevokeApproverNo(approval == null ? null : approval.approverNo());
                        row.setRevokedAt(now);
                        row.setRevokeReason(req.reason());
                    }
                    return finish(entity, store, actor, req.checkNo(), req.version(), REVOKE, BizKey.next("FACT"),
                            req.reason(), key, approval, req.grantNo(), rows, names);
                })));
    }

    private void lock(String entity, String store, String checkNo, long version) {
        guard.assertPartyMutable(entity, store, checkNo);
        if (events.find(entity, store, checkNo).getVersion() != version) throw BizException.of(ErrorCode.CONFLICT);
    }

    /** 帐单版本加一（正在结帐的读到就要重算）、分帐方案作废、写操作记录、发「预点单变了」 */
    private GiftResultVO finish(String entity, String store, String actor, String checkNo, long version, String action,
            String operation, String reason, String key, Approval approval, String grantNo, List<FnbLineGift> rows,
            Map<String, String> names) {
        if (mapper.checkCollaborationUpdateCheck3(actor, entity, store, checkNo, version) != 1)
            throw BizException.of(ErrorCode.CONFLICT);
        guard.invalidateShares(entity, store, checkNo, actor, reason);
        log.write(entity, store, actor, checkNo, action, operation, reason, key, new Logged(
                rows.stream().mapToLong(FnbLineGift::getGiftAmount).sum(), rows.getFirst().getCurrency(),
                approval == null ? null : approval.approverNo(), approval == null ? null : grantNo,
                rows.stream().map(r -> new Dish(r.getFoodLineNo(), plain(r.getQty()))).toList()));
        events.publish(entity, store, checkNo, action, operation, reason);
        return new GiftResultVO(operation, checkNo, version + 1,
                rows.stream().map(r -> view(r, names.get(r.getFoodLineNo()), null, null)).toList());
    }

    /** 核销授权单；操作人自己有权限的回空。动作、帐单、内容、键都相同的重送还认同一张，换了哪样都不认 */
    private Approval approve(String entity, String store, String grantNo, String requesterNo, String action,
            String checkNo, String content, String key) {
        if (requesterNo == null) return null;
        var port = grants.get();
        if (port == null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        if (grantNo == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        return port.consume(entity, store, grantNo, CheckOperationRules.GIFT_PERM, requesterNo,
                FoodCommandFingerprint.hash("check-gift-grant:v2", entity, store, action, checkNo, content, key));
    }

    @Override
    public PageData<GiftVO> list(String entity, String store, String actor, ListReq query) {
        boolean byCheck = query.checkNo() != null;
        if (byCheck == (query.from() != null || query.to() != null)) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (!byCheck && (query.from() == null || query.to() == null || !query.from().isBefore(query.to())
                || ChronoUnit.DAYS.between(query.from(), query.to()) > MAX_DAYS))
            throw BizException.of(ErrorCode.BAD_REQUEST);
        int page = Objects.requireNonNullElse(query.page(), 1), size = Objects.requireNonNullElse(query.size(), 20);
        // 赠过再移到别桌的，两张预点单上都查得到
        var here = byCheck ? sql(() -> portions.heldBy(entity, store, query.checkNo())) : List.<String>of();
        Supplier<LambdaQueryWrapper<FnbLineGift>> filter = () -> {
            var where = scoped(entity, store);
            return byCheck
                    ? where.and(w -> w.eq(FnbLineGift::getCheckNo, query.checkNo())
                            .or(!here.isEmpty(), o -> o.in(FnbLineGift::getPortionNo, here)))
                    : where.ge(FnbLineGift::getBusinessDate, query.from()).lt(FnbLineGift::getBusinessDate, query.to());
        };
        long total = sql(() -> gifts.selectCount(filter.get()));
        var rows = sql(() -> gifts.selectList(filter.get().orderByDesc(FnbLineGift::getId)
                .last("LIMIT " + size + " OFFSET " + Math.multiplyExact((long) (page - 1), size))));
        var names = names(rows);
        var stays = stays(entity, rows);
        return PageData.of(rows.stream().map(r -> view(r, names.get(r.getFoodLineNo()),
                costs.of(entity, store, actor, r), tables(stays.get(r.getCheckNo()), r))).toList(), total, page, size);
    }

    private Map<String, List<FnbTableOccupancy>> stays(String entity, List<FnbLineGift> rows) {
        var checks = rows.stream().map(FnbLineGift::getCheckNo).distinct().toList();
        if (checks.isEmpty()) return Map.of();
        return sql(() -> occupancies.selectList(Wrappers.<FnbTableOccupancy>lambdaQuery()
                .select(FnbTableOccupancy::getCheckNo, FnbTableOccupancy::getTableNo, FnbTableOccupancy::getStartedAt,
                        FnbTableOccupancy::getEndedAt)
                .eq(FnbTableOccupancy::getEntityNo, entity)
                .in(FnbTableOccupancy::getCheckNo, checks)
                .orderByAsc(FnbTableOccupancy::getId))).stream()
                .collect(Collectors.groupingBy(FnbTableOccupancy::getCheckNo));
    }

    /** 赠的那一刻坐的桌；对不上时间就给坐过的最后一张 */
    private static List<String> tables(List<FnbTableOccupancy> stays, FnbLineGift gift) {
        if (stays == null) return List.of();
        var at = LocalDateTime.ofInstant(RowTimes.instant(gift.getCreatedAt()), ZoneOffset.UTC);
        var then = stays.stream().filter(s -> !s.getStartedAt().isAfter(at)
                && (s.getEndedAt() == null || s.getEndedAt().isAfter(at))).toList();
        return TableOccupancyOperations.tableNos(then.isEmpty() ? List.of(stays.getLast()) : then);
    }

    private static GiftVO view(FnbLineGift row, String name, GiftCosts.Cost cost, List<String> tableNos) {
        return new GiftVO(row.getGiftNo(), row.getCheckNo(), row.getBatchNo(), row.getFoodLineNo(), row.getPortionNo(),
                name, plain(row.getQty()), row.getGiftAmount(), row.getCurrency(), row.getReason(),
                row.getOperatorNo(), row.getApproverNo(), RowTimes.instant(row.getCreatedAt()), row.getStatus(),
                row.getRevokedBy(), row.getRevokedAt() == null ? null : RowTimes.instant(row.getRevokedAt()),
                row.getRevokeReason(), cost == null ? null : cost.minor(), cost == null ? null : cost.currency(),
                tableNos, null, null, null, row.getRevokeApproverNo(), null);
    }

    private Map<String, String> names(Collection<FnbLineGift> rows) {
        if (rows.isEmpty()) return Map.of();
        var first = rows.iterator().next();
        return names(first.getEntityNo(), first.getStoreNo(), sql(() -> costs.goods(first.getEntityNo(),
                rows.stream().map(FnbLineGift::getFoodLineNo).distinct().toList())));
    }

    /** 各道菜的商品标题；查不到的不带 */
    private Map<String, String> names(String entity, String store, Map<String, String> goodsByLine) {
        var port = goods.get();
        var wanted = goodsByLine.values().stream().filter(Objects::nonNull).distinct().toList();
        if (port == null || wanted.isEmpty()) return Map.of();
        var titles = new HashMap<String, String>();
        for (var item : port.getGoodsBatch(entity, store, wanted)) titles.put(item.goodsNo(), item.title());
        var result = new HashMap<String, String>();
        goodsByLine.forEach((line, no) -> result.put(line, titles.get(no)));
        return result;
    }

    private static LambdaQueryWrapper<FnbLineGift> scoped(String entity, String store) {
        return Wrappers.<FnbLineGift>lambdaQuery().eq(FnbLineGift::getEntityNo, entity)
                .eq(FnbLineGift::getStoreNo, store);
    }

    private static void reason(String value) {
        if (value == null || value.isBlank() || value.length() > CheckOperationRules.GIFT_REASON)
            throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static BigDecimal plain(BigDecimal value) {
        return new BigDecimal(value.stripTrailingZeros().toPlainString());
    }

    private static <T> T sql(Supplier<T> body) {
        return DataScopeContext.executeWithoutScope(body);
    }
}

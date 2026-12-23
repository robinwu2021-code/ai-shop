package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.CashStepPolicy;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.BusinessReturnContracts.PortionReturn;
import ai.neargo.shop.food.entity.FnbLineGift;
import ai.neargo.shop.food.entity.FnbOrderLinePortion;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.mapper.FoodMappers.LineGiftMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLinePortionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout.Dishes;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 一道菜分成的几「份」（TDD-餐饮赠菜合并与按份拆 §3.1）：各自归一桌、各自能赠送。一道菜要么没有份，要么被几份正好铺满。
 * 份的读取、建立、拆开与金额取整都在这里；没分过份的菜不经过它，算出来和从前一样。
 *
 * <p>份与赠送在行业库，退了哪一份在交易库的退菜单快照里（{@code portions}）：没有这一栏的退菜是分份之前的，
 * 建份时已经扣掉了。
 */
public final class LinePortions {
    private final OrderLinePortionMapper portions;
    private final LineGiftMapper gifts;
    private final ReturnMapper returns;
    private final ObjectMapper json;

    public LinePortions(OrderLinePortionMapper portions, LineGiftMapper gifts, ReturnMapper returns,
            ObjectMapper json) {
        this.portions = portions;
        this.gifts = gifts;
        this.returns = returns;
        this.json = json;
    }

    /**
     * 在用的一份。
     *
     * @param amountMinor 建份时的应收
     * @param returned    之后已核准退掉的件数
     * @param refunded    {@code returned} 里付款后才退的：钱从结帐的门店订单退，批次原单里还含着
     * @param pending     还没定案的退菜占住的件数
     * @param giftNo      赠送中的赠菜编号；没赠为空
     */
    public record Portion(long id, String portionNo, String batchNo, String foodLineNo, String checkNo, BigDecimal qty,
            long amountMinor, String currency, BigDecimal returned, BigDecimal refunded, BigDecimal pending,
            String giftNo) {
        public boolean gifted() {
            return giftNo != null;
        }

        public BigDecimal kept() {
            return qty.subtract(returned);
        }

        /** 还能退、能拆的件数 */
        public BigDecimal free() {
            return kept().subtract(pending);
        }

        /** 退掉的扣掉以后还值多少 */
        public long keptMinor() {
            return worth(kept());
        }

        /** 批次原单里还含着的件数：付款后退的没有从原单减掉 */
        public BigDecimal ordered() {
            return kept().add(refunded);
        }

        public long orderedMinor() {
            return worth(ordered());
        }

        private long worth(BigDecimal count) {
            return BigDecimal.valueOf(amountMinor).multiply(count).divide(qty, 0, RoundingMode.HALF_UP)
                    .longValueExact();
        }
    }

    /** 几批的份；没分过份的批次、菜都是空的 */
    public record Loaded(List<Portion> all) {
        static final Loaded NONE = new Loaded(List.of());

        public Loaded {
            all = List.copyOf(all);
        }

        public List<Portion> batch(String batchNo) {
            return all.stream().filter(p -> p.batchNo().equals(batchNo)).toList();
        }

        public List<Portion> dish(String foodLineNo) {
            return all.stream().filter(p -> p.foodLineNo().equals(foodLineNo)).toList();
        }
    }

    /** @param refund 付款后的退菜才有 */
    private record Snapshot(List<PortionReturn> portions, Map<String, Object> refund) { }

    /** 这张退菜单退的是哪几份；分份之前的退菜回空列表 */
    public List<PortionReturn> returned(FnbReturn row) {
        return snapshot(row).portions();
    }

    private Snapshot snapshot(FnbReturn row) {
        if (row.getRequestSnapshot() == null) return new Snapshot(List.of(), null);
        var found = json.readValue(row.getRequestSnapshot(), Snapshot.class);
        return found.portions() == null ? new Snapshot(List.of(), found.refund()) : found;
    }

    public Loaded load(String entity, Collection<String> batchNos) {
        if (batchNos.isEmpty()) return Loaded.NONE;
        return DataScopeContext.executeWithoutScope(() -> read(entity, batchNos));
    }

    private Loaded read(String entity, Collection<String> batchNos) {
        var rows = portions.selectList(Wrappers.<FnbOrderLinePortion>lambdaQuery()
                .eq(FnbOrderLinePortion::getEntityNo, entity)
                .in(FnbOrderLinePortion::getBatchNo, batchNos)
                .eq(FnbOrderLinePortion::getStatus, FnbOrderLinePortion.ACTIVE)
                .orderByAsc(FnbOrderLinePortion::getId));
        if (rows.isEmpty()) return Loaded.NONE;
        var given = gifts.selectList(Wrappers.<FnbLineGift>lambdaQuery()
                .eq(FnbLineGift::getEntityNo, entity)
                .in(FnbLineGift::getActivePortionNo, rows.stream().map(FnbOrderLinePortion::getPortionNo).toList()))
                .stream().collect(Collectors.toMap(FnbLineGift::getActivePortionNo, FnbLineGift::getGiftNo));
        var done = new HashMap<String, BigDecimal>();
        var refunded = new HashMap<String, BigDecimal>();
        var pending = new HashMap<String, BigDecimal>();
        for (var head : returns.selectList(Wrappers.<FnbReturn>lambdaQuery()
                .eq(FnbReturn::getTenantNo, "MAIN")
                .eq(FnbReturn::getEntityNo, entity)
                .in(FnbReturn::getBatchNo, rows.stream().map(FnbOrderLinePortion::getBatchNo).distinct().toList())
                .notIn(FnbReturn::getStatus, "CANCELLED", "REJECTED"))) {
            boolean approved = "APPROVED".equals(head.getStatus());
            var snapshot = snapshot(head);
            for (var one : snapshot.portions()) {
                (approved ? done : pending).merge(one.portionNo(), one.qty(), BigDecimal::add);
                if (approved && snapshot.refund() != null) refunded.merge(one.portionNo(), one.qty(), BigDecimal::add);
            }
        }
        return new Loaded(rows.stream().map(p -> new Portion(p.getId(), p.getPortionNo(), p.getBatchNo(),
                p.getFoodLineNo(), p.getCheckNo(), p.getQty(), p.getLineAmount(), p.getCurrency(),
                done.getOrDefault(p.getPortionNo(), BigDecimal.ZERO),
                refunded.getOrDefault(p.getPortionNo(), BigDecimal.ZERO),
                pending.getOrDefault(p.getPortionNo(), BigDecimal.ZERO), given.get(p.getPortionNo()))).toList());
    }

    /**
     * 从 {@code source} 分出 {@code wanted} 份，给 {@code checkNo}；拿整份时原样用它（只改归属）。分出去的金额向下取到
     * 收得到的步长，零头留在原来那份。要在行业库事务里、锁着帐单调用，份数由调用方核过。
     */
    public Portion take(String entity, String store, Portion source, BigDecimal wanted, String checkNo, long step,
            String operationNo, String actor) {
        if (source.pending().signum() != 0) throw BizException.of(ErrorCode.FOOD_RETURN_PENDING);
        if (wanted.signum() <= 0 || wanted.compareTo(source.kept()) > 0)
            throw BizException.of(ErrorCode.FOOD_PORTION_QTY_INVALID);
        if (wanted.compareTo(source.kept()) == 0) {
            if (!checkNo.equals(source.checkNo())) move(entity, List.of(source), checkNo, actor);
            return new Portion(source.id(), source.portionNo(), source.batchNo(), source.foodLineNo(), checkNo,
                    source.qty(), source.amountMinor(), source.currency(), source.returned(), source.refunded(),
                    source.pending(),
                    source.giftNo());
        }
        if (portions.update(null, Wrappers.<FnbOrderLinePortion>lambdaUpdate()
                .eq(FnbOrderLinePortion::getId, source.id())
                .eq(FnbOrderLinePortion::getStatus, FnbOrderLinePortion.ACTIVE)
                .set(FnbOrderLinePortion::getStatus, FnbOrderLinePortion.REPLACED)
                .set(FnbOrderLinePortion::getUpdatedBy, actor)
                .setSql("version=version+1")) != 1) throw BizException.of(ErrorCode.CONFLICT);
        long all = source.keptMinor();
        long given = CashStepPolicy.floor(BigDecimal.valueOf(all).multiply(wanted)
                .divide(source.kept(), 0, RoundingMode.DOWN).longValueExact(), step);
        create(entity, store, source.batchNo(), source.foodLineNo(), source.checkNo(), source.kept().subtract(wanted),
                all - given, source.currency(), source.portionNo(), operationNo, actor);
        return create(entity, store, source.batchNo(), source.foodLineNo(), checkNo, wanted, given, source.currency(),
                source.portionNo(), operationNo, actor);
    }

    /**
     * 从一张帐单上拿几份。
     *
     * @param from 从哪张帐单拿
     * @param to   拿出来的归哪张；赠菜还归原来那张
     * @param step 收得到的最小一笔
     */
    public record Cut(String entity, String store, String actor, String from, String to, long step,
            String operationNo) { }

    /**
     * 从这道菜在 {@code cut.from} 上没赠的份里拿出 {@code wanted} 份（空为全部）：没分过份的先建份，金额的零头留在原来那桌。
     * 要在行业库事务里、锁着帐单调用。
     *
     * @param dish 这道菜整道还剩多少，没分过份时照它建份
     */
    public List<Portion> cut(Cut cut, Dishes dish, String portionNo, BigDecimal wanted) {
        String line = dish.line().getFoodLineNo(), batch = dish.batch().getBatchNo();
        var rows = load(cut.entity(), List.of(batch)).dish(line);
        if (rows.isEmpty()) {
            if (portionNo != null) throw BizException.of(ErrorCode.CONFLICT);
            var asked = asked(wanted, dish.qty(), dish.line().getUnit());
            rows = List.of(create(cut.entity(), cut.store(), batch, line, cut.from(), dish.qty(), dish.amountMinor(),
                    dish.currency(), null, cut.operationNo(), cut.actor()));
            return List.of(take(cut.entity(), cut.store(), rows.getFirst(), asked, cut.to(), cut.step(),
                    cut.operationNo(), cut.actor()));
        }
        var mine = rows.stream().filter(p -> p.checkNo().equals(cut.from()) && p.kept().signum() > 0
                && (portionNo == null || portionNo.equals(p.portionNo()))).toList();
        if (mine.isEmpty()) throw BizException.of(ErrorCode.CONFLICT);
        var open = mine.stream().filter(p -> !p.gifted()).sorted(Comparator.comparing(Portion::id)).toList();
        if (open.isEmpty()) throw BizException.of(ErrorCode.FOOD_LINE_GIFTED);
        var left = asked(wanted, open.stream().map(Portion::kept).reduce(BigDecimal.ZERO, BigDecimal::add),
                dish.line().getUnit());
        var result = new ArrayList<Portion>();
        for (var row : open) {
            if (left.signum() <= 0) break;
            var taken = left.min(row.kept());
            result.add(take(cut.entity(), cut.store(), row, taken, cut.to(), cut.step(), cut.operationNo(),
                    cut.actor()));
            left = left.subtract(taken);
        }
        return result;
    }

    private static BigDecimal asked(BigDecimal wanted, BigDecimal kept, String unit) {
        if (wanted == null) return kept;
        if (wanted.compareTo(kept) > 0 || !CheckOperationRules.divisible(unit, kept, wanted))
            throw BizException.of(ErrorCode.FOOD_PORTION_QTY_INVALID);
        return wanted;
    }

    /** 建一份：第一次给一道菜分份时，整道剩下的先建成一份，再从它分 */
    public Portion create(String entity, String store, String batchNo, String foodLineNo, String checkNo, BigDecimal qty,
            long amount, String currency, String from, String operationNo, String actor) {
        var row = new FnbOrderLinePortion();
        row.setTenantNo("MAIN");
        row.setVersion(0L);
        row.setDeleted(0);
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        row.setEntityNo(entity);
        row.setStoreNo(store);
        row.setPortionNo(BizKey.next("FLPN"));
        row.setBatchNo(batchNo);
        row.setFoodLineNo(foodLineNo);
        row.setCheckNo(checkNo);
        row.setQty(qty);
        row.setLineAmount(amount);
        row.setCurrency(currency);
        row.setStatus(FnbOrderLinePortion.ACTIVE);
        row.setFromPortionNo(from);
        row.setOperationNo(operationNo);
        if (portions.insert(row) != 1) throw BizException.of(ErrorCode.CONFLICT);
        return new Portion(row.getId(), row.getPortionNo(), batchNo, foodLineNo, checkNo, qty, amount, currency,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, null);
    }

    /** 这几份改归 {@code checkNo}；赠送跟着走 */
    public void move(String entity, Collection<Portion> moved, String checkNo, String actor) {
        if (moved.isEmpty()) return;
        if (portions.update(null, Wrappers.<FnbOrderLinePortion>lambdaUpdate()
                .eq(FnbOrderLinePortion::getEntityNo, entity)
                .in(FnbOrderLinePortion::getId, moved.stream().map(Portion::id).toList())
                .eq(FnbOrderLinePortion::getStatus, FnbOrderLinePortion.ACTIVE)
                .set(FnbOrderLinePortion::getCheckNo, checkNo)
                .set(FnbOrderLinePortion::getUpdatedBy, actor)
                .setSql("version=version+1")) != moved.size()) throw BizException.of(ErrorCode.CONFLICT);
    }

    /** {@code from} 名下的份全部改归 {@code to}；赠送跟着走。没分过份的桌什么都不改 */
    public void moveAll(String entity, String store, String from, String to, String actor) {
        portions.update(null, Wrappers.<FnbOrderLinePortion>lambdaUpdate()
                .eq(FnbOrderLinePortion::getEntityNo, entity)
                .eq(FnbOrderLinePortion::getStoreNo, store)
                .eq(FnbOrderLinePortion::getCheckNo, from)
                .eq(FnbOrderLinePortion::getStatus, FnbOrderLinePortion.ACTIVE)
                .set(FnbOrderLinePortion::getCheckNo, to)
                .set(FnbOrderLinePortion::getUpdatedBy, actor)
                .setSql("version=version+1"));
    }

    /** 这张预点单现在有哪几份 */
    public List<String> heldBy(String entity, String store, String checkNo) {
        return portions.selectList(Wrappers.<FnbOrderLinePortion>lambdaQuery()
                .select(FnbOrderLinePortion::getPortionNo)
                .eq(FnbOrderLinePortion::getEntityNo, entity)
                .eq(FnbOrderLinePortion::getStoreNo, store)
                .eq(FnbOrderLinePortion::getCheckNo, checkNo)
                .eq(FnbOrderLinePortion::getStatus, FnbOrderLinePortion.ACTIVE)).stream()
                .map(FnbOrderLinePortion::getPortionNo).toList();
    }
}

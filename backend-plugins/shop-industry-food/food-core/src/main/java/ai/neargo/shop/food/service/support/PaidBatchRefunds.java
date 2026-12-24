package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.BusinessReturnContracts.Frozen;
import ai.neargo.shop.food.dto.BusinessReturnContracts.Line;
import ai.neargo.shop.food.dto.BusinessReturnContracts.PortionReturn;
import ai.neargo.shop.food.dto.BusinessReturnContracts.RefundLine;
import ai.neargo.shop.food.dto.BusinessReturnContracts.RefundTarget;
import ai.neargo.shop.food.dto.BusinessReturnContracts.SourceItem;
import ai.neargo.shop.food.entity.FnbCoreLineAllocation;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.entity.FnbSettlementItem;
import ai.neargo.shop.food.mapper.FoodMappers.CoreLineAllocationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper.DishOwner;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.policy.BusinessReturnDocuments;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Item;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import tools.jackson.databind.ObjectMapper;

/**
 * 退菜退款退到哪张单的哪一行（TDD-餐饮付款后退菜退款）。
 *
 * <p>先付单：下单时每个组件在零售订单上各有一行，行分配表里记着行号。已结帐的桌：钱在结帐建的那张门店订单上，
 * 每道菜一行，结帐单的快照按同样的顺序记着是哪道菜。没收过钱的批次不归这里管。
 */
public final class PaidBatchRefunds {
    /** 这一笔钱已经退出去了；现金由店员交还，记账就算 */
    public static final Set<String> DONE = Set.of(IndustryOrderRefundPort.SUCCEEDED, "CASH_TO_RETURN");

    private final OrderLineMapper lines;
    private final CoreOrderBindingMapper bindings;
    private final CoreLineAllocationMapper allocations;
    private final SettlementMapper settlements;
    private final SettlementItemMapper settlementItems;
    private final ReturnMapper returns;
    private final Supplier<IndustryOrderRefundPort> refunds;
    private final ObjectMapper json;
    private LinePortions portions;

    public PaidBatchRefunds(OrderLineMapper lines, CoreOrderBindingMapper bindings,
            CoreLineAllocationMapper allocations, SettlementMapper settlements, SettlementItemMapper settlementItems,
            ReturnMapper returns, Supplier<IndustryOrderRefundPort> refunds, ObjectMapper json) {
        this.lines = lines;
        this.bindings = bindings;
        this.allocations = allocations;
        this.settlements = settlements;
        this.settlementItems = settlementItems;
        this.returns = returns;
        this.refunds = refunds;
        this.json = json;
    }

    /** 装上后，分过份的菜按份退：退哪一份、那一份在哪张结帐单上收的 */
    public PaidBatchRefunds withPortions(LinePortions portions) {
        this.portions = portions;
        return this;
    }

    /** 谁发起的退菜：顾客只能退留在自己桌的份；厨房缺货、整批没做的不分桌 */
    public enum ReturnFrom { CUSTOMER, STAFF, SYSTEM }

    /** 从这一份里退几件 */
    public record Chosen(LinePortions.Portion portion, BigDecimal qty) {
        public PortionReturn returned() {
            return new PortionReturn(portion.foodLineNo(), portion.portionNo(), qty);
        }
    }

    /**
     * 要退的菜里分过份的，各退哪几份；没分过的不在结果里。没指定时先挑还没结帐、没赠送的，再挑赠送的；都结过帐时只在
     * 一张结帐单里挑，几张都有就说不清该退谁的钱，要指定哪一份。只读本地的表。
     *
     * @param checkNo 店员从哪张预点单发起，只挑这桌的；没带又有几桌都还有份，拒绝，不替他挑
     */
    public List<Chosen> pick(FnbOrderBatch batch, List<Line> wanted, ReturnFrom from, String checkNo) {
        if (portions == null || !"POSTPAY".equals(batch.getPayMode())) return List.of();
        var split = portions.load(batch.getEntityNo(), List.of(batch.getBatchNo()));
        var homes = from != ReturnFrom.CUSTOMER || split.all().isEmpty() ? Map.<String, String>of()
                : sql(() -> lines.owners(batch.getEntityNo(), batch.getBatchNo())).stream().collect(Collectors.toMap(
                        DishOwner::foodLineNo, DishOwner::homeCheckNo, (x, y) -> x));
        var result = new ArrayList<Chosen>();
        for (var line : wanted) {
            var rows = split.dish(line.foodLineNo());
            if (rows.isEmpty()) {
                if (line.portionNo() != null) throw conflict();
                continue;
            }
            // 份只管整道菜的数量，单独退其中的加料说不清算在哪一份上
            if (line.componentNo() != null) throw BizException.of(ErrorCode.FOOD_LINE_SPLIT);
            if (line.portionNo() != null) {
                rows = rows.stream().filter(p -> p.portionNo().equals(line.portionNo())).toList();
                if (rows.isEmpty()) throw conflict();
            }
            if (from == ReturnFrom.CUSTOMER) rows = rows.stream()
                    .filter(p -> p.checkNo().equals(homes.get(p.foodLineNo()))).toList();
            if (checkNo != null) rows = rows.stream().filter(p -> p.checkNo().equals(checkNo)).toList();
            else if (from == ReturnFrom.STAFF && rows.stream().filter(p -> p.free().signum() > 0)
                    .map(LinePortions.Portion::checkNo).distinct().count() > 1)
                throw BizException.of(ErrorCode.FOOD_LINE_SPLIT);
            result.addAll(pick(batch, rows, line.qty()));
        }
        return result;
    }

    private List<Chosen> pick(FnbOrderBatch batch, List<LinePortions.Portion> rows, BigDecimal wanted) {
        var bills = new LinkedHashMap<String, List<LinePortions.Portion>>();
        for (var row : rows.stream().filter(p -> p.free().signum() > 0)
                .sorted(Comparator.comparing(LinePortions.Portion::gifted)
                        .thenComparing(p -> !p.checkNo().equals(batch.getCheckNo()))
                        .thenComparing(LinePortions.Portion::id)).toList()) {
            var bill = settlement(batch, row.checkNo());
            bills.computeIfAbsent(bill == null ? "" : bill.getSettlementNo(), any -> new ArrayList<>()).add(row);
        }
        if (bills.isEmpty()) throw BizException.of(ErrorCode.FOOD_PORTION_QTY_INVALID);
        var open = bills.get("");
        if (open == null && bills.size() > 1) throw BizException.of(ErrorCode.FOOD_LINE_SPLIT);
        var result = new ArrayList<Chosen>();
        var left = wanted;
        for (var row : open == null ? bills.values().iterator().next() : open) {
            if (left.signum() <= 0) break;
            var taken = left.min(row.free());
            result.add(new Chosen(row, new BigDecimal(taken.stripTrailingZeros().toPlainString())));
            left = left.subtract(taken);
        }
        if (left.signum() > 0) throw BizException.of(open != null && bills.size() > 1 ? ErrorCode.FOOD_LINE_SPLIT
                : ErrorCode.FOOD_PORTION_QTY_INVALID);
        return result;
    }

    /** 一批已收款的菜：{@code lines} 里 {@code componentRef} 为空表示这一行收的是整道菜（已结帐的桌） */
    public record Paid(String storeOrderNo, String stockOrderNo, List<PaidLine> lines) { }

    /** @param portionNo 这一行收的是哪一份；没分过份的为空 */
    public record PaidLine(String foodLineNo, String componentRef, long orderItemId, int quantity, String portionNo) { }

    /** 结帐单快照里用得到的部分 */
    private record Snapshot(List<SnapshotLine> lines, List<String> foodLineNos, List<String> portionNos,
            List<String> seenBatchNos) { }

    private record SnapshotLine(String sourceBatchNo, String skuNo) { }

    /**
     * 要退的这几道菜收钱的那张单。钱还没收、或正在收的回空：那时还能直接改应收。会调一次交易服务，不能在事务里。
     * 店员后付外带正在收款时拒绝：应收已经定下来，先取消这次结帐。
     * 一批菜可以拆到两桌各自结帐：按菜现在归哪桌找，几道菜不在同一张单上（或一道付了一道没付）就拒绝，要分开退。
     */
    public Paid find(FnbOrderBatch batch, Collection<String> foodLineNos, List<Chosen> chosen) {
        if ("PREPAY".equals(batch.getPayMode())) return prepaid(batch);
        if (PickupReceipts.matches(batch)) {
            var bill = takeaway(batch, "FROZEN", "COLLECTING", "SETTLED");
            if (bill != null && !"SETTLED".equals(bill.getStatus())) throw BizException.of(ErrorCode.CONFLICT);
            return bill == null ? null : settled(batch, bill);
        }
        if (!"POSTPAY".equals(batch.getPayMode()) || batch.getCheckNo() == null) return null;
        var bills = bills(batch, foodLineNos, chosen);
        if (bills.size() > 1) throw BizException.of(ErrorCode.FOOD_RETURN_DIFFERENT_BILLS);
        return bills.isEmpty() || bills.getFirst() == null ? null : settled(batch, bills.getFirst());
    }

    /** 这张门店订单收的是这批里的哪几行；不是收这批的钱就回空。会调一次交易服务，不能在事务里 */
    public Paid on(FnbOrderBatch batch, String storeOrderNo) {
        if ("PREPAY".equals(batch.getPayMode())) {
            var paid = prepaid(batch);
            return paid == null || !storeOrderNo.equals(paid.storeOrderNo()) ? null : paid;
        }
        var bill = sql(() -> settlements.selectOne(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, "MAIN")
                .eq(FnbSettlement::getEntityNo, batch.getEntityNo())
                .eq(FnbSettlement::getStoreNo, batch.getStoreNo())
                .eq(FnbSettlement::getCoreCashierRef, storeOrderNo)
                .orderByDesc(FnbSettlement::getId).last("LIMIT 1")));
        return bill == null ? null : settled(batch, bill);
    }

    /**
     * 没收到钱、已经作废的外带：没有收款单，按点菜时的零售订单停整批的菜，不退钱；
     * 停掉的份数放回这张单占着的库存（TDD-餐饮店员代下外带先付后付「作废后」）。
     */
    public Paid writtenOff(FnbOrderBatch batch) {
        var binding = binding(batch);
        if (binding == null) throw conflict();
        return new Paid(binding.getStoreOrderNo(), binding.getPaymentRootNo(), foodLines(batch).stream()
                .map(line -> new PaidLine(line.getFoodLineNo(), null, 0, 0, null)).toList());
    }

    /** 分过份的那一份还能退几件；没有这一份回零 */
    public BigDecimal free(FnbOrderBatch batch, String portionNo) {
        return portions == null ? BigDecimal.ZERO : portions.load(batch.getEntityNo(), List.of(batch.getBatchNo()))
                .all().stream().filter(p -> p.portionNo().equals(portionNo)).findFirst()
                .map(LinePortions.Portion::free).orElse(BigDecimal.ZERO);
    }

    /** 这几道菜（分过份的看选中的份）各自已付清的结帐单，去重；还没付的记一个空。 */
    private List<FnbSettlement> bills(FnbOrderBatch batch, Collection<String> foodLineNos, List<Chosen> chosen) {
        var checks = new LinkedHashSet<String>();
        chosen.forEach(c -> checks.add(c.portion().checkNo()));
        var split = chosen.stream().map(c -> c.portion().foodLineNo()).collect(Collectors.toSet());
        for (var owner : sql(() -> lines.owners(batch.getEntityNo(), batch.getBatchNo()))) {
            if (foodLineNos.contains(owner.foodLineNo()) && !split.contains(owner.foodLineNo()))
                checks.add(owner.checkNo());
        }
        var found = new LinkedHashMap<String, FnbSettlement>();
        for (String checkNo : checks) {
            var bill = settlement(batch, checkNo);
            found.put(bill == null ? "" : bill.getSettlementNo(), bill);
        }
        return new ArrayList<>(found.values());
    }

    private Paid prepaid(FnbOrderBatch batch) {
        var binding = binding(batch);
        if (binding == null) return null;
        var items = items(batch, binding.getStoreOrderNo());
        var paid = new ArrayList<PaidLine>();
        for (var allocation : sql(() -> allocations.selectList(Wrappers.<FnbCoreLineAllocation>lambdaQuery()
                .eq(FnbCoreLineAllocation::getTenantNo, "MAIN")
                .eq(FnbCoreLineAllocation::getEntityNo, batch.getEntityNo())
                .in(FnbCoreLineAllocation::getFoodLineNo, foodLines(batch).stream()
                        .map(FnbOrderLine::getFoodLineNo).toList())))) {
            paid.add(new PaidLine(allocation.getFoodLineNo(), allocation.getSourceComponentRef(),
                    allocation.getOrderItemId(), item(items, allocation.getOrderItemId()).quantity(), null));
        }
        return new Paid(binding.getStoreOrderNo(), binding.getPaymentRootNo(), paid);
    }

    private Paid settled(FnbOrderBatch batch, FnbSettlement settlement) {
        // 整桌全赠的结帐单没有门店订单，也就没有收过钱的行
        List<Item> items = settlement.getCoreCashierRef() == null ? List.of()
                : items(batch, settlement.getCoreCashierRef());
        var frozen = json.readValue(settlement.getRequestSnapshot(), Snapshot.class);
        if (items.size() != frozen.lines().size()) throw conflict();
        var paid = new ArrayList<PaidLine>();
        for (int i = 0; i < items.size(); i++) {
            var line = frozen.lines().get(i);
            var item = items.get(i);
            if (!Objects.equals(line.sourceBatchNo(), item.sourceBatchNo())
                    || line.skuNo() != null && !line.skuNo().equals(item.skuNo())) throw conflict();
            if (!batch.getBatchNo().equals(line.sourceBatchNo())) continue;
            String dish = frozen.foodLineNos() != null ? frozen.foodLineNos().get(i) : onlyDish(batch, line.skuNo());
            if (dish != null && !dish.isEmpty()) {
                String portion = frozen.portionNos() == null || frozen.portionNos().get(i).isEmpty() ? null
                        : frozen.portionNos().get(i);
                paid.add(new PaidLine(dish, null, item.orderItemId(), item.quantity(), portion));
            }
        }
        var binding = binding(batch);
        return new Paid(settlement.getCoreCashierRef(), binding == null ? null : binding.getPaymentRootNo(), paid);
    }

    /** 早先的结帐单没记菜号：这个品项在这批里只有一行才认得出来，两行以上不猜 */
    private String onlyDish(FnbOrderBatch batch, String skuNo) {
        var same = foodLines(batch).stream().filter(l -> Objects.equals(skuNo, l.getSkuNo())).toList();
        return same.size() == 1 ? same.getFirst().getFoodLineNo() : null;
    }

    /** 后付外带按批次结的那张 */
    private FnbSettlement takeaway(FnbOrderBatch batch, String... statuses) {
        return sql(() -> settlements.selectOne(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, "MAIN")
                .eq(FnbSettlement::getEntityNo, batch.getEntityNo())
                .eq(FnbSettlement::getStoreNo, batch.getStoreNo())
                .eq(FnbSettlement::getQuoteRef, DiningPostpayCheckout.BATCH_PREFIX + batch.getBatchNo())
                .in(FnbSettlement::getStatus, List.of(statuses))
                .orderByDesc(FnbSettlement::getId).last("LIMIT 1")));
    }

    /**
     * 这几道菜里有已经结完帐的：锁里复核用，只读本地的表。后付外带没有预点单挡着，正在收款的也算：
     * 应收已经定下来，要退先取消这次结帐
     */
    public boolean settledNow(FnbOrderBatch batch, Collection<String> foodLineNos, List<Chosen> chosen) {
        if (PickupReceipts.matches(batch)) return takeaway(batch, "FROZEN", "COLLECTING", "SETTLED") != null;
        return batch.getCheckNo() != null && bills(batch, foodLineNos, chosen).stream()
                .anyMatch(Objects::nonNull);
    }

    /** 问交易这几行能退多少，不占额度；退不动（剩余不足、订单状态不对）直接报出来。不能在事务里 */
    public RefundTarget priced(FnbOrderBatch batch, String actor, RefundTarget target) {
        if (nothing(target)) return target;
        var view = refunds.get().preview(new IndustryOrderRefundPort.Command(batch.getEntityNo(), batch.getStoreNo(),
                actor, target.storeOrderNo(), target.lines().stream().map(l ->
                        new IndustryOrderRefundPort.Line(l.orderItemId(), l.quantity())).toList(), null, null, null));
        if (IndustryOrderRefundPort.REFUSED.equals(view.status())) throw refused();
        return new RefundTarget(target.storeOrderNo(), target.stockOrderNo(), target.lines(), view.amountMinor(),
                view.currency());
    }

    /** 这次退款现在的结果；全退成的不会再变，不用问。不能在事务里 */
    public IndustryOrderRefundPort.View latest(String entity, String store, IndustryOrderRefundPort.View known) {
        return IndustryOrderRefundPort.SUCCEEDED.equals(known.status()) ? known
                : refunds.get().get(entity, store, known.storeOrderNo(), known.refundNo());
    }

    /** 退的都是赠菜：当初没收钱，也就没有钱要退，不惊动零售 */
    static boolean nothing(RefundTarget target) {
        return target.lines().isEmpty() && target.amountMinor() == 0 && target.currency() != null;
    }

    static BizException refused() {
        return BizException.of(ErrorCode.FOOD_RETURN_REFUND_EXCEEDS);
    }

    /**
     * 这几道菜对应订单上哪几行、各退几件。数量按「剩下的」比：退光就退掉这一行剩余的全部件数，
     * 只退一部分时要两边都是整数件、一件对一件，否则金额对不上，不接。分过份的菜按选中的份找行，赠掉的份没有行。
     */
    public RefundTarget target(FnbOrderBatch batch, Paid paid, List<SourceItem> sources, List<Chosen> chosen) {
        var earlier = earlier(batch);
        var out = new ArrayList<RefundLine>();
        for (var source : sources) {
            var parts = chosen.stream().filter(c -> c.portion().foodLineNo().equals(source.foodLineNo())).toList();
            for (var part : parts) {
                if (part.portion().gifted()) continue;
                var line = paid.lines().stream().filter(l -> part.portion().portionNo().equals(l.portionNo()))
                        .findFirst().orElseThrow(PaidBatchRefunds::indivisible);
                out.add(new RefundLine(line.orderItemId(),
                        units(part.qty(), part.portion().free(), line.quantity() - refunded(earlier, line))));
            }
            if (!parts.isEmpty()) continue;
            var dish = paid.lines().stream().filter(l -> source.foodLineNo().equals(l.foodLineNo())).toList();
            if (dish.isEmpty()) throw indivisible();
            boolean wholeDish = dish.getFirst().componentRef() == null;
            // 按组件退的来源项，数量就是这个组件的；按整道菜退的，各组件按比例跟着退
            if (wholeDish && componentOnly(source)) throw BizException.of(ErrorCode.FOOD_RETURN_COMPONENT_SETTLED);
            for (var line : dish) {
                BigDecimal original = source.originalQty(), wanted = source.qty();
                if (!wholeDish) {
                    var part = source.components().stream()
                            .filter(c -> line.componentRef().equals(c.sourceComponentRef())).findFirst().orElse(null);
                    if (part == null) continue;
                    original = part.originalQty();
                    wanted = scaled(source, original);
                }
                BigDecimal left = original;
                for (var before : earlier) left = left.subtract(returned(before, source.foodLineNo(), line.componentRef()));
                out.add(new RefundLine(line.orderItemId(), units(wanted, left, line.quantity() - refunded(earlier, line))));
            }
        }
        boolean given = out.isEmpty() && !chosen.isEmpty();
        return new RefundTarget(paid.storeOrderNo(), paid.stockOrderNo(), out, 0,
                given ? chosen.getFirst().portion().currency() : null);
    }

    /** 这一行之前已经退过几件 */
    private static int refunded(List<Frozen> earlier, PaidLine line) {
        return earlier.stream().filter(f -> f.refund() != null).flatMap(f -> f.refund().lines().stream())
                .filter(l -> l.orderItemId() == line.orderItemId()).mapToInt(RefundLine::quantity).sum();
    }

    private static int units(BigDecimal wanted, BigDecimal left, int units) {
        if (wanted.compareTo(left) > 0) throw conflict();
        if (units > 0 && wanted.compareTo(left) == 0) return units;
        if (wanted.stripTrailingZeros().scale() <= 0 && left.compareTo(BigDecimal.valueOf(units)) == 0
                && wanted.compareTo(left) < 0) return wanted.intValueExact();
        throw indivisible();
    }

    private static boolean componentOnly(SourceItem source) {
        return source.components().size() == 1 && source.components().getFirst().componentNo() != null
                && !"MAIN".equals(source.components().getFirst().kind());
    }

    /** 整道菜退 {@code source.qty()} 时，原始数量 {@code original} 的组件跟着退多少 */
    public static BigDecimal scaled(SourceItem source, BigDecimal original) {
        return source.qty().multiply(original).divide(source.originalQty(), 6, RoundingMode.HALF_UP)
                .stripTrailingZeros();
    }

    private static BigDecimal returned(Frozen before, String foodLineNo, String componentRef) {
        var total = BigDecimal.ZERO;
        for (var item : before.items()) {
            if (!foodLineNo.equals(item.foodLineNo())) continue;
            if (componentRef == null) {
                if (!componentOnly(item)) total = total.add(item.qty());
                continue;
            }
            for (var part : item.components()) {
                if (componentRef.equals(part.sourceComponentRef())) total = total.add(scaled(item, part.originalQty()));
            }
        }
        return total;
    }

    /** 这批还算数的退菜（没撤回、没驳回） */
    public List<Frozen> earlier(FnbOrderBatch batch) {
        return sql(() -> returns.selectList(Wrappers.<FnbReturn>lambdaQuery()
                .eq(FnbReturn::getTenantNo, "MAIN")
                .eq(FnbReturn::getEntityNo, batch.getEntityNo())
                .eq(FnbReturn::getBatchNo, batch.getBatchNo())
                .eq(FnbReturn::getFinancialStatus, FnbReturn.NOT_REQUESTED)
                .notIn(FnbReturn::getStatus, "CANCELLED", "REJECTED"))).stream()
                .map(row -> BusinessReturnDocuments.read(row, json)).toList();
    }

    private FnbSettlement settlement(FnbOrderBatch batch, String checkNo) {
        var scopes = sql(() -> settlementItems.selectList(Wrappers.<FnbSettlementItem>lambdaQuery()
                .eq(FnbSettlementItem::getTenantNo, "MAIN")
                .eq(FnbSettlementItem::getEntityNo, batch.getEntityNo())
                .eq(FnbSettlementItem::getCheckNo, checkNo)
                .eq(FnbSettlementItem::getScopeKey, "CHECK:" + checkNo + ":" + batch.getBatchNo())));
        if (scopes.isEmpty()) return given(batch, checkNo);
        return sql(() -> settlements.selectOne(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, "MAIN")
                .eq(FnbSettlement::getEntityNo, batch.getEntityNo())
                .eq(FnbSettlement::getStoreNo, batch.getStoreNo())
                .in(FnbSettlement::getSettlementNo, scopes.stream().map(FnbSettlementItem::getSettlementNo).toList())
                .eq(FnbSettlement::getStatus, "SETTLED")));
    }

    /** 这批在那桌的都赠掉了：结帐单里没有这批的明细，要看快照当时算进了哪几批 */
    private FnbSettlement given(FnbOrderBatch batch, String checkNo) {
        if (portions == null || portions.load(batch.getEntityNo(), List.of(batch.getBatchNo())).all().stream()
                .noneMatch(p -> p.gifted() && p.checkNo().equals(checkNo))) return null;
        return sql(() -> settlements.selectList(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, "MAIN")
                .eq(FnbSettlement::getEntityNo, batch.getEntityNo())
                .eq(FnbSettlement::getStoreNo, batch.getStoreNo())
                .eq(FnbSettlement::getQuoteRef, "CHECK:" + checkNo)
                .eq(FnbSettlement::getStatus, "SETTLED")
                .isNotNull(FnbSettlement::getRequestSnapshot)
                .orderByAsc(FnbSettlement::getId))).stream().filter(row -> {
                    var seen = json.readValue(row.getRequestSnapshot(), Snapshot.class).seenBatchNos();
                    return seen != null && seen.contains(batch.getBatchNo());
                }).findFirst().orElse(null);
    }

    private FnbCoreOrderBinding binding(FnbOrderBatch batch) {
        return sql(() -> bindings.selectOne(Wrappers.<FnbCoreOrderBinding>lambdaQuery()
                .eq(FnbCoreOrderBinding::getTenantNo, "MAIN")
                .eq(FnbCoreOrderBinding::getEntityNo, batch.getEntityNo())
                .eq(FnbCoreOrderBinding::getBatchNo, batch.getBatchNo())
                .eq(FnbCoreOrderBinding::getStatus, "BOUND")));
    }

    private List<FnbOrderLine> foodLines(FnbOrderBatch batch) {
        return sql(() -> lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                .eq(FnbOrderLine::getTenantNo, "MAIN")
                .eq(FnbOrderLine::getEntityNo, batch.getEntityNo())
                .eq(FnbOrderLine::getBatchNo, batch.getBatchNo())));
    }

    private List<Item> items(FnbOrderBatch batch, String storeOrderNo) {
        return refunds.get().items(batch.getEntityNo(), batch.getStoreNo(), storeOrderNo);
    }

    private static Item item(List<Item> items, long orderItemId) {
        return items.stream().filter(i -> i.orderItemId() == orderItemId).findFirst()
                .orElseThrow(PaidBatchRefunds::conflict);
    }

    private static <T> T sql(Supplier<T> body) {
        return DataScopeContext.executeWithoutScope(body);
    }

    private static BizException indivisible() {
        return BizException.of(ErrorCode.FOOD_RETURN_QTY_NOT_REFUNDABLE);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}

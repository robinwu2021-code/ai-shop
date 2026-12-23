package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.service.DiningOrderAuthorityService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Target;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

/**
 * 不建零售单的后付堂食批次，库存由餐饮自己占、出、放（TDD-餐饮后付不建零售单-C方案 §3.1、§3.2）。
 *
 * <p>其余批次由零售占库存，{@code stock_status} 为空，这里的方法对它们什么都不做。
 * 出库、放回发给库存的都是累计数，操作号由累计数算出：重做、乱序都不会多扣多放。
 */
public final class BatchStock {
    private static final Logger log = LoggerFactory.getLogger(BatchStock.class);
    private static final String HOLDING = "HOLDING", HELD = "HELD", ACCEPTED = "ACCEPTED",
            WITHDRAWING = "WITHDRAWING", WITHDRAWN = "WITHDRAWN";
    /** 库存服务里后付占用的走法：受理后不到期、没付款也能出库 */
    private static final int LIFECYCLE = 3;
    /** 占到之后马上转成不到期，这段时间只防中途断掉 */
    private static final Duration HOLD = Duration.ofMinutes(15);
    static final Duration RETRY = Duration.ofMinutes(2);

    private final OrderBatchMapper batches;
    private final OrderLineMapper lines;
    private final ReturnMapper returns;
    private final KitchenStops stops;
    private final Supplier<KitchenTaskService> kitchen;
    private final Supplier<DiningOrderAuthorityService> plans;
    private final Supplier<InventoryDemandPlanPort> inventory;
    private final ObjectMapper json;
    private final Clock clock;

    public BatchStock(OrderBatchMapper batches, OrderLineMapper lines, ReturnMapper returns, KitchenStops stops,
            Supplier<KitchenTaskService> kitchen, Supplier<DiningOrderAuthorityService> plans,
            Supplier<InventoryDemandPlanPort> inventory, ObjectMapper json, Clock clock) {
        this.batches = batches;
        this.lines = lines;
        this.returns = returns;
        this.stops = stops;
        this.kitchen = kitchen;
        this.plans = plans;
        this.inventory = inventory;
        this.json = json;
        this.clock = clock;
    }

    /**
     * 批次受理之前占住库存，并转成不会到期。先把用料清单写进批次再去占，中途断掉也知道该放回什么。
     * 占不到、结果不明都抛出，由调用方作废批次。同一个批次重做不会多占。
     *
     * @param frozen 把用料清单并进批次的冻结内容
     */
    public void hold(FnbOrderBatch batch, IndustryOrderPort.Command command, Function<Plan, String> frozen) {
        var row = row(batch.getEntityNo(), batch.getStoreNo(), batch.getBatchNo());
        if (ACCEPTED.equals(row.getStockStatus())) return;
        if (row.getStockStatus() == null) {
            var plan = plans.get().demandPlan(command, batch.getBatchNo(), batch.getBatchNo());
            if (plan == null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
            move(row, null, HOLDING, set -> set.eq(FnbOrderBatch::getStatus, "PREPARED")
                    .set(FnbOrderBatch::getFrozenRequest, frozen.apply(plan)));
            row = row(batch.getEntityNo(), batch.getStoreNo(), batch.getBatchNo());
        }
        var plan = plan(row);
        var port = port();
        if (HOLDING.equals(row.getStockStatus())) {
            var held = port.reserve(plan, HOLD.toSeconds(), LIFECYCLE);
            // 上次已经转成不到期、只是没来得及记下来的，也算占到
            if (!same(plan, held) || !List.of("HELD", "ACCEPTED_UNPAID").contains(held.status())) throw conflict();
            move(row, HOLDING, HELD, set -> { });
        } else if (!HELD.equals(row.getStockStatus())) {
            throw conflict();
        }
        var accepted = port.acceptUnpaid(plan.scope());
        if (!same(plan, accepted) || !"ACCEPTED_UNPAID".equals(accepted.status())) throw conflict();
        move(row, HELD, ACCEPTED, set -> { });
    }

    /** 批次作废，占着的要放回。和作废写在同一个事务里；提交后再 {@link #sync}。 */
    public void withdrawing(FnbOrderBatch batch) {
        sql(() -> batches.update(null, scoped(batch)
                .in(FnbOrderBatch::getStockStatus, HOLDING, HELD, ACCEPTED)
                .set(FnbOrderBatch::getStockStatus, WITHDRAWING)
                .set(FnbOrderBatch::getStockNextAt, later())));
    }

    /**
     * 上菜或退菜之后库存要变：次数加 1，并排上补做。上菜和批次同库，写在上菜自己的事务里；
     * 退菜在交易库，核准提交前、后各记一次。
     */
    public void changed(FnbOrderBatch batch) {
        sql(() -> batches.update(null, scoped(batch)
                .eq(FnbOrderBatch::getStockStatus, ACCEPTED)
                .setSql("stock_change_no=stock_change_no+1")
                .set(FnbOrderBatch::getStockNextAt, later())));
    }

    /** 把库存做到和批次现状一致；做不成记一笔、返回 false，由补做接着做，不挡上菜和退菜。不能在事务里调。 */
    public boolean sync(FnbOrderBatch batch) {
        try {
            var row = row(batch.getEntityNo(), batch.getStoreNo(), batch.getBatchNo());
            if (WITHDRAWING.equals(row.getStockStatus())) withdraw(row);
            else if (ACCEPTED.equals(row.getStockStatus())) settle(row);
            return true;
        } catch (RuntimeException later) {
            log.warn("[food] 批次 {} 的库存没有跟上，等补做", batch.getBatchNo(), later);
            return false;
        }
    }

    public record Report(int completed, int pending) { }

    /** 补做到期的；先把下次时间往后推再做，多个实例不会同时做同一批 */
    public Report recover(int limit) {
        var now = now();
        int completed = 0, pending = 0;
        for (var row : sql(() -> batches.selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                .le(FnbOrderBatch::getStockNextAt, now)
                .orderByAsc(FnbOrderBatch::getStockNextAt, FnbOrderBatch::getId)
                .last("LIMIT " + limit)))) {
            boolean claimed = sql(() -> batches.update(null, scoped(row)
                    .eq(FnbOrderBatch::getStockNextAt, row.getStockNextAt())
                    .set(FnbOrderBatch::getStockNextAt, later()))) == 1;
            if (!claimed) continue;
            if (sync(row)) completed++;
            else pending++;
        }
        return new Report(completed, pending);
    }

    private void withdraw(FnbOrderBatch row) {
        var plan = plan(row);
        var port = port();
        if ("ACCEPTED_UNPAID".equals(port.query(plan.scope()).status())) {
            // 已转成不到期的，库存服务不收撤回，要逐项放回
            var all = plan.branches().stream().flatMap(b -> b.leaves().stream())
                    .map(leaf -> new Target(leaf.leafRef(), leaf.quantity())).toList();
            port.releaseTo(plan.scope(), operation(plan, "WITHDRAW", all), plan.planHash(), all);
        } else {
            // 占用的请求还没到也先撤：它晚到时不会再占
            port.withdraw(plan, operation(plan, "WITHDRAW", List.of()), LIFECYCLE);
        }
        move(row, WITHDRAWING, WITHDRAWN, set -> set.set(FnbOrderBatch::getStockNextAt, null));
    }

    private void settle(FnbOrderBatch row) {
        // 先看有没有核准到一半的退菜，再读累计数：反过来会漏掉中间提交的那一张
        boolean approving = sql(() -> returns.selectCount(Wrappers.<FnbReturn>lambdaQuery()
                .eq(FnbReturn::getEntityNo, row.getEntityNo())
                .eq(FnbReturn::getStoreNo, row.getStoreNo())
                .eq(FnbReturn::getBatchNo, row.getBatchNo())
                .in(FnbReturn::getStatus, FnbReturn.APPROVAL_PENDING, FnbReturn.APPROVAL_UNKNOWN))) > 0;
        var plan = plan(row);
        var stopped = stops.cumulative(row.getEntityNo(), row.getStoreNo(), row.getBatchNo(), this::approved);
        var served = served(row);
        var releases = new ArrayList<Target>();
        var issues = new ArrayList<Target>();
        for (var branch : plan.branches()) {
            var stop = stopped.getOrDefault(branch.sourceComponentRef(), BigDecimal.ZERO);
            var share = served.getOrDefault(branch.sourceComponentRef(), Share.NONE);
            for (var leaf : branch.leaves()) {
                var release = part(leaf.quantity(), stop, branch.quantity());
                if (release.signum() > 0) releases.add(new Target(leaf.leafRef(), release));
                // 配方原料在开工时已经扣了，上菜只出成品
                if (!"FINISHED_SKU".equals(InventoryDemandPlanFacts.sourceKind(branch, leaf))) continue;
                // 套餐里先退掉一样再整份上菜：退掉的那样不出库
                var issue = part(leaf.quantity(), share.qty(), share.of()).min(leaf.quantity().subtract(release));
                if (issue.signum() > 0) issues.add(new Target(leaf.leafRef(), issue.stripTrailingZeros()));
            }
        }
        var port = port();
        if (!releases.isEmpty())
            port.releaseTo(plan.scope(), operation(plan, "RELEASE", releases), plan.planHash(), releases);
        if (!issues.isEmpty())
            port.issueTo(plan.scope(), operation(plan, "HANDOVER", issues), plan.planHash(), "HANDOVER", issues);
        // 做的期间又有新的上菜、退菜：次数对不上，留给它自己那次或补做
        sql(() -> batches.update(null, scoped(row)
                .eq(FnbOrderBatch::getStockChangeNo, row.getStockChangeNo())
                .set(FnbOrderBatch::getStockNextAt, approving ? later() : null)));
    }

    /** 付过钱的退菜，厨房停做之后、退款之前就放回；没付钱的核准了才放 */
    private boolean approved(FnbReturn row) {
        return "APPROVED".equals(row.getStatus())
                || json.readTree(row.getRequestSnapshot()).path("refund").isObject();
    }

    /** 一道菜已交接 {@code qty} 份，共 {@code of} 份 */
    private record Share(BigDecimal qty, BigDecimal of) {
        static final Share NONE = new Share(BigDecimal.ZERO, BigDecimal.ONE);
    }

    /** 每个组件所在的那道菜交接了多少 */
    private Map<String, Share> served(FnbOrderBatch row) {
        var served = new HashMap<String, BigDecimal>();
        for (var receipt : kitchen.get().custodyReceipts(row.getEntityNo(), row.getStoreNo(), row.getBatchNo())) {
            if (!"CUSTODY_HANDOVER".equals(receipt.action())) continue;
            for (var line : receipt.lines()) served.merge(line.foodLineNo(), line.qty(), BigDecimal::add);
        }
        if (served.isEmpty()) return Map.of();
        var bySource = new HashMap<String, Share>();
        for (var line : sql(() -> lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                .eq(FnbOrderLine::getEntityNo, row.getEntityNo())
                .eq(FnbOrderLine::getBatchNo, row.getBatchNo())))) {
            var qty = served.get(line.getFoodLineNo());
            if (qty != null) bySource.put(line.getSourceLineRef(), new Share(qty, line.getQty()));
        }
        var byComponent = new HashMap<String, Share>();
        for (var unit : json.readTree(row.getFrozenRequest()).path("facts").path("payload").path("units")) {
            var share = bySource.get(unit.path("sourceLineNo").asString());
            if (share != null) byComponent.put(unit.path("componentRef").asString(), share);
        }
        return byComponent;
    }

    /** 除不尽时少算一点：多算会超过占着的数量，整份做完时一定是整数 */
    private static BigDecimal part(BigDecimal whole, BigDecimal qty, BigDecimal of) {
        return whole.multiply(qty).divide(of, 6, RoundingMode.DOWN).stripTrailingZeros();
    }

    private static String operation(Plan plan, String kind, List<Target> targets) {
        return PricingSnapshotHash.of(List.of("FOOD_BATCH_STOCK_V1", kind, plan.planNo(),
                targets.stream().map(t -> List.of(t.leafRef(), t.cumulativeQty().stripTrailingZeros().toPlainString()))
                        .toList()));
    }

    private static boolean same(Plan plan, InventoryDemandPlanPort.Receipt receipt) {
        return receipt != null && plan.scope().equals(receipt.scope()) && plan.planHash().equals(receipt.planHash())
                && receipt.lifecycleVersion() == LIFECYCLE;
    }

    private Plan plan(FnbOrderBatch row) {
        return InventoryDemandPlanFacts.validate(json.treeToValue(
                json.readTree(row.getFrozenRequest()).path("inventoryPlan"), Plan.class));
    }

    private InventoryDemandPlanPort port() {
        var port = inventory.get();
        if (port == null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        return port;
    }

    /** 只从 {@code from} 走到 {@code to}；被别处改过就停下 */
    private void move(FnbOrderBatch row, String from, String to,
            java.util.function.Consumer<LambdaUpdateWrapper<FnbOrderBatch>> more) {
        var update = scoped(row).set(FnbOrderBatch::getStockStatus, to);
        if (from == null) update.isNull(FnbOrderBatch::getStockStatus);
        else update.eq(FnbOrderBatch::getStockStatus, from);
        more.accept(update);
        if (sql(() -> batches.update(null, update)) != 1) throw conflict();
    }

    private static LambdaUpdateWrapper<FnbOrderBatch> scoped(FnbOrderBatch batch) {
        return Wrappers.<FnbOrderBatch>lambdaUpdate()
                .eq(FnbOrderBatch::getEntityNo, batch.getEntityNo())
                .eq(FnbOrderBatch::getStoreNo, batch.getStoreNo())
                .eq(FnbOrderBatch::getBatchNo, batch.getBatchNo());
    }

    private FnbOrderBatch row(String entity, String store, String batchNo) {
        var row = sql(() -> batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .eq(FnbOrderBatch::getBatchNo, batchNo)));
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return row;
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }

    private LocalDateTime later() {
        return now().plus(RETRY);
    }

    private static <T> T sql(Supplier<T> body) {
        return DataScopeContext.executeWithoutScope(body);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}

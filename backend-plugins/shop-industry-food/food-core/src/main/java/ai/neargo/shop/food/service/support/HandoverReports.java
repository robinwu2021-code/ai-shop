package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.food.dto.KitchenContracts.CustodyReceiptVO;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.policy.CustodyFulfillmentPolicy;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.Fulfill;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.Reference;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import tools.jackson.databind.ObjectMapper;

/**
 * 上菜、交给骑手之后报给零售（TDD-餐饮上菜后回报零售的补报）。交接先记在餐饮，再报零售；报成了记一笔，没记的由恢复任务补报。
 * 报的是到这次交接为止每道菜的累计份数，前面漏掉的一起补上。
 */
public final class HandoverReports {
    private static final Logger LOG = LoggerFactory.getLogger(HandoverReports.class);
    /** 零售单到了这两种状态就不会再收 */
    private static final Set<String> CLOSED = Set.of("CANCELLED", "REFUNDED");
    static final String REPORTED = "HANDOVER_REPORTED";
    private static final String HANDOVER = "CUSTODY_HANDOVER";
    /** 刚交接的留给页面自己报 */
    private static final Duration GRACE = Duration.ofMinutes(1);
    /** 只补这段时间里受理的批次 */
    private static final Duration LOOK_BACK = Duration.ofDays(7);
    /** 过了这么久还没报成就要让人看到 */
    private static final Duration OVERDUE = Duration.ofMinutes(30);
    private static final Duration ROUND = Duration.ofMinutes(2);
    private static final int SCAN = 500;

    private final OrderBatchMapper batches;
    private final OrderLineMapper lines;
    private final ReturnItemMapper returns;
    private final OperationReceiptMapper receipts;
    private final ObjectMapper json;
    private final Supplier<IndustryFulfillmentPort> retail;
    private final Supplier<KitchenTaskService> kitchen;
    private final Clock clock;

    public HandoverReports(OrderBatchMapper batches, OrderLineMapper lines, ReturnItemMapper returns,
            OperationReceiptMapper receipts, ObjectMapper json, Supplier<IndustryFulfillmentPort> retail,
            Supplier<KitchenTaskService> kitchen, Clock clock) {
        this.batches = batches;
        this.lines = lines;
        this.returns = returns;
        this.receipts = receipts;
        this.json = json;
        this.retail = retail;
        this.kitchen = kitchen;
        this.clock = clock;
    }

    /** 零售怎么回的；{@code pending} 为真时还没定，由下一轮再问 */
    public record Reported(String status, boolean pending, String fulfillmentNo) { }

    /**
     * 报到这一次交接为止。零售拒绝或不通就抛出，交接已经记下，由 {@link #recover} 接着报。不能在事务里调。
     *
     * @param all 这批的打包与交接记录，旧的在前
     * @param key 同一个键重复调用，零售只记一次
     * @return 这批不用报零售时为空
     */
    public Reported report(FnbOrderBatch batch, List<CustodyReceiptVO> all, String operationNo, String actor,
            String key) {
        return report(batch, all, operationNo, actor, key, false);
    }

    /** @param late 补报：单已经取消或退完的不再报，记一笔了结；页面当场报的照旧由零售拒绝 */
    private Reported report(FnbOrderBatch batch, List<CustodyReceiptVO> all, String operationNo, String actor,
            String key, boolean late) {
        var handovers = until(all, operationNo);
        var selected = handovers.getLast();
        var node = json.readTree(batch.getFrozenRequest()).get("inventoryPlan");
        boolean planned = node != null && !node.isNull();
        // 没有清单：点的菜都不用原料、也没占库存。有零售单的仍要回报上了几份，不然那张单一直停在待履约
        if (!planned && (selected.orderNo() == null
                || !Set.of("PREPAY", "POSTPAY").contains(String.valueOf(batch.getPayMode())))) return null;
        var owner = retail.get();
        if (owner == null) throw conflict();
        var reference = new Reference(new Scope("MAIN", batch.getEntityNo(), batch.getStoreNo()), source(batch),
                selected.orderNo(), selected.storeOrderNo());
        var known = owner.query(reference, actor, key);
        if (late && CLOSED.contains(known.subOrderStatus())) {
            record(batch, handovers, actor);
            return new Reported(known.status(), false, known.fulfillmentNo());
        }
        if (known.fulfillmentNo() == null) {
            var done = new HashMap<Long, BigDecimal>();
            known.lines().forEach(line -> done.put(line.orderItemId(), line.fulfilledQty()));
            var targets = targets(batch, handovers, done);
            if (targets.isEmpty()) {
                record(batch, handovers, actor);
                return new Reported("COMPLETED".equals(known.subOrderStatus()) ? "VERIFIED" : "PARTIAL", false, null);
            }
            String planHash = planned ? json.treeToValue(node, InventoryDemandPlanPort.Plan.class).planHash() : null;
            known = owner.fulfill(new Fulfill(reference, actor, known.subOrderVersion(),
                    "DELIVERY".equals(batch.getFulfillment()) ? "DELIVERY_HANDOVER" : "DINE_IN",
                    selected.operationNo(), planHash, null, selected.recipientNo(), selected.recipientRef(),
                    targets), key);
        }
        if (!known.pending()) record(batch, handovers, actor);
        return new Reported(known.status(), known.pending(), known.fulfillmentNo());
    }

    private List<IndustryFulfillmentPort.ItemTarget> targets(FnbOrderBatch batch, List<CustodyReceiptVO> handovers,
            Map<Long, BigDecimal> done) {
        return DataScopeContext.executeWithoutScope(() -> {
            var ordered = lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                            .eq(FnbOrderLine::getEntityNo, batch.getEntityNo())
                            .eq(FnbOrderLine::getBatchNo, batch.getBatchNo())).stream()
                    .collect(Collectors.toMap(FnbOrderLine::getFoodLineNo, FnbOrderLine::getQty));
            // 后付的单退菜会减掉应做的份数，零售不收比剩下的更多；先付的单按买的份数收
            var most = "POSTPAY".equals(batch.getPayMode())
                    ? KeptDishes.of(returns, batch.getEntityNo(), ordered) : ordered;
            return CustodyFulfillmentPolicy.unreported(handovers, ordered, most, done);
        });
    }

    private PricingSourceRef source(FnbOrderBatch batch) {
        if (!"CHANNEL".equals(batch.getPayMode()))
            return new PricingSourceRef("FOOD", "CART", batch.getCartNo(), batch.getCartVersion(), null, null);
        var channel = json.readValue(batch.getFrozenRequest(), DiningChannelSourceStore.FrozenSource.class);
        if (channel.schema() != 1 || channel.sourceNo() == null
                || !Objects.equals(channel.sourceHash(), batch.getQuoteHash())) throw conflict();
        return new PricingSourceRef("FOOD", "CHANNEL_ORDER", channel.sourceNo(), 1L, null, null);
    }

    /** 到这一次为止的交接都算报过了。写不成不影响上菜，下一轮发现零售已有这些份数，再补这一笔 */
    private void record(FnbOrderBatch batch, List<CustodyReceiptVO> handovers, String actor) {
        try {
            DataScopeContext.executeWithoutScope(() -> {
                var known = receipts.selectList(Wrappers.<FnbOperationReceipt>lambdaQuery()
                                .eq(FnbOperationReceipt::getEntityNo, batch.getEntityNo())
                                .eq(FnbOperationReceipt::getStoreNo, batch.getStoreNo())
                                .eq(FnbOperationReceipt::getObjectType, PickupReceipts.BATCH)
                                .eq(FnbOperationReceipt::getObjectNo, batch.getBatchNo())
                                .eq(FnbOperationReceipt::getAction, REPORTED)).stream()
                        .map(FnbOperationReceipt::getRequestNo).collect(Collectors.toSet());
                for (var handover : handovers)
                    if (!known.contains(handover.operationNo())) insert(batch, handover.operationNo(), actor);
                return null;
            });
        } catch (RuntimeException later) {
            LOG.warn("[food] 批次 {} 已报零售，记录没写成，下一轮再补", batch.getBatchNo(), later);
        }
    }

    private void insert(FnbOrderBatch batch, String operationNo, String actor) {
        var row = new FnbOperationReceipt();
        var now = UtcTime.now(clock);
        row.setTenantNo("MAIN");
        row.setVersion(0L);
        row.setDeleted(0);
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        row.setEntityNo(batch.getEntityNo());
        row.setStoreNo(batch.getStoreNo());
        row.setOperationNo(BizKey.next("FACT"));
        row.setObjectType(PickupReceipts.BATCH);
        row.setObjectNo(batch.getBatchNo());
        row.setAction(REPORTED);
        row.setRequestNo(operationNo);
        row.setOperatorNo(actor);
        try {
            receipts.insert(row);
        } catch (DuplicateKeyException already) {
            LOG.debug("[food] 交接 {} 已经记过", operationNo);
        }
    }

    /**
     * 补报没报成的，一批失败不挡别的；回过了 {@link #OVERDUE} 还没报成的批次号。
     *
     * @param limit 这一轮最多补几批；多出来的每轮换一段，一直报不进去的不会占住名额
     */
    public List<String> recover(int limit) {
        var now = clock.instant();
        var due = new ArrayList<>(DataScopeContext.executeWithoutScope(() -> batches.unreportedHandovers(
                LocalDateTime.ofInstant(now.minus(LOOK_BACK), ZoneOffset.UTC),
                LocalDateTime.ofInstant(now.minus(GRACE), ZoneOffset.UTC), SCAN)));
        if (due.size() > limit) {
            long round = now.getEpochSecond() / ROUND.toSeconds();
            Collections.rotate(due, -(int) (round * limit % due.size()));
        }
        var overdue = new ArrayList<String>();
        for (var row : due.subList(0, Math.min(limit, due.size()))) {
            CustodyReceiptVO last = null;
            try {
                var all = kitchen.get().custodyReceipts(row.getEntityNo(), row.getStoreNo(), row.getBatchNo());
                last = all.stream().filter(r -> HANDOVER.equals(r.action())).reduce((a, b) -> b).orElseThrow();
                if (at(last).isAfter(now.minus(GRACE)) || recovered(row, all, last)) continue;
            } catch (RuntimeException later) {
                LOG.warn("[food] 批次 {} 上菜后还没报给零售：{}", row.getBatchNo(), later.toString());
            }
            if (last == null || at(last).isBefore(now.minus(OVERDUE))) overdue.add(row.getBatchNo());
        }
        return overdue;
    }

    private boolean recovered(FnbOrderBatch row, List<CustodyReceiptVO> all, CustodyReceiptVO last) {
        var batch = DataScopeContext.executeWithoutScope(() -> batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getEntityNo, row.getEntityNo())
                .eq(FnbOrderBatch::getBatchNo, row.getBatchNo())));
        // 零售核对操作人，要用原来点「已上」的那位
        var reported = report(batch, all, last.operationNo(), last.actorNo(),
                "HANDOVER_REPORT:" + last.operationNo(), true);
        // 这批本来就不用报：也记一笔，免得每轮都再看一遍
        if (reported == null) record(batch, until(all, last.operationNo()), last.actorNo());
        return reported == null || !reported.pending();
    }

    private static Instant at(CustodyReceiptVO receipt) {
        return Instant.parse(receipt.recordedAt());
    }

    private static List<CustodyReceiptVO> until(List<CustodyReceiptVO> all, String operationNo) {
        var handovers = new ArrayList<CustodyReceiptVO>();
        for (var receipt : all) {
            if (!HANDOVER.equals(receipt.action())) continue;
            handovers.add(receipt);
            if (receipt.operationNo().equals(operationNo)) return handovers;
        }
        throw conflict();
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}

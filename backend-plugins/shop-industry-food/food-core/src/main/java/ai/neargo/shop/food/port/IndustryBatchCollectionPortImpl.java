package ai.neargo.shop.food.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.entity.FnbSettlementItem;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.food.service.support.PickupReceipts;
import ai.neargo.shop.food.service.support.UnbilledBatchReceivable;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 批次、帐单在行业库，结帐单在交易库：分开读，不开事务。
 *
 * <p>店员后付外带也答（一批一份，没有桌，帐单号给空串）：不答的话零售只认得付清的，
 * 作废的一直记着未付，收清的在经营报表里也不算成交。
 */
public final class IndustryBatchCollectionPortImpl implements IndustryBatchCollectionPort {
    private static final String CHECK = "CHECK:";
    /** 外带没有桌。零售把帐单号放进不许空值的列表，所以不给 null */
    private static final String NO_TABLE = "";

    private final OrderBatchMapper batches;
    private final OrderLineMapper lines;
    private final CheckMapper checks;
    private final OperationReceiptMapper actions;
    private final SettlementMapper settlements;
    private final SettlementItemMapper items;
    private final UnbilledBatchReceivable unbilled;
    private final ObjectMapper json;

    public IndustryBatchCollectionPortImpl(OrderBatchMapper batches, OrderLineMapper lines, CheckMapper checks,
            OperationReceiptMapper actions, SettlementMapper settlements, SettlementItemMapper items,
            UnbilledBatchReceivable unbilled, ObjectMapper json) {
        this.batches = batches;
        this.lines = lines;
        this.checks = checks;
        this.actions = actions;
        this.settlements = settlements;
        this.items = items;
        this.unbilled = unbilled;
        this.json = json;
    }

    /** 结帐单快照里用得到的部分：结帐时这桌有哪几批，没有应收的也在里面；{@code lines} 是门店订单的行 */
    private record Snapshot(List<String> seenBatchNos, List<IndustryStoreOrderPort.Line> lines) {
        /** 整桌附加费：没有来源批次的行 */
        long tableFeeMinor() {
            return lines == null ? 0 : lines.stream().filter(line -> line.sourceBatchNo() == null)
                    .mapToLong(IndustryStoreOrderPort.Line::amountMinor).reduce(0, Math::addExact);
        }
    }

    private record Unpaid(long unpaidMinor) { }

    /** @param amounts 批次号 → 这张结帐单里分到的应收 */
    private record Bill(FnbSettlement row, Set<String> seen, Map<String, Long> amounts) { }

    @Override
    public List<Batch> collections(String entityNo, String storeNo, List<String> batchNos) {
        if (entityNo == null || storeNo == null || batchNos == null || batchNos.size() > MAX_BATCHES
                || new HashSet<>(batchNos).size() != batchNos.size()) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (batchNos.isEmpty()) return List.of();
        return DataScopeContext.executeWithoutScope(() -> collect(entityNo, storeNo, batchNos));
    }

    private List<Batch> collect(String entity, String store, List<String> batchNos) {
        var rows = batches.selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .in(FnbOrderBatch::getBatchNo, batchNos)
                .eq(FnbOrderBatch::getPayMode, "POSTPAY")
                .orderByAsc(FnbOrderBatch::getId));
        var result = new ArrayList<>(tables(entity, store, rows.stream().filter(b -> b.getCheckNo() != null).toList()));
        result.addAll(pickups(entity, store, rows.stream().filter(PickupReceipts::matches).toList()));
        return result;
    }

    /** 后付外带：只会由按批次结的那一张结帐单收 */
    private List<Batch> pickups(String entity, String store, List<FnbOrderBatch> rows) {
        if (rows.isEmpty()) return List.of();
        var bills = settlements.selectList(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, "MAIN")
                .eq(FnbSettlement::getEntityNo, entity)
                .eq(FnbSettlement::getStoreNo, store)
                .in(FnbSettlement::getQuoteRef,
                        rows.stream().map(b -> DiningPostpayCheckout.BATCH_PREFIX + b.getBatchNo()).toList())
                .in(FnbSettlement::getStatus, "COLLECTING", "SETTLED")).stream()
                .collect(Collectors.toMap(FnbSettlement::getQuoteRef, Function.identity()));
        var open = rows.stream().filter(b -> !bills.containsKey(DiningPostpayCheckout.BATCH_PREFIX + b.getBatchNo()))
                .toList();
        var writtenOff = open.isEmpty() ? Set.<String>of() : actions.selectList(
                Wrappers.<FnbOperationReceipt>lambdaQuery()
                        .eq(FnbOperationReceipt::getTenantNo, "MAIN")
                        .eq(FnbOperationReceipt::getEntityNo, entity)
                        .eq(FnbOperationReceipt::getStoreNo, store)
                        .eq(FnbOperationReceipt::getObjectType, PickupReceipts.BATCH)
                        .in(FnbOperationReceipt::getObjectNo, open.stream().map(FnbOrderBatch::getBatchNo).toList())
                        .eq(FnbOperationReceipt::getAction, PickupReceipts.CANCEL)).stream()
                .map(FnbOperationReceipt::getObjectNo).collect(Collectors.toSet());
        var owed = unbilled.load(open.stream().filter(b -> !writtenOff.contains(b.getBatchNo())).toList());
        return rows.stream().map(batch -> {
            var bill = bills.get(DiningPostpayCheckout.BATCH_PREFIX + batch.getBatchNo());
            var share = bill != null
                    ? new Share(NO_TABLE, Status.valueOf(bill.getStatus()), bill.getCoreCashierRef(),
                            bill.getDueAmount(), bill.getCurrency())
                    : new Share(NO_TABLE, writtenOff.contains(batch.getBatchNo()) ? Status.WRITTEN_OFF
                            : nothingDue(owed, batch) ? Status.NOTHING_DUE : Status.OPEN, null, 0, null);
            return new Batch(batch.getBatchNo(), List.of(share));
        }).toList();
    }

    /** 菜全退光了。退菜还没批完、算不出来的都当作还有钱要收 */
    private static boolean nothingDue(UnbilledBatchReceivable.Loaded owed, FnbOrderBatch batch) {
        try {
            var due = owed.read(batch);
            return !due.returnsPending() && !due.lines().isEmpty() && due.effectiveMinor() == 0;
        } catch (BizException unreadable) {
            return false;
        }
    }

    private List<Batch> tables(String entity, String store, List<FnbOrderBatch> rows) {
        var owners = new LinkedHashMap<String, Set<String>>();
        for (var batch : rows)
            owners.put(batch.getBatchNo(), lines.owners(entity, batch.getBatchNo()).stream()
                    .map(OrderLineMapper.DishOwner::checkNo).collect(Collectors.toCollection(LinkedHashSet::new)));
        var numbers = owners.values().stream().flatMap(Set::stream).distinct().toList();
        if (numbers.isEmpty()) return List.of();

        var bills = bills(entity, store, numbers);
        var uncollected = uncollected(entity, store, numbers);
        var result = new ArrayList<Batch>();
        owners.forEach((batch, owned) -> {
            var shares = new ArrayList<Share>();
            for (var check : owned) {
                // 早先付清后又加过菜的桌会有两张结帐单，各认各的批次
                var mine = bills.getOrDefault(check, List.of()).stream().filter(b -> b.seen().contains(batch)).toList();
                for (var bill : mine) shares.add(share(check, batch, bill));
                if (mine.isEmpty()) shares.add(new Share(check, uncollected.get(check), null, 0, null));
            }
            result.add(new Batch(batch, shares));
        });
        return result;
    }

    private static Share share(String check, String batch, Bill bill) {
        var amount = bill.amounts().get(batch);
        // 结帐时在这桌、但没有应收的批次（菜全退光）
        if (amount == null) return new Share(check, Status.NOTHING_DUE, null, 0, null);
        return new Share(check, Status.valueOf(bill.row().getStatus()), bill.row().getCoreCashierRef(), amount,
                bill.row().getCurrency());
    }

    /** 帐单号 → 在收和已付清的结帐单 */
    private Map<String, List<Bill>> bills(String entity, String store, List<String> checkNos) {
        var rows = settlements.selectList(Wrappers.<FnbSettlement>lambdaQuery()
                .eq(FnbSettlement::getTenantNo, "MAIN")
                .eq(FnbSettlement::getEntityNo, entity)
                .eq(FnbSettlement::getStoreNo, store)
                .in(FnbSettlement::getQuoteRef, checkNos.stream().map(CHECK::concat).toList())
                .in(FnbSettlement::getStatus, "COLLECTING", "SETTLED")
                .orderByAsc(FnbSettlement::getId));
        if (rows.isEmpty()) return Map.of();
        var scopes = items.selectList(Wrappers.<FnbSettlementItem>lambdaQuery()
                .eq(FnbSettlementItem::getTenantNo, "MAIN")
                .eq(FnbSettlementItem::getEntityNo, entity)
                .in(FnbSettlementItem::getSettlementNo, rows.stream().map(FnbSettlement::getSettlementNo).toList())
                .orderByAsc(FnbSettlementItem::getId)).stream()
                .collect(Collectors.groupingBy(FnbSettlementItem::getSettlementNo));
        var result = new HashMap<String, List<Bill>>();
        for (var row : rows) {
            var frozen = json.readValue(row.getRequestSnapshot(), Snapshot.class);
            result.computeIfAbsent(row.getQuoteRef().substring(CHECK.length()), k -> new ArrayList<>())
                    .add(new Bill(row, Set.copyOf(frozen.seenBatchNos()), amounts(row.getDueAmount() - frozen.tableFeeMinor(),
                            scopes.getOrDefault(row.getSettlementNo(), List.of()))));
        }
        return result;
    }

    /**
     * 明细记的是优惠前的应收：整单优惠按各批应收分摊，先乘后除、累计取整。
     *
     * @param due 结帐单的应收减掉整桌附加费；附加费不属于哪一批，各批加起来正好等于它
     */
    private static Map<String, Long> amounts(long due, List<FnbSettlementItem> scopes) {
        long listed = scopes.stream().mapToLong(FnbSettlementItem::getDueAmount).reduce(0, Math::addExact);
        var result = new HashMap<String, Long>();
        long seen = 0, given = 0;
        for (var scope : scopes) {
            seen = Math.addExact(seen, scope.getDueAmount());
            long upTo = listed == 0 ? 0 : BigDecimal.valueOf(due).multiply(BigDecimal.valueOf(seen))
                    .divide(BigDecimal.valueOf(listed), 0, RoundingMode.DOWN).longValueExact();
            result.put(scope.getScopeKey().substring((CHECK + scope.getCheckNo() + ":").length()), upTo - given);
            given = upTo;
        }
        return result;
    }

    /** 没有结帐单收过的桌：作废了的看当时有没有没收的钱；其余（包括已关但查不到谁收的）都当作还没收。 */
    private Map<String, Status> uncollected(String entity, String store, List<String> checkNos) {
        var voided = checks.selectList(Wrappers.<FnbCheck>lambdaQuery()
                .eq(FnbCheck::getTenantNo, "MAIN")
                .eq(FnbCheck::getEntityNo, entity)
                .eq(FnbCheck::getStoreNo, store)
                .in(FnbCheck::getCheckNo, checkNos)
                .eq(FnbCheck::getStatus, "VOIDED")).stream().map(FnbCheck::getCheckNo).toList();
        var writtenOff = voided.isEmpty() ? Set.<String>of() : actions.selectList(
                Wrappers.<FnbOperationReceipt>lambdaQuery()
                        .eq(FnbOperationReceipt::getTenantNo, "MAIN")
                        .eq(FnbOperationReceipt::getEntityNo, entity)
                        .eq(FnbOperationReceipt::getObjectType, "CHECK")
                        .in(FnbOperationReceipt::getObjectNo, voided)
                        .eq(FnbOperationReceipt::getAction, "CANCEL")
                        .isNotNull(FnbOperationReceipt::getResultJson)).stream()
                .filter(a -> json.readValue(a.getResultJson(), Unpaid.class).unpaidMinor() > 0)
                .map(FnbOperationReceipt::getObjectNo).collect(Collectors.toSet());
        var result = new HashMap<String, Status>();
        for (var check : checkNos)
            result.put(check, !voided.contains(check) ? Status.OPEN
                    : writtenOff.contains(check) ? Status.WRITTEN_OFF : Status.NOTHING_DUE);
        return result;
    }
}

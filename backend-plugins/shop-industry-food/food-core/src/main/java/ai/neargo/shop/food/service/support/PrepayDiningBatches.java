package ai.neargo.shop.food.service.support;

import ai.neargo.shop.food.dto.GetPolicyQuery;
import ai.neargo.shop.food.dto.StoreTradingOptions;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.service.StoreOperationService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import tools.jackson.databind.json.JsonMapper;

/** 先付堂食批次里「客人还在用餐」的那些：待付的，和受理后没过用餐时长的。只读。 */
public final class PrepayDiningBatches {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 用餐时长设定的上限，跨门店扫描时先按它筛。 */
    private static final Duration LONGEST = Duration.ofDays(1);

    private final OrderBatchMapper batches;
    private final StoreOperationService policies;
    private final Clock clock;
    private Supplier<TableOccupancyOperations> occupancies = () -> null;

    /** policies 可以为空：时长按预设值。 */
    public PrepayDiningBatches(OrderBatchMapper batches, StoreOperationService policies, Clock clock) {
        this.batches = batches;
        this.policies = policies;
        this.clock = clock;
    }

    /** 装上后，桌子清过、客人已经离开的那些批次不算（见 {@link #present}）。 */
    public PrepayDiningBatches withOccupancies(Supplier<TableOccupancyOperations> occupancies) {
        this.occupancies = occupancies;
        return this;
    }

    /** 门店里还在用餐的批次，最早的在前。 */
    public List<FnbOrderBatch> dining(String entity, String store) {
        return present(entity, batches.selectList(dining(now().minus(window(entity, store)))
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .orderByAsc(FnbOrderBatch::getId)));
    }

    /**
     * 去掉已经离开的客人的批次（批次的创建时间与占用时间都是 UTC）。清台、放台之前下的单一律算离开，之后才付清的也不把桌重新占上：
     * 桌已经交给下一桌客人，钱照收、菜照做。到时结束的只看那时已受理的，免得误伤正在下的新单。
     */
    private List<FnbOrderBatch> present(String entity, List<FnbOrderBatch> rows) {
        var tables = occupancies.get();
        var earliest = rows.stream().map(FnbOrderBatch::getCreatedAt).filter(Objects::nonNull)
                .min(Comparator.naturalOrder());
        if (tables == null || earliest.isEmpty()) return rows;
        var tableNos = rows.stream().map(PrepayDiningBatches::tableOf).filter(Objects::nonNull).distinct().toList();
        if (tableNos.isEmpty()) return rows;
        var ended = tables.departures(entity, tableNos, earliest.get());
        if (ended.isEmpty()) return rows;
        var moves = tables.transfersSince(entity, earliest.get());
        return rows.stream().filter(b -> ended.stream().noneMatch(row -> {
            var at = "EXPIRED".equals(row.getEndReason()) ? b.getAcceptedAt() : b.getCreatedAt();
            return at != null && at.isBefore(row.getEndedAt()) && row.getTableNo().equals(tableOf(b))
                    && !arrivedAfter(moves, b, row);
        })).toList();
    }

    /** 批次是在那段占用结束之后才换到这张桌的：走的是上一桌客人，不是它。 */
    private static boolean arrivedAfter(List<TableOccupancyOperations.PrepayTransfer> moves, FnbOrderBatch batch,
            FnbTableOccupancy ended) {
        return moves.stream().anyMatch(move -> move.toTableNo().equals(ended.getTableNo())
                && move.batchNos().contains(batch.getBatchNo()) && !move.movedAt().isBefore(ended.getEndedAt()));
    }

    /** 这张桌这一桌客人的全部批次：还没付成的也算，过了用餐时长的也算；撤掉的不算。换桌按它搬。 */
    public List<FnbOrderBatch> attached(String entity, String store, String tableNo) {
        return present(entity, batches.selectList(prepayDineIn()
                        .eq(FnbOrderBatch::getEntityNo, entity)
                        .eq(FnbOrderBatch::getStoreNo, store)
                        .notIn(FnbOrderBatch::getStatus, "CANCELLED", "FAILED")
                        .ge(FnbOrderBatch::getCreatedAt, now().minus(LONGEST))
                        .orderByAsc(FnbOrderBatch::getId)))
                .stream().filter(b -> tableNo.equals(tableOf(b))).toList();
    }

    /** 这一桌还没付款、或正在下的批次。 */
    public List<FnbOrderBatch> unpaid(String entity, String store, String tableNo) {
        return attached(entity, store, tableNo).stream().filter(b -> !"ACCEPTED".equals(b.getStatus())).toList();
    }

    /** 这张桌还在用餐的批次。 */
    public List<FnbOrderBatch> dining(String entity, String store, String tableNo) {
        return dining(entity, store).stream().filter(b -> tableNo.equals(tableOf(b))).toList();
    }

    /** 可能还在用餐的批次，各门店一起按 id 翻页；时长按上限筛，准不准由 {@link #dining(String, String, String)} 定。 */
    public List<FnbOrderBatch> candidatesAfter(long after, int limit) {
        return batches.selectList(dining(now().minus(LONGEST))
                .gt(FnbOrderBatch::getId, after)
                .orderByAsc(FnbOrderBatch::getId)
                .last("LIMIT " + Math.max(1, limit)));
    }

    /** 这张桌从 {@code since} 起有没有付清受理过的批次。 */
    public boolean acceptedSince(String entity, String store, String tableNo, LocalDateTime since) {
        return present(entity, batches.selectList(prepayDineIn()
                        .eq(FnbOrderBatch::getEntityNo, entity)
                        .eq(FnbOrderBatch::getStoreNo, store)
                        .eq(FnbOrderBatch::getStatus, "ACCEPTED")
                        .ge(FnbOrderBatch::getAcceptedAt, since)))
                .stream().anyMatch(b -> tableNo.equals(tableOf(b)));
    }

    /** 批次的桌号：优先取批次自己记的，早先没记的退到冻结内容；没有为空。 */
    public static String tableOf(FnbOrderBatch batch) {
        return batch.getTableNo() != null ? batch.getTableNo() : tableOf(batch.getFrozenRequest());
    }

    /** 批次冻结的桌号；没有为空。 */
    public static String tableOf(String frozen) {
        if (frozen == null) return null;
        var node = JSON.readTree(frozen).get("tableNo");
        return node == null || node.isNull() || node.asString().isBlank() ? null : node.asString();
    }

    private Duration window(String entity, String store) {
        List<String> capabilities = null;
        if (policies != null) {
            try {
                capabilities = policies.getPolicy(entity, store, new GetPolicyQuery(null)).capabilities();
            } catch (RuntimeException missingOrInvalid) {
                // 门店没有设定或设定坏了：桌台图照样出，用预设时长
            }
        }
        return Duration.ofMinutes(StoreTradingOptions.prepayDiningMinutes(capabilities));
    }

    private static LambdaQueryWrapper<FnbOrderBatch> dining(LocalDateTime acceptedFrom) {
        return prepayDineIn().and(w -> w.eq(FnbOrderBatch::getStatus, "BOUND")
                .or(x -> x.eq(FnbOrderBatch::getStatus, "ACCEPTED").ge(FnbOrderBatch::getAcceptedAt, acceptedFrom)));
    }

    private static LambdaQueryWrapper<FnbOrderBatch> prepayDineIn() {
        return Wrappers.<FnbOrderBatch>lambdaQuery()
                .select(FnbOrderBatch::getId, FnbOrderBatch::getEntityNo, FnbOrderBatch::getStoreNo,
                        FnbOrderBatch::getBatchNo, FnbOrderBatch::getAcceptedAt, FnbOrderBatch::getFrozenRequest,
                        FnbOrderBatch::getCreatedAt, FnbOrderBatch::getTableNo, FnbOrderBatch::getStatus)
                .eq(FnbOrderBatch::getPayMode, "PREPAY")
                .eq(FnbOrderBatch::getFulfillment, "DINE_IN")
                .isNull(FnbOrderBatch::getCheckNo);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}

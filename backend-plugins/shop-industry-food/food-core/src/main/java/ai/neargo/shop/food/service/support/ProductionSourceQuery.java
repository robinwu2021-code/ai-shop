package ai.neargo.shop.food.service.support;

import ai.neargo.shop.food.dto.ProductionContracts.PendingVO;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 出品扣料的来源查询：按顺序取厨房事件 → 按批次号取门店与接单状态 → 按事件号取处理标记（{@link ProductionMarks}）。
 * 标记按主体、批次所在门店、事件号对上才算数。
 */
public final class ProductionSourceQuery {
    public record Source(String entityNo, String storeNo, String eventNo) {}

    private static final Set<String> OPEN =
            Set.of("PREPARED", "SUBMITTED", "UNKNOWN", "REVERSAL_PENDING", "BLOCKED", "FAILED");
    private static final int SCAN = 500;

    private final KitchenEventMapper events;
    private final OrderBatchMapper batches;
    private final OrderLineMapper lines;
    private final ProductionMarks marks;

    public ProductionSourceQuery(
            KitchenEventMapper events,
            OrderBatchMapper batches,
            OrderLineMapper lines,
            ProductionMarks marks) {
        this.events = events;
        this.batches = batches;
        this.lines = lines;
        this.marks = marks;
    }

    /** 已接单批次上、还没有耗料记录的服务事件（提交到首次准备之间崩溃留下的缺口）。 */
    public List<Source> unconsumed(int limit) {
        var found = new ArrayList<Source>();
        long after = 0;
        while (found.size() < limit) {
            var page = events.productionCandidates(null, after, SCAN);
            if (page.isEmpty()) break;
            after = page.getLast().sourceId();
            var facts = facts(page);
            for (var candidate : page) {
                var batch = facts.batch(candidate);
                if (batch == null
                        || !"ACCEPTED".equals(batch.status())
                        || facts.status(candidate, batch.storeNo()) != null) continue;
                found.add(new Source(candidate.entityNo(), batch.storeNo(), candidate.sourceEventNo()));
                if (found.size() == limit) break;
            }
            if (page.size() < SCAN) break;
        }
        return found;
    }

    /** 门店待处理的来源：已有未结耗料记录的，或还没有记录、批次已接单的；按事件顺序，afterId 之后。 */
    public List<PendingVO> pending(String entity, String store, long afterId, int limit) {
        var found = new ArrayList<PendingVO>();
        long after = afterId;
        while (found.size() < limit) {
            var page = events.productionCandidates(entity, after, SCAN);
            if (page.isEmpty()) break;
            after = page.getLast().sourceId();
            var facts = facts(page);
            for (var candidate : page) {
                var batch = facts.batch(candidate);
                if (batch == null || !store.equals(batch.storeNo())) continue;
                String status = facts.status(candidate, store);
                if (status == null ? !"ACCEPTED".equals(batch.status()) : !OPEN.contains(status))
                    continue;
                found.add(
                        new PendingVO(
                                candidate.sourceId(),
                                candidate.sourceEventNo(),
                                candidate.taskNo(),
                                candidate.action(),
                                status == null ? "NOT_STARTED" : status));
                if (found.size() == limit) break;
            }
            if (page.size() < SCAN) break;
        }
        return found;
    }

    /** 按商品筛选耗料时的事件号；不按商品筛时返回 null。 */
    public List<String> skuEvents(String entity, String store, String sku) {
        if (sku == null) return null;
        var numbers = lines.lineNosBySku(entity, store, sku);
        return numbers.isEmpty() ? List.of() : events.eventNosForLines(entity, numbers);
    }

    private record BatchKey(String entityNo, String batchNo) {}

    private record EventKey(String entityNo, String storeNo, String eventNo) {}

    private record PageFacts(
            Map<BatchKey, OrderBatchMapper.BatchState> batches,
            Map<EventKey, String> marks) {
        OrderBatchMapper.BatchState batch(KitchenEventMapper.ProductionCandidate candidate) {
            return batches.get(new BatchKey(candidate.entityNo(), candidate.batchNo()));
        }

        String status(KitchenEventMapper.ProductionCandidate candidate, String store) {
            return marks.get(new EventKey(candidate.entityNo(), store, candidate.sourceEventNo()));
        }
    }

    private record Store(String entityNo, String storeNo) {}

    private PageFacts facts(List<KitchenEventMapper.ProductionCandidate> page) {
        var byEntity = new HashMap<String, Set<String>>();
        for (var candidate : page)
            byEntity.computeIfAbsent(candidate.entityNo(), k -> new TreeSet<>()).add(candidate.batchNo());
        var batchStates = new HashMap<BatchKey, OrderBatchMapper.BatchState>();
        byEntity.forEach(
                (entity, numbers) -> {
                    for (var state : batches.states(entity, numbers))
                        batchStates.put(new BatchKey(entity, state.batchNo()), state);
                });
        var byStore = new HashMap<Store, List<String>>();
        for (var candidate : page) {
            var batch = batchStates.get(new BatchKey(candidate.entityNo(), candidate.batchNo()));
            if (batch != null)
                byStore.computeIfAbsent(new Store(candidate.entityNo(), batch.storeNo()), k -> new ArrayList<>())
                        .add(candidate.sourceEventNo());
        }
        var states = new HashMap<EventKey, String>();
        byStore.forEach((store, numbers) -> marks.states(store.entityNo(), store.storeNo(), numbers)
                .forEach((event, status) ->
                        states.put(new EventKey(store.entityNo(), store.storeNo(), event), status)));
        return new PageFacts(batchStates, states);
    }
}

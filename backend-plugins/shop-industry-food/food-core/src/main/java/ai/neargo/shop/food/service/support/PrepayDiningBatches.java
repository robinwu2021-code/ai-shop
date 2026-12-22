package ai.neargo.shop.food.service.support;

import ai.neargo.shop.food.dto.GetPolicyQuery;
import ai.neargo.shop.food.dto.StoreTradingOptions;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.service.StoreOperationService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

/** 先付堂食批次里「客人还在用餐」的那些：待付的，和受理后没过用餐时长的。只读。 */
public final class PrepayDiningBatches {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 用餐时长设定的上限，跨门店扫描时先按它筛。 */
    private static final Duration LONGEST = Duration.ofDays(1);

    private final OrderBatchMapper batches;
    private final StoreOperationService policies;
    private final Clock clock;

    /** policies 可以为空：时长按预设值。 */
    public PrepayDiningBatches(OrderBatchMapper batches, StoreOperationService policies, Clock clock) {
        this.batches = batches;
        this.policies = policies;
        this.clock = clock;
    }

    /** 门店里还在用餐的批次，最早的在前。 */
    public List<FnbOrderBatch> dining(String entity, String store) {
        return batches.selectList(dining(now().minus(window(entity, store)))
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .orderByAsc(FnbOrderBatch::getId));
    }

    /** 这张桌还在用餐的批次。 */
    public List<FnbOrderBatch> dining(String entity, String store, String tableNo) {
        return dining(entity, store).stream().filter(b -> tableNo.equals(tableOf(b.getFrozenRequest()))).toList();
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
        return batches.selectList(prepayDineIn()
                        .eq(FnbOrderBatch::getEntityNo, entity)
                        .eq(FnbOrderBatch::getStoreNo, store)
                        .eq(FnbOrderBatch::getStatus, "ACCEPTED")
                        .ge(FnbOrderBatch::getAcceptedAt, since))
                .stream().anyMatch(b -> tableNo.equals(tableOf(b.getFrozenRequest())));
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
                        FnbOrderBatch::getBatchNo, FnbOrderBatch::getAcceptedAt, FnbOrderBatch::getFrozenRequest)
                .eq(FnbOrderBatch::getPayMode, "PREPAY")
                .eq(FnbOrderBatch::getFulfillment, "DINE_IN")
                .isNull(FnbOrderBatch::getCheckNo);
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}

package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnItem;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.policy.BusinessReturnDocuments;
import ai.neargo.shop.food.service.support.ReturnKitchenSettlement.Stopped;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;
import tools.jackson.databind.ObjectMapper;

/** 一批菜到目前为止因退菜停做了多少：只算没开工的，报损、继续做的都不算。放回库存按这个累计数放。 */
public final class KitchenStops {
    private final ReturnMapper returns;
    private final ReturnItemMapper items;
    private final ReturnRefundRecords records;
    private final ObjectMapper json;

    public KitchenStops(ReturnMapper returns, ReturnItemMapper items, ReturnRefundRecords records, ObjectMapper json) {
        this.returns = returns;
        this.items = items;
        this.records = records;
        this.json = json;
    }

    /** 每个组件（{@code sourceComponentRef}）累计停做的数量；{@code counted} 挑哪些退菜单算进来 */
    public Map<String, BigDecimal> cumulative(String entity, String store, String batchNo, Predicate<FnbReturn> counted) {
        var total = new LinkedHashMap<String, BigDecimal>();
        for (var row : sql(() -> returns.selectList(Wrappers.<FnbReturn>lambdaQuery()
                .eq(FnbReturn::getEntityNo, entity)
                .eq(FnbReturn::getStoreNo, store)
                .eq(FnbReturn::getBatchNo, batchNo)
                .eq(FnbReturn::getFinancialStatus, FnbReturn.NOT_REQUESTED)
                .eq(FnbReturn::getKitchenStatus, "HANDLED")
                .orderByAsc(FnbReturn::getId)))) {
            if (!counted.test(row)) continue;
            for (var stop : stopped(row)) total.merge(stop.sourceComponentRef(), stop.qty(), BigDecimal::add);
        }
        return total;
    }

    private List<Stopped> stopped(FnbReturn row) {
        var frozen = BusinessReturnDocuments.read(row, json);
        if (frozen.refund() != null) {
            var own = records.stopped(records.intent(row.getEntityNo(), row.getStoreNo(), row.getReturnNo(), false));
            if (own != null) return own;
        }
        // 店员、厨房自己处理的：停做的整份都没做
        var cancelled = sql(() -> items.selectList(Wrappers.<FnbReturnItem>lambdaQuery()
                .eq(FnbReturnItem::getEntityNo, row.getEntityNo())
                .eq(FnbReturnItem::getReturnNo, row.getReturnNo())
                .eq(FnbReturnItem::getKitchenDisposition, "CANCEL"))).stream()
                .map(FnbReturnItem::getFoodLineNo).toList();
        return frozen.items().stream().filter(i -> cancelled.contains(i.foodLineNo()))
                .flatMap(i -> i.components().stream().map(c -> new Stopped(i.foodLineNo(), c.componentNo(),
                        c.sourceComponentRef(), PaidBatchRefunds.scaled(i, c.originalQty())))).toList();
    }

    private static <T> T sql(Supplier<T> body) {
        return DataScopeContext.executeWithoutScope(body);
    }
}

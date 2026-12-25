package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ComponentSource;
import ai.neargo.shop.food.dto.BusinessReturnContracts.SourceItem;
import ai.neargo.shop.food.entity.FnbKitchenEvent;
import ai.neargo.shop.food.entity.FnbKitchenTask;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnItem;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.policy.BusinessReturnDocuments;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Release;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import tools.jackson.databind.ObjectMapper;

/**
 * 一批里退掉、不用再交给顾客的份数（TDD-餐饮付款后退菜退款 AC10，X59）：停做的、做好没交就报损的都算，收款前退的也算；
 * 已经交给顾客又退的不算，厨房处理退菜时把那几份另记成 {@code RETURN_LOSS}。
 */
public final class UndeliveredReturns {
    private static final int SCALE = 6;

    private final ReturnMapper returns;
    private final ReturnItemMapper items;
    private final KitchenTaskMapper tasks;
    private final KitchenEventMapper events;
    private final ObjectMapper json;

    public UndeliveredReturns(ReturnMapper returns, ReturnItemMapper items, KitchenTaskMapper tasks,
            KitchenEventMapper events, ObjectMapper json) {
        this.returns = returns;
        this.items = items;
        this.tasks = tasks;
        this.events = events;
        this.json = json;
    }

    private static final class Part {
        private final String foodLineNo;
        private final ComponentSource source;
        private BigDecimal returned = BigDecimal.ZERO;

        private Part(String foodLineNo, ComponentSource source) {
            this.foodLineNo = foodLineNo;
            this.source = source;
        }
    }

    /** 到目前为止每个组件累计几份；一份都没有的不在里面 */
    public List<Release> cumulative(FnbOrderBatch batch) {
        return DataScopeContext.executeWithoutScope(() -> {
            var parts = returned(batch);
            if (parts.isEmpty()) return List.of();
            var delivered = new Delivered(batch.getEntityNo(), parts);
            return parts.entrySet().stream()
                    .map(e -> new Release(e.getKey(), e.getValue().returned.subtract(delivered.of(e.getValue()))
                            .max(BigDecimal.ZERO).stripTrailingZeros()))
                    .filter(r -> r.cancelled().signum() > 0).toList();
        });
    }

    private Map<String, Part> returned(FnbOrderBatch batch) {
        var parts = new LinkedHashMap<String, Part>();
        for (var row : returns.selectList(Wrappers.<FnbReturn>lambdaQuery()
                .eq(FnbReturn::getEntityNo, batch.getEntityNo())
                .eq(FnbReturn::getStoreNo, batch.getStoreNo())
                .eq(FnbReturn::getBatchNo, batch.getBatchNo())
                .eq(FnbReturn::getFinancialStatus, FnbReturn.NOT_REQUESTED)
                .eq(FnbReturn::getKitchenStatus, ReturnKitchenClaims.HANDLED)
                .orderByAsc(FnbReturn::getId))) {
            // 留着照做的（KEEP 等）还要交
            var gone = new HashSet<List<String>>();
            for (var item : items.selectList(Wrappers.<FnbReturnItem>lambdaQuery()
                    .eq(FnbReturnItem::getEntityNo, row.getEntityNo())
                    .eq(FnbReturnItem::getReturnNo, row.getReturnNo())
                    .in(FnbReturnItem::getKitchenDisposition, "CANCEL", "LOSS")))
                gone.add(key(item.getFoodLineNo(), item.getComponentNo()));
            for (var item : BusinessReturnDocuments.read(row, json).items()) {
                if (!gone.contains(key(item.foodLineNo(), only(item)))) continue;
                for (var source : item.components()) {
                    var part = parts.computeIfAbsent(source.sourceComponentRef(),
                            any -> new Part(item.foodLineNo(), source));
                    part.returned = part.returned.add(PaidBatchRefunds.scaled(item, source.originalQty()));
                }
            }
        }
        return parts;
    }

    private static List<String> key(String foodLineNo, String componentNo) {
        return List.of(foodLineNo, Objects.requireNonNullElse(componentNo, ""));
    }

    /** 只退套餐里的一项时是哪一项；退整道菜回空 */
    private static String only(SourceItem item) {
        var first = item.components().getFirst();
        return item.components().size() == 1 && !isMain(first) ? first.componentNo() : null;
    }

    private static boolean isMain(ComponentSource part) {
        return "MAIN".equals(part.kind());
    }

    /** 交给顾客之后又退的，按出品任务占整行的比例折算 */
    private final class Delivered {
        private final Map<String, List<FnbKitchenTask>> byLine;
        private final Map<String, BigDecimal> back = new HashMap<>();

        private Delivered(String entity, Map<String, Part> parts) {
            byLine = tasks.selectList(Wrappers.<FnbKitchenTask>lambdaQuery()
                            .eq(FnbKitchenTask::getEntityNo, entity)
                            .eq(FnbKitchenTask::getTaskRole, "MAKE")
                            .in(FnbKitchenTask::getFoodLineNo, parts.values().stream().map(p -> p.foodLineNo).toList()))
                    .stream().collect(Collectors.groupingBy(FnbKitchenTask::getFoodLineNo));
            var numbers = byLine.values().stream().flatMap(List::stream).map(FnbKitchenTask::getTaskNo).toList();
            if (numbers.isEmpty()) return;
            events.selectList(Wrappers.<FnbKitchenEvent>lambdaQuery()
                            .eq(FnbKitchenEvent::getEntityNo, entity)
                            .in(FnbKitchenEvent::getTaskNo, numbers)
                            .eq(FnbKitchenEvent::getAction, "RETURN_LOSS"))
                    .forEach(e -> back.merge(e.getTaskNo(), e.getQty(), BigDecimal::add));
        }

        private BigDecimal of(Part part) {
            var line = byLine.getOrDefault(part.foodLineNo, List.of());
            var own = line.stream().filter(t -> Objects.equals(t.getComponentNo(), part.source.componentNo())
                    || isMain(part.source) && t.getComponentNo() == null).toList();
            // 没有自己出品任务的加料、套餐主项跟着整道菜走
            return (own.isEmpty() ? line : own).stream()
                    .map(t -> back.getOrDefault(t.getTaskNo(), BigDecimal.ZERO).multiply(part.source.originalQty())
                            .divide(t.getQty(), SCALE, RoundingMode.HALF_UP))
                    .max(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
        }
    }
}

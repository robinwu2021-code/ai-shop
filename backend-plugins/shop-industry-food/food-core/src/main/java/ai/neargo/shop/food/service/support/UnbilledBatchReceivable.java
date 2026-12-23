package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderComponent;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnItem;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import tools.jackson.databind.ObjectMapper;

/**
 * 没有零售订单的后付堂食批次（「后付不建零售订单」开关打开时送厨的）逐行的应收。
 *
 * <p>有零售订单的批次，行金额与退菜后的金额都在零售的分摊里；这种批次没有，只能从批次上冻结的试算结果
 * （{@link FrozenQuoteLines}）算，再扣掉已核准的退菜：整行退按「退的数量 ÷ 行数量」扣整行金额，
 * 退加料、套餐组件按「退的数量 ÷ 组件数量」扣这个组件自己的金额，一行最低扣到 0。
 * 结帐、一桌应收预览都用它，口径一致。换库给批次行加上单价与行应收两栏后改从那里取。
 */
public final class UnbilledBatchReceivable {
    private final OrderLineMapper lines;
    private final OrderComponentMapper components;
    private final ReturnMapper returns;
    private final ReturnItemMapper returnItems;
    private final ObjectMapper json;

    public UnbilledBatchReceivable(OrderLineMapper lines, OrderComponentMapper components, ReturnMapper returns,
            ReturnItemMapper returnItems, ObjectMapper json) {
        this.lines = lines;
        this.components = components;
        this.returns = returns;
        this.returnItems = returnItems;
        this.json = json;
    }

    /** 一行：数量、退后还剩的数量，原始应收与扣掉已核准退菜后的应收。 */
    public record Line(String foodLineNo, String sourceLineRef, String skuNo, BigDecimal qty, BigDecimal keptQty,
            long originalMinor, long effectiveMinor) { }

    /** 一批：币种、各行，以及有没有还没定案的退菜（申请中、审批中）。 */
    public record Batch(String currency, List<Line> lines, boolean returnsPending) {
        public long originalMinor() {
            return lines.stream().mapToLong(Line::originalMinor).reduce(0, Math::addExact);
        }

        public long effectiveMinor() {
            return lines.stream().mapToLong(Line::effectiveMinor).reduce(0, Math::addExact);
        }
    }

    /** 已核准的整行退菜各退了多少；退加料、套餐里一项的不算。 */
    public Map<String, BigDecimal> returnedLines(FnbOrderBatch batch) {
        var result = new HashMap<String, BigDecimal>();
        for (var head : returns.selectList(Wrappers.<FnbReturn>lambdaQuery()
                .eq(FnbReturn::getTenantNo, "MAIN")
                .eq(FnbReturn::getEntityNo, batch.getEntityNo())
                .eq(FnbReturn::getBatchNo, batch.getBatchNo())
                .eq(FnbReturn::getStatus, "APPROVED"))) {
            for (var item : returnItems.selectList(Wrappers.<FnbReturnItem>lambdaQuery()
                    .eq(FnbReturnItem::getEntityNo, batch.getEntityNo())
                    .eq(FnbReturnItem::getReturnNo, head.getReturnNo())
                    .isNull(FnbReturnItem::getComponentNo))) {
                result.merge(item.getFoodLineNo(), item.getQty(), BigDecimal::add);
            }
        }
        return result;
    }

    public Batch read(FnbOrderBatch batch) {
        return load(List.of(batch)).read(batch);
    }

    /** 几批要用的行、退菜一次查好，再逐批算 */
    public Loaded load(Collection<FnbOrderBatch> batches) {
        if (batches.isEmpty()) return new Loaded(Map.of(), Map.of(), Map.of(), Map.of());
        String entity = batches.iterator().next().getEntityNo();
        var numbers = batches.stream().map(FnbOrderBatch::getBatchNo).toList();
        var rows = lines.selectList(Wrappers.<FnbOrderLine>lambdaQuery()
                .eq(FnbOrderLine::getTenantNo, "MAIN")
                .eq(FnbOrderLine::getEntityNo, entity)
                .in(FnbOrderLine::getBatchNo, numbers)
                .orderByAsc(FnbOrderLine::getId));
        var heads = returns.selectList(Wrappers.<FnbReturn>lambdaQuery()
                .eq(FnbReturn::getTenantNo, "MAIN")
                .eq(FnbReturn::getEntityNo, entity)
                .in(FnbReturn::getBatchNo, numbers));
        var approved = heads.stream().filter(h -> "APPROVED".equals(h.getStatus()))
                .map(FnbReturn::getReturnNo).toList();
        var returned = approved.isEmpty() ? List.<FnbReturnItem>of()
                : returnItems.selectList(Wrappers.<FnbReturnItem>lambdaQuery()
                        .eq(FnbReturnItem::getEntityNo, entity)
                        .in(FnbReturnItem::getReturnNo, approved));
        var parts = rows.isEmpty() || returned.stream().allMatch(i -> i.getComponentNo() == null)
                ? List.<FnbOrderComponent>of()
                : components.selectList(Wrappers.<FnbOrderComponent>lambdaQuery()
                        .eq(FnbOrderComponent::getTenantNo, "MAIN")
                        .eq(FnbOrderComponent::getEntityNo, entity)
                        .in(FnbOrderComponent::getFoodLineNo, rows.stream().map(FnbOrderLine::getFoodLineNo).toList()));
        return new Loaded(rows.stream().collect(Collectors.groupingBy(FnbOrderLine::getBatchNo)),
                heads.stream().collect(Collectors.groupingBy(FnbReturn::getBatchNo)),
                returned.stream().collect(Collectors.groupingBy(FnbReturnItem::getReturnNo)),
                parts.stream().collect(Collectors.groupingBy(FnbOrderComponent::getFoodLineNo)));
    }

    /** {@link #load} 查好的几批 */
    public final class Loaded {
        private final Map<String, List<FnbOrderLine>> rows;
        private final Map<String, List<FnbReturn>> heads;
        private final Map<String, List<FnbReturnItem>> returned;
        private final Map<String, List<FnbOrderComponent>> parts;

        private Loaded(Map<String, List<FnbOrderLine>> rows, Map<String, List<FnbReturn>> heads,
                Map<String, List<FnbReturnItem>> returned, Map<String, List<FnbOrderComponent>> parts) {
            this.rows = rows;
            this.heads = heads;
            this.returned = returned;
            this.parts = parts;
        }

        public Batch read(FnbOrderBatch batch) {
            String frozen = batch.getFrozenRequest();
            if (frozen == null) throw conflict();
            var byLine = FrozenQuoteLines.receivableBySourceLine(json, frozen);
            var byComponent = FrozenQuoteLines.receivableByComponent(json, frozen);
            var lineReturns = new HashMap<String, BigDecimal>();
            var componentReturns = new HashMap<String, BigDecimal>();
            boolean pending = false;
            for (var head : heads.getOrDefault(batch.getBatchNo(), List.of())) {
                if (List.of("CANCELLED", "REJECTED").contains(head.getStatus())) continue;
                if (!"APPROVED".equals(head.getStatus())) {
                    pending = true;
                    continue;
                }
                for (var item : returned.getOrDefault(head.getReturnNo(), List.of())) {
                    if (item.getComponentNo() == null)
                        lineReturns.merge(item.getFoodLineNo(), item.getQty(), BigDecimal::add);
                    else componentReturns.merge(item.getComponentNo(), item.getQty(), BigDecimal::add);
                }
            }
            var result = new ArrayList<Line>();
            for (var line : rows.getOrDefault(batch.getBatchNo(), List.of())) {
                Long original = byLine.get(line.getSourceLineRef());
                if (original == null || line.getQty() == null || line.getQty().signum() <= 0) throw conflict();
                var kept = line.getQty().subtract(lineReturns.getOrDefault(line.getFoodLineNo(), BigDecimal.ZERO));
                if (kept.signum() < 0) throw conflict();
                long effective = share(original, kept, line.getQty());
                for (var part : parts.getOrDefault(line.getFoodLineNo(), List.of())) {
                    var back = componentReturns.get(part.getComponentNo());
                    if (back == null) continue;
                    Long amount = byComponent.get(line.getSourceLineRef() + ":" + part.getSourceComponentRef());
                    if (amount == null || part.getQty() == null || part.getQty().signum() <= 0) throw conflict();
                    effective = Math.subtractExact(effective, share(amount, back, part.getQty()));
                }
                result.add(new Line(line.getFoodLineNo(), line.getSourceLineRef(), line.getSkuNo(), line.getQty(), kept,
                        original, Math.max(0, effective)));
            }
            return new Batch(FrozenQuoteLines.currency(json, frozen), List.copyOf(result), pending);
        }
    }

    /** {@code amount × part ÷ whole}，四舍五入到最小货币单位。 */
    private static long share(long amount, BigDecimal part, BigDecimal whole) {
        return BigDecimal.valueOf(amount).multiply(part).divide(whole, 0, RoundingMode.HALF_UP).longValueExact();
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }

    /** 方便调用方按行号取。 */
    public static Map<String, Line> byFoodLine(Batch batch) {
        var result = new HashMap<String, Line>();
        for (var line : batch.lines()) result.put(line.foodLineNo(), line);
        return result;
    }
}

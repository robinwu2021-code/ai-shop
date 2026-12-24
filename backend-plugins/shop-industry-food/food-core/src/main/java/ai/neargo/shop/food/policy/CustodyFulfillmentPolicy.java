package ai.neargo.shop.food.policy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.KitchenContracts.CustodyReceiptVO;
import ai.neargo.shop.food.dto.KitchenContracts.CustodySourceLine;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.ItemTarget;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Cumulative original quantities from immutable physical custody facts, without reconstructing SKU
 * demand.
 */
public final class CustodyFulfillmentPolicy {
    private CustodyFulfillmentPolicy() {}

    public static List<ItemTarget> targets(
            List<CustodyReceiptVO> all,
            CustodyReceiptVO selected,
            Map<String, BigDecimal> originalMain) {
        var cumulative = new HashMap<String, BigDecimal>();
        boolean found = false;
        for (var receipt : all) {
            if (!"CUSTODY_HANDOVER".equals(receipt.action())) continue;
            if (!selected.entityNo().equals(receipt.entityNo())
                    || !selected.storeNo().equals(receipt.storeNo())
                    || !selected.batchNo().equals(receipt.batchNo())
                    || !selected.bindingNo().equals(receipt.bindingNo())) throw conflict();
            receipt.lines()
                    .forEach(l -> cumulative.merge(l.foodLineNo(), l.qty(), BigDecimal::add));
            if (receipt.operationNo().equals(selected.operationNo())) {
                found = true;
                break;
            }
        }
        if (!found) throw conflict();
        var targets = new LinkedHashMap<Long, ItemTarget>();
        for (var source : selected.sources()) {
            var qty = cumulative.get(source.foodLineNo());
            var main = originalMain.get(source.foodLineNo());
            if (qty == null
                    || main == null
                    || main.signum() <= 0
                    || qty.signum() <= 0
                    || qty.compareTo(main) > 0) throw conflict();
            add(targets, source, qty, main);
        }
        if (targets.isEmpty()) throw conflict();
        return List.copyOf(targets.values());
    }

    /**
     * 到最后一次交接为止，零售还没记到的每一行该记几份。
     *
     * @param ordered 菜品行号 → 点了几份
     * @param most    菜品行号 → 最多记几份
     * @param done    零售订单行 → 已经记了几份；没有的当作零
     * @return 都记到了时为空
     */
    public static List<ItemTarget> unreported(List<CustodyReceiptVO> handovers, Map<String, BigDecimal> ordered,
            Map<String, BigDecimal> most, Map<Long, BigDecimal> done) {
        var selected = handovers.getLast();
        var handed = new HashMap<String, BigDecimal>();
        var sources = new LinkedHashMap<String, CustodySourceLine>();
        for (var receipt : handovers) {
            if (!Objects.equals(selected.bindingNo(), receipt.bindingNo())) throw conflict();
            receipt.lines().forEach(l -> handed.merge(l.foodLineNo(), l.qty(), BigDecimal::add));
            receipt.sources().forEach(s -> sources.put(s.foodLineNo(), s));
        }
        var targets = new LinkedHashMap<Long, ItemTarget>();
        for (var dish : handed.entrySet()) {
            var main = ordered.get(dish.getKey());
            var source = sources.get(dish.getKey());
            if (main == null || source == null || dish.getValue().compareTo(main) > 0) throw conflict();
            var qty = dish.getValue().min(most.get(dish.getKey()));
            if (qty.signum() > 0) add(targets, source, qty, main);
        }
        targets.values().removeIf(target -> target.cumulativeQty()
                .compareTo(done.getOrDefault(target.orderItemId(), BigDecimal.ZERO)) <= 0);
        return List.copyOf(targets.values());
    }

    /**
     * 退过菜的单，剩下的都交接了没有；交接了就给出每个零售行该记几份。交接之后又退的，只记剩下的。
     *
     * @param kept 菜品行号 → 退菜后还要给几份
     * @return 还有没交接的、或者全退光了时为空
     */
    public static List<ItemTarget> rest(
            List<CustodyReceiptVO> handovers, Map<String, BigDecimal> ordered, Map<String, BigDecimal> kept) {
        var handed = new HashMap<String, BigDecimal>();
        var sources = new LinkedHashMap<String, CustodySourceLine>();
        for (var receipt : handovers) {
            receipt.lines().forEach(l -> handed.merge(l.foodLineNo(), l.qty(), BigDecimal::add));
            receipt.sources().forEach(s -> sources.put(s.foodLineNo(), s));
        }
        var targets = new LinkedHashMap<Long, ItemTarget>();
        for (var dish : kept.entrySet()) {
            if (dish.getValue().signum() == 0) continue;
            if (handed.getOrDefault(dish.getKey(), BigDecimal.ZERO).compareTo(dish.getValue()) < 0) return List.of();
            add(targets, sources.get(dish.getKey()), dish.getValue(), ordered.get(dish.getKey()));
        }
        return List.copyOf(targets.values());
    }

    private static void add(Map<Long, ItemTarget> targets, CustodySourceLine source, BigDecimal qty, BigDecimal main) {
        for (var line : source.originalLines()) {
            BigDecimal actual;
            try {
                actual = qty.multiply(line.originalQty()).divide(main, 6, RoundingMode.UNNECESSARY);
            } catch (ArithmeticException precision) {
                throw conflict();
            }
            var target = new ItemTarget(line.orderItemId(), line.sourceComponentRef(), actual.stripTrailingZeros(),
                    line.unit());
            if (targets.putIfAbsent(line.orderItemId(), target) != null) throw conflict();
        }
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }
}

package ai.neargo.shop.food.service.support;

import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 这桌的菜厨房做完了没有。放台、取消开台、付清后转待清用同一个判断；菜赠送了也照算。 */
public final class UnfinishedDishes {
    private static final Set<String> DONE = Set.of("SERVED", "VOIDED");

    private final CheckMapper checks;
    private final FoodIndustryOperationsMapper industry;
    private final ReturnItemMapper returns;
    private final LinePortions portions;
    private final OrderExceptionRecords exceptions;

    public UnfinishedDishes(CheckMapper checks, FoodIndustryOperationsMapper industry, ReturnItemMapper returns,
            LinePortions portions, OrderExceptionRecords exceptions) {
        this.checks = checks;
        this.industry = industry;
        this.returns = returns;
        this.portions = portions;
        this.exceptions = exceptions;
    }

    public boolean any(FnbCheck check) {
        return any(check.getEntityNo(), check.getStoreNo(), check.getCheckNo());
    }

    /**
     * 这桌还有没有没上的菜。一道菜分给几桌时厨房不分哪份是谁的：自己那几份都退了就不等，否则等整道做完。
     * 受理了还没进厨房的也要等；退光的、店员确认不走厨房的不等。
     */
    public boolean any(String entity, String store, String number) {
        var rows = checks.currentLines(entity, store, number);
        if (rows.isEmpty()) return false;
        var split = portions.load(entity, rows.stream().map(CheckMapper.LineRow::batchNo).distinct().toList());
        var dishes = rows.stream().filter(row -> {
            var own = split.dish(row.foodLineNo()).stream().filter(p -> number.equals(p.checkNo())).toList();
            return own.isEmpty() || own.stream().anyMatch(p -> p.kept().signum() > 0);
        }).toList();
        var sent = new HashSet<String>();
        for (var task : industry.kitchenTasks(entity, dishes.stream().map(CheckMapper.LineRow::foodLineNo).toList())) {
            if (!DONE.contains(task.text("status"))) return true;
            sent.add(task.text("food_line_no"));
        }
        List<CheckMapper.LineRow> unsent = dishes.stream()
                .filter(row -> !sent.contains(row.foodLineNo()) && "ACCEPTED".equals(row.batchStatus())).toList();
        Set<String> returned = UncookedReturns.fully(returns, entity, unsent.stream()
                .collect(Collectors.toMap(CheckMapper.LineRow::foodLineNo, CheckMapper.LineRow::qty, BigDecimal::max)));
        return unsent.stream().filter(row -> !returned.contains(row.foodLineNo()))
                .map(CheckMapper.LineRow::batchNo).distinct()
                .anyMatch(batch -> !exceptions.notCooking(entity, store, batch));
    }
}

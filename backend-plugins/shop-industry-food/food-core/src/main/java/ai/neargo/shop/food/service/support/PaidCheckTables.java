package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 付清之后的桌：帐单已关，桌子等这桌的菜都上完或退完才转待清（TDD-餐饮付清后等菜上完再清台）。
 * 最后一道做完时由厨房一侧调 {@link #dishEnded}，漏掉的由清台补做扫描按 {@link #releasable} 补。
 */
public final class PaidCheckTables {
    private static final String CLOSED = "CLOSED";
    private static final Set<String> DONE = Set.of("SERVED", "VOIDED");

    private final CheckMapper checks;
    private final OrderLineMapper lines;
    private final FoodIndustryOperationsMapper industry;
    private final ReturnItemMapper returns;
    private final LinePortions portions;
    private final OrderExceptionRecords exceptions;
    private final TableOccupancyOperations tables;

    public PaidCheckTables(CheckMapper checks, OrderLineMapper lines, FoodIndustryOperationsMapper industry,
            ReturnItemMapper returns, LinePortions portions, OrderExceptionRecords exceptions,
            TableOccupancyOperations tables) {
        this.checks = checks;
        this.lines = lines;
        this.industry = industry;
        this.returns = returns;
        this.portions = portions;
        this.exceptions = exceptions;
        this.tables = tables;
    }

    /** 付清关掉的帐单。作废、并走的不是这个状态；放了台的不用再等。 */
    public static boolean paid(FnbCheck check) {
        return CLOSED.equals(check.getStatus()) && "OPEN".equals(check.getServiceState());
    }

    /** 付清了、客人还坐着：轮次照样能看、能叫起。 */
    public boolean seated(FnbCheck check) {
        return paid(check) && !tables.active(check.getEntityNo(), check.getCheckNo()).isEmpty();
    }

    /** 占着的桌能不能转待清：还开着的不能；付清的要等菜上完；作废、并走、已放台的马上能。 */
    public boolean releasable(FnbCheck check) {
        if (CheckSettlementState.live(check.getStatus()) && "OPEN".equals(check.getServiceState())) return false;
        return !paid(check) || !waiting(check);
    }

    /** 这批里有菜上完或退完：它归的帐单付清了、又没有别的菜在等，桌子当场转待清。 */
    public void dishEnded(String entity, String batchNo) {
        DataScopeContext.executeWithoutScope(() -> {
            lines.owners(entity, batchNo).stream().map(OrderLineMapper.DishOwner::checkNo).filter(Objects::nonNull)
                    .distinct().forEach(number -> {
                var check = checks.selectOne(Wrappers.<FnbCheck>lambdaQuery()
                        .eq(FnbCheck::getEntityNo, entity)
                        .eq(FnbCheck::getCheckNo, number));
                if (check != null && paid(check) && !waiting(check))
                    tables.endClosed(entity, check.getStoreNo(), number);
            });
            return null;
        });
    }

    /**
     * 这桌还有没有没上的菜。一道菜分给几桌时厨房不分哪份是谁的：自己那几份都退了就不等，否则等整道做完。
     * 受理了还没进厨房的也要等；退光的、店员确认不走厨房的不等。
     */
    private boolean waiting(FnbCheck check) {
        String entity = check.getEntityNo(), number = check.getCheckNo();
        var rows = checks.currentLines(entity, check.getStoreNo(), number);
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
                .anyMatch(batch -> !exceptions.notCooking(entity, check.getStoreNo(), batch));
    }
}

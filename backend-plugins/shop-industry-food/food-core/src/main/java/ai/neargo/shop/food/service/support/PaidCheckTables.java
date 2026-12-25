package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.Objects;

/**
 * 付清之后的桌：帐单已关，桌子等这桌的菜都上完或退完才转待清（TDD-餐饮付清后等菜上完再清台）。
 * 最后一道做完时由厨房一侧调 {@link #dishEnded}，漏掉的由清台补做扫描按 {@link #releasable} 补。
 */
public final class PaidCheckTables {
    private static final String CLOSED = "CLOSED";

    private final CheckMapper checks;
    private final OrderLineMapper lines;
    private final UnfinishedDishes unfinished;
    private final TableOccupancyOperations tables;

    public PaidCheckTables(CheckMapper checks, OrderLineMapper lines, UnfinishedDishes unfinished,
            TableOccupancyOperations tables) {
        this.checks = checks;
        this.lines = lines;
        this.unfinished = unfinished;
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
        return !paid(check) || !unfinished.any(check);
    }

    /** 这批里有菜上完或退完：它归的帐单付清了、又没有别的菜在等，桌子当场转待清。 */
    public void dishEnded(String entity, String batchNo) {
        DataScopeContext.executeWithoutScope(() -> {
            lines.owners(entity, batchNo).stream().map(OrderLineMapper.DishOwner::checkNo).filter(Objects::nonNull)
                    .distinct().forEach(number -> {
                var check = checks.selectOne(Wrappers.<FnbCheck>lambdaQuery()
                        .eq(FnbCheck::getEntityNo, entity)
                        .eq(FnbCheck::getCheckNo, number));
                if (check != null && paid(check) && !unfinished.any(check))
                    tables.endClosed(entity, check.getStoreNo(), number);
            });
            return null;
        });
    }
}

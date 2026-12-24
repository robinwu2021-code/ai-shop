package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.food.dto.ProductionContracts.ConsumptionVO;
import ai.neargo.shop.food.entity.FnbKitchenEvent;
import ai.neargo.shop.food.entity.FnbKitchenTask;
import ai.neargo.shop.food.entity.FnbLineGift;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.service.ProductionConsumptionService;
import ai.neargo.shop.food.service.support.GiftCosts;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 赠菜成本：一道菜 3 份、赠 1 份，每份实扣 200 */
class GiftCostsTest {
    /** 分几次开工、各做几份；{@code cancelled} 是没开工就作废的份数 */
    private static GiftCosts.Cost cost(int cancelled, String status, int... started) {
        var line = new FnbOrderLine();
        line.setQty(BigDecimal.valueOf(3));
        var lines = mock(OrderLineMapper.class);
        when(lines.selectOne(any())).thenReturn(line);
        var task = new FnbKitchenTask();
        task.setTaskNo("T1");
        task.setQty(BigDecimal.valueOf(3));
        task.setVoidQty(BigDecimal.valueOf(cancelled));
        var tasks = mock(KitchenTaskMapper.class);
        when(tasks.selectList(any())).thenReturn(List.of(task));
        var service = mock(ProductionConsumptionService.class);
        var events = new ArrayList<FnbKitchenEvent>();
        for (int qty : started) {
            var event = new FnbKitchenEvent();
            event.setTaskNo("T1");
            event.setEventNo("E" + events.size());
            event.setQty(BigDecimal.valueOf(qty));
            events.add(event);
            var used = mock(ConsumptionVO.class);
            when(used.status()).thenReturn(status);
            when(used.totalCostMinor()).thenReturn(200L * qty);
            when(used.costCurrency()).thenReturn("TWD");
            when(service.get(any(), any(), any(), eq(event.getEventNo()))).thenReturn(used);
        }
        var history = mock(KitchenEventMapper.class);
        when(history.selectList(any())).thenReturn(events);
        var gift = new FnbLineGift();
        gift.setFoodLineNo("L1");
        gift.setQty(BigDecimal.ONE);
        return new GiftCosts(lines, tasks, history, () -> service).of("E", "S", "U", gift);
    }

    @Test void theCostIsKnownOnlyWhenTheWholeDishWasDeducted() {
        var known = new GiftCosts.Cost(200, "TWD");
        assertThat(cost(0, "CONFIRMED", 3)).isEqualTo(known);
        assertThat(cost(0, "CONFIRMED", 1, 2)).as("分两次开工").isEqualTo(known);
        assertThat(cost(1, "CONFIRMED", 2)).as("一份没做就作废，其余做完了").isEqualTo(known);
        assertThat(cost(0, "CONFIRMED", 1)).as("只开工一份，不推算").isNull();
        assertThat(cost(0, "PREPARED", 3)).as("库存还没扣完").isNull();
        assertThat(cost(0, "CONFIRMED")).as("没开工").isNull();
    }
}

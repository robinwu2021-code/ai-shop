package ai.neargo.shop.food.service.support;

import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;

/** 这桌的菜厨房做完了没有：每个任务都上了或退了才算完。放台、取消开台用同一个判断，菜赠送了也照算。 */
public final class UnfinishedDishes {
    private final FoodBusinessOperationsMapper orders;
    private final FoodIndustryOperationsMapper kitchen;

    public UnfinishedDishes(FoodBusinessOperationsMapper orders, FoodIndustryOperationsMapper kitchen) {
        this.orders = orders;
        this.kitchen = kitchen;
    }

    public boolean any(String entity, String store, String check) {
        return orders.checkCollaborationSelectOrderLine3(entity, store, check).stream()
                .anyMatch(line -> kitchen.checkCollaborationCountKitchenTask(entity, line.text("food_line_no")) > 0);
    }
}

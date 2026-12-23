package ai.neargo.shop.food.service;

import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Command;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Delivery;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Party;

/** Original cart authority; downstream callers cannot supply recipe material quantities. */
public interface DiningOrderAuthorityService {
    Party party(Command command);

    Delivery delivery(Command command);

    Plan demandPlan(Command command, String orderNo, String subOrderNo);

    /**
     * 不建零售单的批次自己占库存用的清单：没配方又不记库存的菜不在里面；一道都不用占时为空。
     * 给零售的那份（{@link #demandPlan}）仍列全，零售会核对每道菜都在。
     */
    default Plan ownPlan(Command command, String batchNo) {
        return demandPlan(command, batchNo, batchNo);
    }

    /** 哪几道菜用到这些库存物料，给缺货提示用；对不上时为空串 */
    default String dishesUsing(Command command, java.util.Collection<String> itemRefs) {
        return "";
    }
}

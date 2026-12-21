package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.PrintFactVO;

/**
 * 餐饮接打印中心（TDD-餐饮点餐事件与旁路 P2a）：出品单、加菜单、结帐单由事件自动冻结，预结单由店员手动要。
 * 只在嵌入部署、开了打印中心时有实现。
 */
public interface FoodPrintService {
    /** 冻结这桌正在收款的那张结帐单的预结单；同一张结帐单重复要回同一张。没有正在收款的结帐单时冲突。 */
    PrintFactVO preBill(String entityNo, String storeNo, String checkNo);
}

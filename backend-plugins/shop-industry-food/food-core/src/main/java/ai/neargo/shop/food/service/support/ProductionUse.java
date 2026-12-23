package ai.neargo.shop.food.service.support;

import ai.neargo.shop.spi.inventory.InventoryProductionPort.Command;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 一次制作按配方该扣的料：每次由厨房事件与批次冻结内容推算，不落库；实扣与成本只看库存服务的生产操作。
 *
 * @param status      PREPARED 要扣、NOT_REQUIRED 这道工序不扣、BLOCKED 推不出该扣什么
 * @param requestHash 推算内容的摘要，同一事件每次都应相同
 * @param command     给库存服务的命令；不用扣时为空
 * @param blockReason 推不出时的原因
 */
public record ProductionUse(
        String entityNo,
        String storeNo,
        String eventNo,
        String purpose,
        String status,
        String requestHash,
        Command command,
        String blockReason,
        LocalDate businessDate,
        LocalDateTime occurredAt,
        List<Item> items) {
    public record Item(
            int lineNo,
            String componentPath,
            String itemRef,
            BigDecimal theoryQty,
            String unit,
            String recipeRevisionNo) {}

    public ProductionUse {
        items = List.copyOf(items);
    }
}

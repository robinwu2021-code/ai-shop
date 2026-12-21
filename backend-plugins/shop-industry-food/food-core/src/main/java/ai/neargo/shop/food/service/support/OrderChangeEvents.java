package ai.neargo.shop.food.service.support;

import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.spi.DiningOrderChanged;
import java.util.List;

/**
 * 改单的「批次变了」事件（{@code DINING_ORDER_CHANGED}）。员工申请、撤回、顾客申请、审批通过都发，
 * 在写退菜单的同一个事务里，按批次的流键保证同一批次按顺序。没装配发布器时不发。
 */
public final class OrderChangeEvents {
    private OrderChangeEvents() { }

    public static void publish(OutboxPublisher outbox, FnbReturn source, String action, String change,
            long version, List<String> foodLines) {
        if (outbox == null) return;
        outbox.publish(new DiningOrderChanged(source.getEntityNo(), source.getStoreNo(), source.getCheckNo(),
                        source.getBatchNo(), change, action, version, foodLines),
                new PublishOptions("FOOD:BATCH:" + source.getBatchNo(), 1));
    }
}

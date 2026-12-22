package ai.neargo.shop.trade.order.service;

import ai.neargo.shop.trade.order.command.OrderActor;

/** 买家确认收货。 */
public interface OrderReceiptService {
    /** 整单确认收货；已完成的重复点为空操作。 */
    void confirmCurrent(String subOrderNo, OrderActor actor);
}

package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.spi.trade.StatusNote;

/**
 * 待付款的单为什么关掉，以及支付单、订单两条操作纪录各写什么。
 *
 * @param reason     记进取消原因、随取消事件发出的那句
 * @param operatorNo 主动取消的店员；到点关单、对账关单、顾客取消为空
 */
record CloseCause(String reason, String operatorNo, StatusNote paymentNote, StatusNote orderNote) {

    static final CloseCause TIMED_OUT = system(OrderLogAction.PAYMENT_TIMED_OUT, OrderLogAction.ORDER_CLOSED_TIMED_OUT);
    static final CloseCause NOT_FOUND_IN_CHANNEL =
            system(OrderLogAction.PAYMENT_CLOSED_NOT_FOUND, OrderLogAction.ORDER_CLOSED_NOT_FOUND);

    private static CloseCause system(OrderLogAction payment, OrderLogAction order) {
        return new CloseCause(payment.note().label(), null, payment.note(), order.note());
    }

    /** 调用方自己带原因来的 */
    static CloseCause of(String reason) {
        return new CloseCause(reason, null, OrderLogAction.PAYMENT_CLOSED.note(reason),
                OrderLogAction.ORDER_CLOSED.note(reason));
    }

    static CloseCause byStaff(String reason, String operatorNo) {
        return new CloseCause(reason, operatorNo, OrderLogAction.PAYMENT_CLOSED.note(reason),
                OrderLogAction.ORDER_CANCELLED_BY_STAFF.note(reason));
    }
}

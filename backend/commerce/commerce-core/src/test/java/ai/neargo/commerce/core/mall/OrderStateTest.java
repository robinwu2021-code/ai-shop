package ai.neargo.commerce.core.mall;

import static org.junit.jupiter.api.Assertions.*;

import ai.neargo.commerce.api.mall.*;

import org.junit.jupiter.api.Test;

class OrderStateTest {
    @Test
    void projectsSeparatePaymentDeliveryAndRefundAxes() {
        assertEquals(
                OrderStatus.AWAITING_PAYMENT,
                OrderState.parse("UNPAID", "PENDING", "NONE").status());
        assertEquals(
                OrderStatus.PENDING_INVENTORY,
                OrderState.parse("UNPAID", "WAIT_INVENTORY", "NONE").status());
        assertEquals(
                OrderStatus.CANCEL_PENDING,
                OrderState.parse("CANCEL_PENDING", "PENDING", "NONE").status());
        assertEquals(
                OrderStatus.PAYMENT_UNKNOWN,
                OrderState.parse("PAYMENT_UNKNOWN", "PENDING", "NONE").status());
        assertEquals(OrderStatus.PAID, OrderState.parse("PAID", "PENDING", "NONE").status());
        assertEquals(
                OrderStatus.FULFILLING, OrderState.parse("PAID", "PROCESSING", "NONE").status());
        assertEquals(OrderStatus.COMPLETED, OrderState.parse("PAID", "COMPLETED", "NONE").status());
        assertEquals(
                OrderStatus.REFUNDING, OrderState.parse("PAID", "COMPLETED", "REFUNDING").status());
        assertEquals(
                OrderStatus.REFUNDED, OrderState.parse("PAID", "COMPLETED", "REFUNDED").status());
        assertEquals(
                OrderStatus.PARTIALLY_REFUNDED,
                OrderState.parse("PAID", "PENDING", "PARTIAL").status());
        assertEquals(OrderStatus.CLOSED, OrderState.parse("CLOSED", "PENDING", "NONE").status());
    }

    @Test
    void impossibleOrUnknownAxesFailClosed() {
        for (var axes :
                new String[][] {
                    {"UNPAID", "COMPLETED", "NONE"},
                    {"PAID", "WAIT_INVENTORY", "NONE"},
                    {"CLOSED", "COMPLETED", "NONE"},
                    {"UNPAID", "PENDING", "REFUNDED"},
                    {"CLOSED", "PENDING", "PARTIAL"},
                    {"invented", "PENDING", "NONE"},
                    {"UNPAID", "AWAITING_PAYMENT", "NONE"}
                })
            assertEquals(
                    "INVALID_ORDER_STATE",
                    assertThrows(
                                    MallException.class,
                                    () -> OrderState.parse(axes[0], axes[1], axes[2]))
                            .code());
    }

    /** TW P0 K5 three-axis mapping (MallOrderStatusMapper); refunds never change the plan view. */
    @Test
    void mapsAxesToTheStorePlanOrderStatus() {
        for (var row :
                new String[][] {
                    {"PAID", "COMPLETED", "COMPLETED"},
                    {"PAID", "PENDING", "FULFILLING"},
                    {"PAID", "PROCESSING", "FULFILLING"},
                    {"PAID", "PARTIAL", "FULFILLING"},
                    {"UNPAID", "PENDING", "PENDING_PAYMENT"},
                    {"PAYING", "PENDING", "PENDING_PAYMENT"},
                    {"PAYMENT_UNKNOWN", "PENDING", "PENDING_PAYMENT"},
                    {"CANCEL_PENDING", "PENDING", "PENDING_PAYMENT"},
                    {"PAID", "FAILED", "FAILED"},
                    {"CLOSED", "PENDING", "CLOSED"}
                })
            assertEquals(row[2], MallOrderStatusMapper.map(row[0], row[1]), row[0] + "+" + row[1]);
        for (var bad : new String[][] {{"PAID", "WAIT_INVENTORY"}, {"invented", "PENDING"}, {null, "PENDING"}})
            assertEquals(
                    "INVALID_ORDER_STATE",
                    assertThrows(MallException.class, () -> MallOrderStatusMapper.map(bad[0], bad[1])).code());
    }
}

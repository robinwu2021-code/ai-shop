package ai.neargo.shop.food.dto;

import java.util.List;

/**
 * dueMinor sums unpaid orders plus the table fees (service charge etc.) due at checkout;
 * allPaid needs at least one order.
 */
public record CheckTenderVO(String checkNo, String currency, long dueMinor, long paidMinor, boolean allPaid,
        List<Order> orders) {
    public CheckTenderVO { orders = List.copyOf(orders); }

    public record Order(String batchNo, String orderNo, String subOrderNo, String status, String currency,
            long dueMinor) { }
}

package ai.neargo.commerce.core.mall;

import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.commerce.core.mall.OrderState.Fulfillment;
import ai.neargo.commerce.core.mall.OrderState.Payment;

/**
 * Persisted payment/fulfillment axes → the single status the store-plan App flow shows (TW P0 K5).
 * The refund axis is not part of this view: a refunded plan still reads COMPLETED here and the
 * refund appears on the order detail.
 *
 * <ul>
 *   <li>PAID ∧ COMPLETED → {@code COMPLETED}
 *   <li>PAID ∧ (PENDING | PROCESSING | PARTIAL) → {@code FULFILLING} (App polls; recovery finishes)
 *   <li>UNPAID | PAYING | PAYMENT_UNKNOWN → {@code PENDING_PAYMENT}
 *   <li>PAID ∧ FAILED → {@code FAILED}
 *   <li>CLOSED → {@code CLOSED}
 *   <li>CANCEL_PENDING → {@code PENDING_PAYMENT}: not closed yet, a late payment may still land
 * </ul>
 */
public final class MallOrderStatusMapper {
    public static final String COMPLETED = "COMPLETED";
    public static final String FULFILLING = "FULFILLING";
    public static final String PENDING_PAYMENT = "PENDING_PAYMENT";
    public static final String FAILED = "FAILED";
    public static final String CLOSED = "CLOSED";

    private MallOrderStatusMapper() {}

    public static String map(Payment payment, Fulfillment fulfillment) {
        if (payment == null || fulfillment == null) throw new MallException("INVALID_ORDER_STATE");
        return switch (payment) {
            case UNPAID, PAYING, PAYMENT_UNKNOWN, CANCEL_PENDING -> PENDING_PAYMENT;
            case CLOSED -> CLOSED;
            case PAID ->
                    switch (fulfillment) {
                        case COMPLETED -> COMPLETED;
                        case PENDING, PROCESSING, PARTIAL -> FULFILLING;
                        case FAILED -> FAILED;
                        case WAIT_INVENTORY -> throw new MallException("INVALID_ORDER_STATE");
                    };
        };
    }

    /** Same mapping over the wire names a {@code MallOrderDetailView.Summary} carries. */
    public static String map(String payment, String fulfillment) {
        try {
            return map(Payment.valueOf(payment), Fulfillment.valueOf(fulfillment));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new MallException("INVALID_ORDER_STATE");
        }
    }
}

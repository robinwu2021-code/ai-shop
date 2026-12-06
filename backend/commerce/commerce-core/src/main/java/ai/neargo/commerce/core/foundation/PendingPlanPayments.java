package ai.neargo.commerce.core.foundation;

import ai.neargo.commerce.api.common.StoreRef;

/**
 * Whether a store has a placed mall order still awaiting payment (TW P0 K5 {@code
 * PENDING_PAYMENT}). Only consulted for stores in SETUP, which may buy nothing but plan SKUs.
 */
@FunctionalInterface
public interface PendingPlanPayments {
    PendingPlanPayments NONE = (store, now) -> false;

    boolean awaitingPayment(StoreRef store, long now);
}

package ai.neargo.shop.commerce.channel.uber;

import ai.neargo.shop.spi.commerce.ChannelOrderGateway.PaymentState;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.Query;
import ai.neargo.shop.spi.commerce.ChannelOrderGateway.Totals;

/**
 * Uber V2 charges describe merchant remittances only. The deployment must separately attest the customer's
 * invoice and payment state before importing an Uber-delivered order. This grants no local funds authority.
 */
@FunctionalInterface
public interface UberOrderPaymentEvidence {
    /**
     * Resolve original TWD facts for this exact authorized store and order, bound to
     * PricingSnapshotHash.of(payment.charges). Return no proof if absent, stale or ambiguous.
     */
    Proof resolve(Query scope, String chargesHash);

    /** A platform payment needs the original payment reference, never the order or webhook id. */
    record Proof(PaymentState state, String paymentRef, Totals totals) {}
}

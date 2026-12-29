package ai.neargo.shop.spi.commerce;

/**
 * Optional post-acceptance action for the original business owner. The caller must persist the
 * approved intent before sending once and reconcile an unknown result via readOrder. A channel
 * confirmation neither cancels local fulfillment nor authorizes a refund.
 */
public interface ChannelOrderCancellationGateway extends ChannelOrderGateway {
    DecisionStatus cancel(Query scope, String acceptanceOperationNo, String reasonCode);
}

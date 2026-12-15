package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.starter.http.MallHttpEnvelopePort;
import ai.neargo.shop.common.ApiResult;

/**
 * New mall endpoints retain the host envelope while preserving explicit machine-readable reasons.
 */
final class ShopMallEnvelope implements MallHttpEnvelopePort {
    public Object success(Object data) {
        return ApiResult.ok(data);
    }

    public Failure failure(String reason) {
        int status =
                switch (reason) {
                    case "FORBIDDEN" -> 403;
                    case "NOT_FOUND" -> 404;
                    case "MALL_WRITER_DRAINING", "FULFILLMENT_UNAVAILABLE",
                                    "PAYER_BINDING_UNPROVEN",
                                    "SOURCE_MANAGEMENT_UNAVAILABLE",
                                    "CHECKOUT_UNAVAILABLE",
                                    "PAYMENT_UNAVAILABLE",
                                    "REFUND_UNAVAILABLE",
                                    "DEPLOYMENT_UNAVAILABLE",
                                    "CHECK_UNAVAILABLE" ->
                            503;
                    case "MALL_WRITER_CHANGED", "VERSION_CONFLICT",
                                    "QUOTE_EXPIRED",
                                    "QUOTE_USED",
                                    "IDEMPOTENCY_CONFLICT",
                                    "DIGITAL_CHANGE_PENDING",
                                    "PLAN_ALREADY_CONFIRMED" ->
                            409;
                    default -> 400;
                };
        return new Failure(status, ApiResult.error(10000 + status, reason));
    }
}

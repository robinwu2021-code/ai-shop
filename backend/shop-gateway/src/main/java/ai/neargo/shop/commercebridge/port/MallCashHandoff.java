package ai.neargo.shop.commercebridge.port;

import java.util.function.BooleanSupplier;

/** True only when the original cash handoff may be acknowledged. */
@FunctionalInterface
public interface MallCashHandoff {
    boolean deliver(
            String tenantNo,
            String orderNo,
            String paymentNo,
            String refundNo,
            BooleanSupplier embedded);
}

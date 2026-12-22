package ai.neargo.shop.paybridge;

import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.spi.entitlement.EntitlementUsePort.HoldView;
import ai.neargo.shop.spi.entitlement.EntitlementUsePort.UseCommand;
import ai.neargo.shop.trade.dto.OrderEntitlementUseView;

/** Application orchestration only; public callers must first resolve session and merchant scope. */
public interface EntitlementOrderCoordinator {
    OrderEntitlementUseView stage(EntitlementContext context, UseCommand command);
    HoldView prepare(EntitlementContext context, UseCommand command);
    HoldView recover(EntitlementContext context, String entityNo, String operationNo);
}

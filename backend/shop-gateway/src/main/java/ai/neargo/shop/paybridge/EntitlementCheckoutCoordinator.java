package ai.neargo.shop.paybridge;

import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.trade.dto.AuthorizationCommand;
import ai.neargo.shop.trade.dto.AuthorizationView;

public interface EntitlementCheckoutCoordinator {
    AuthorizationView confirm(EntitlementContext context, String orderNo, AuthorizationCommand command);
}

package ai.neargo.shop.trade.service;

import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.trade.dto.AuthorizationCommand;
import ai.neargo.shop.trade.dto.AuthorizationView;
import ai.neargo.shop.trade.dto.OrderCouponSelection;
import ai.neargo.shop.trade.dto.OrderEntitlementUseView;

public interface EntitlementOrderQuoteService {
    record Prepared(AuthorizationView authorization, OrderEntitlementUseView use) { }
    OrderCouponSelection selection(String tenantNo, String userNo, String orderNo, String quoteRef);
    Prepared authorizeAndStage(EntitlementContext context, String orderNo, AuthorizationCommand command);
}

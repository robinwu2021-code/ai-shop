package ai.neargo.shop.trade.service;

import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.spi.entitlement.EntitlementUseFactsPort.UseFact;
import ai.neargo.shop.spi.entitlement.EntitlementUsePort.HoldView;
import ai.neargo.shop.spi.entitlement.EntitlementUseSourcePort.UseSourceFact;
import ai.neargo.shop.spi.entitlement.SourceRef;
import ai.neargo.shop.trade.dto.ServiceOrderSnapshot;
import ai.neargo.shop.trade.dto.ServiceUseSubmit;
import java.util.List;

public interface EntitlementServiceOrderService {
    ServiceOrderSnapshot requireMerchant(EntitlementContext context, String entityNo, String storeNo, String no);
    ServiceOrderSnapshot requireMerchant(EntitlementContext context, String entityNo, String no);
    List<ServiceOrderSnapshot> pending(String tenantNo, String userNo, int size);
    ServiceOrderSnapshot mine(String tenantNo, String userNo, String no);
    ServiceOrderSnapshot findOperation(String tenantNo, String entityNo, String operationNo);
    UseSourceFact source(EntitlementContext context, SourceRef source);
    ServiceOrderSnapshot stage(EntitlementContext context, String entityNo, String storeNo, ServiceUseSubmit command);
    ServiceOrderSnapshot accept(EntitlementContext context, String entityNo, UseFact fact);
    ServiceOrderSnapshot cancel(EntitlementContext context, String entityNo, String storeNo, String no, String reason);
    void acknowledge(EntitlementContext context, String entityNo, HoldView result);
}

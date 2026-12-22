package ai.neargo.shop.payclient;

import ai.neargo.shop.pay.entitlement.dto.CatalogScope;
import ai.neargo.shop.pay.entitlement.dto.LifecycleViews.FreezeCommand;
import ai.neargo.shop.pay.entitlement.dto.LifecycleViews.FreezeView;

/** Operator lifecycle access keeps financial and original hold behavior in pay in either deployment mode. */
public interface EntitlementLifecycleAppService {
    FreezeView freeze(CatalogScope scope,String no,FreezeCommand command,String key);
    FreezeView state(CatalogScope scope,String no);
}

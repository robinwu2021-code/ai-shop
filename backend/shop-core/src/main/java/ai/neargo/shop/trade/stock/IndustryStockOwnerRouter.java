package ai.neargo.shop.trade.stock;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Select only from a persisted original owner; adapters are objects, never competing global beans.
 * 餐饮自带库存账已退役（TDD-餐饮自带库存账退役），唯一的执行方是独立库存服务。
 */
@Component
public final class IndustryStockOwnerRouter {
    private final ObjectProvider<InventoryDemandPlanPort> legacy;
    public IndustryStockOwnerRouter(ObjectProvider<InventoryDemandPlanPort> legacy) {
        this.legacy=legacy;
    }
    public String newOwner(String verifiedSource){return IndustryStockOwnerPolicy.newOwner(verifiedSource);}
    public InventoryDemandPlanPort exact(String owner,InventoryDemandPlanPort.Plan plan,int protocol) {
        IndustryStockOwnerPolicy.frozenOwner(owner,"INDUSTRY_INVENTORY_V2");
        if(plan.branches().stream().flatMap(b->b.leaves().stream()).anyMatch(l->l.sourceSkuNo()!=null))throw unsupported();
        var providers=legacy.orderedStream().limit(2).toList();if(providers.size()!=1)throw unsupported();return providers.getFirst();
    }
    private static BizException unsupported(){return BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);}
}

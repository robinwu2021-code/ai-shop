package ai.neargo.shop.invbridge;

import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.trade.IndustryDemandPlanSourcePort;
import ai.neargo.shop.spi.trade.IndustryDemandPlanSourcePort.Source;
import ai.neargo.shop.trade.stock.IndustryStockOwnerRouter;
import org.springframework.stereotype.Component;

/**
 * 按需求计划占库存的行业先付单（餐饮配方菜占的是原料）。库存服务「按单号分配 / 释放」只认整件预留、不认计划，
 * 所以付清与关单要在这里按单号找回冻结的计划，再按计划去做（TDD-餐饮先付扣原料）。
 */
@Component
@ConditionalOnInventoryService
public class IndustryDemandPlans {
    private static final int PREPAY_LIFECYCLE = 2;

    private final IndustryDemandPlanSourcePort sources;
    private final IndustryStockOwnerRouter owners;

    public IndustryDemandPlans(IndustryDemandPlanSourcePort sources, IndustryStockOwnerRouter owners) {
        this.sources = sources;
        this.owners = owners;
    }

    /** 这张单有没有按计划占库存 */
    public boolean planned(String orderNo) {
        return sources.prepaid(orderNo) != null;
    }

    /** 付清：计划转为已付分配。不是计划单回 false，由调用方照旧按单号办 */
    public boolean allocatePaid(String orderNo) {
        var found = sources.prepaid(orderNo);
        if (found == null) return false;
        var receipt = port(found).allocatePaid(found.plan().scope());
        if (receipt == null || !found.plan().planHash().equals(receipt.planHash())
                || !"ALLOCATED".equals(receipt.status())) {
            throw new IllegalStateException("PREPAY_DEMAND_PLAN_NOT_ALLOCATED");
        }
        return true;
    }

    /** 没付款就关掉：撤回计划，占着的原料全部放回。同一张单重投是同一次操作 */
    public boolean withdraw(String orderNo) {
        var found = sources.prepaid(orderNo);
        if (found == null) return false;
        port(found).withdraw(found.plan(), "PREPAY_CLOSE:" + orderNo, PREPAY_LIFECYCLE);
        return true;
    }

    private InventoryDemandPlanPort port(Source found) {
        return owners.exact(found.owner(), found.plan(), PREPAY_LIFECYCLE);
    }
}

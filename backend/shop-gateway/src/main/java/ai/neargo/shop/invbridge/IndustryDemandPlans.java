package ai.neargo.shop.invbridge;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import ai.neargo.shop.trade.stock.IndustryStockOwnerRouter;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 按需求计划占库存的行业先付单（餐饮配方菜占的是原料）。库存服务「按单号分配 / 释放」只认整件预留、不认计划，
 * 所以付清与关单要在这里按单号找回冻结的计划，再按计划去做（TDD-餐饮先付扣原料）。
 */
@Component
@ConditionalOnInventoryService
public class IndustryDemandPlans {
    private static final String TENANT = "MAIN";
    private static final int PREPAY_LIFECYCLE = 2;

    private final IndustryOrderSourceMapper sources;
    private final IndustryStockOwnerRouter owners;
    private final ObjectMapper json;

    public IndustryDemandPlans(IndustryOrderSourceMapper sources, IndustryStockOwnerRouter owners, ObjectMapper json) {
        this.sources = sources;
        this.owners = owners;
        this.json = json;
    }

    /** 这张单有没有按计划占库存 */
    public boolean planned(String orderNo) {
        return find(orderNo) != null;
    }

    /** 付清：计划转为已付分配。不是计划单回 false，由调用方照旧按单号办 */
    public boolean allocatePaid(String orderNo) {
        var found = find(orderNo);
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
        var found = find(orderNo);
        if (found == null) return false;
        port(found).withdraw(found.plan(), "PREPAY_CLOSE:" + orderNo, PREPAY_LIFECYCLE);
        return true;
    }

    private record Found(String owner, Plan plan) {}

    private InventoryDemandPlanPort port(Found found) {
        return owners.exact(found.owner(), found.plan(), PREPAY_LIFECYCLE);
    }

    private Found find(String orderNo) {
        var row = DataScopeContext.executeWithoutScope(() -> sources.selectOne(
                Wrappers.<OrdIndustryOrderSource>lambdaQuery()
                        // 零售每笔付清、关单也会来问一次，带上主体才用得到唯一键
                        .eq(OrdIndustryOrderSource::getTenantNo, TENANT)
                        .eq(OrdIndustryOrderSource::getOrderNo, orderNo)
                        .eq(OrdIndustryOrderSource::getOrderMode, "PREPAY")
                        .isNotNull(OrdIndustryOrderSource::getDemandPlanSnapshot)));
        if (row == null || row.getDemandPlanSnapshot() == null) return null;
        var plan = InventoryDemandPlanFacts.validate(json.readValue(row.getDemandPlanSnapshot(), Plan.class));
        if (!plan.planHash().equals(row.getDemandPlanHash()) || !orderNo.equals(plan.scope().externalRef())) {
            throw new IllegalStateException("PREPAY_DEMAND_PLAN_INVALID");
        }
        return new Found(row.getInventoryOwner(), plan);
    }
}

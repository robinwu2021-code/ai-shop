package ai.neargo.shop.trade.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan;
import ai.neargo.shop.spi.trade.IndustryDemandPlanSourcePort;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class IndustryDemandPlanSourcePortImpl implements IndustryDemandPlanSourcePort {
    private static final String TENANT = "MAIN";

    private final IndustryOrderSourceMapper sources;
    private final ObjectMapper json;

    public IndustryDemandPlanSourcePortImpl(IndustryOrderSourceMapper sources, ObjectMapper json) {
        this.sources = sources;
        this.json = json;
    }

    @Override
    public Source prepaid(String orderNo) {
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
        return new Source(row.getInventoryOwner(), plan);
    }
}

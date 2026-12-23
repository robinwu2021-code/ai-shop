package ai.neargo.shop.trade.stock;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.product.StockPort.SkuQty;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.order.entity.OrdCreateIntent;
import ai.neargo.shop.trade.order.mapper.CreateIntentMapper;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.stereotype.Component;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * 行业单当初向库存要了什么。有需求计划的认计划；没有计划的认建单时冻结的整件数量，
 * 不记库存的商品不在里面。之后商品改成记库存，也不影响已经下的单。
 */
@Component
public class IndustryStockHolds {
    private final CreateIntentMapper intents;
    private final ObjectMapper json;

    public IndustryStockHolds(CreateIntentMapper intents, ObjectMapper json) {
        this.intents = intents;
        this.json = json;
    }

    /** 建单时冻结的整件数量 */
    public List<SkuQty> pieces(OrdIndustryOrderSource source) {
        var intent = DataScopeContext.executeWithoutScope(() -> intents.selectOne(
                Wrappers.<OrdCreateIntent>lambdaQuery()
                        .eq(OrdCreateIntent::getTenantNo, source.getTenantNo())
                        .eq(OrdCreateIntent::getPayNo, source.getOrderNo())));
        if (intent == null) throw BizException.of(ErrorCode.CONFLICT);
        return pieces(json, intent);
    }

    /** 整单都不记库存：库存服务里没有这张单，不确认、不出库、不放回，也没有回执可查 */
    public boolean nothing(OrdIndustryOrderSource source) {
        return source.getDemandPlanSnapshot() == null && pieces(source).isEmpty();
    }

    public static List<SkuQty> pieces(ObjectMapper json, OrdCreateIntent intent) {
        return json.readValue(intent.getStockNeedsJson(), new TypeReference<>() {});
    }

    public static boolean nothing(ObjectMapper json, OrdIndustryOrderSource source, OrdCreateIntent intent) {
        return source.getDemandPlanSnapshot() == null && pieces(json, intent).isEmpty();
    }
}

package ai.neargo.shop.spi.trade;

import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.Reference;
import ai.neargo.shop.spi.trade.IndustryOrderAmendmentPort.Reduction;

import java.util.List;

/** Read-only authority for persisted original return and completed kitchen disposition facts. */
public interface IndustryAmendmentSourcePort {
    record Evidence(
            Reference reference,
            String returnNo,
            String sourceHash,
            String kitchenStatus,
            String actorNo,
            List<Reduction> lines,
            String replacementCartNo) {
        public Evidence {
            lines = List.copyOf(lines);
        }
    }

    /**
     * 这份证据属于哪个来源系统；每个行业各登记一个实现。默认餐饮：在允许其他行业改单之前，实现只有餐饮。
     */
    default String sourceSystem() {
        return IndustrySourceDeclaration.FOOD.sourceSystem();
    }

    Evidence get(Reference reference, String sourceReturnNo);
}

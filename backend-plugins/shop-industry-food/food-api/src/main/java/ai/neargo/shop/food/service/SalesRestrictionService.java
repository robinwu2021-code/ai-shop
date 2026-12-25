package ai.neargo.shop.food.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.SalesRestrictionReq;
import ai.neargo.shop.food.dto.SalesRestrictionQuery;
import ai.neargo.shop.food.dto.SalesRestrictionVO;
import ai.neargo.shop.food.dto.SalesRestrictionEvaluationVO;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** Owns only restaurant restrictions, keeping original inventory authority separate. */
public interface SalesRestrictionService {
    SalesRestrictionVO manage(String entity, String store, String actor, SalesRestrictionReq req, String key);
    PageData<SalesRestrictionVO> list(String entity, String store, SalesRestrictionQuery query);
    SalesRestrictionEvaluationVO evaluate(String entity, String store, String sku, String source, String fulfillment);

    /** 一次问多个规格，按规格号取。能按批查的实现应当覆盖它，整份菜单只查一次库。 */
    default Map<String, SalesRestrictionEvaluationVO> evaluateAll(String entity, String store,
            Collection<String> skus, String source, String fulfillment) {
        var result = new HashMap<String, SalesRestrictionEvaluationVO>();
        for (String sku : skus) result.put(sku, evaluate(entity, store, sku, source, fulfillment));
        return result;
    }
}

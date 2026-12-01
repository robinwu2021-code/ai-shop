package ai.neargo.shop.product.service;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/** 货架层面的商家查询：关某条履约路前受影响的商品、各门店缺货件数。 */
public interface MerchantShelfQueryService {

    /** 在售且商家可配的四路履约里只剩这一路的商品（关路前的确认框列清单用）；storeNo 为空看主体级 */
    List<MerchantGoodsService.GoodsBrief> onlyFulfillment(String merchantNo, String storeNo, String channel);

    /** 门店号 → 可售为 0 的按店库存行数；storeNos 为空集合 = 一家都不看，为 null = 全部门店 */
    Map<String, Integer> outOfStockCountByStore(String merchantNo, Collection<String> storeNos);
}

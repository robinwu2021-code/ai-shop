package ai.neargo.shop.product.service;

import ai.neargo.shop.product.dto.GoodsVO;

/** 平台处置商品：强制下架（要重审）、压下架（可解除）、门店下线与恢复。 */
public interface OpsGoodsGovernService {

    GoodsVO forceOff(String goodsNo, String reason);

    GoodsVO platformSuspendGoods(String goodsNo, String reason);

    void platformOfflineStore(String entityNo, String storeNo);

    void platformRestoreStore(String entityNo, String storeNo);
}

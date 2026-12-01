package ai.neargo.shop.product.service;

import ai.neargo.shop.product.dto.GoodsVO;

/** 门店经营里的价与量：门店价、主体库存、门店库存（都不触发重审）。 */
public interface MerchantGoodsStoreService {

    /** price 为空 = 取消本店单独定价，回到主体价 */
    GoodsVO saveStorePrice(String merchantNo, String storeNo, String goodsNo, String skuNo, Long price, Long originPrice);

    /** 主体级库存；SKU 已按店管理时写到当前门店（写落到读的地方） */
    GoodsVO saveStock(String merchantNo, String goodsNo, String skuNo, int stock);

    GoodsVO saveStoreStock(String merchantNo, String storeNo, String goodsNo, String skuNo, int stock);
}

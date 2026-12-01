package ai.neargo.shop.product.service;

import ai.neargo.shop.product.dto.GoodsVO;

/** 商家上下架：多门店落门店行、单店落主体级；上架过闸门并固化规格。 */
public interface MerchantGoodsToggleService {

    GoodsVO toggle(String merchantNo, String goodsNo, boolean onSale);
}

package ai.neargo.shop.product.service;

import ai.neargo.shop.product.dto.GoodsVO;

/** 商家读自己的商品：详情（{@code GET /biz/goods/{goodsNo}}）与在编草稿（{@code GET /biz/goods/{goodsNo}/draft}）。 */
public interface MerchantGoodsQueryService {

    /** 不是自己的商品按不存在处理；storeNo 为当前门店（可空），决定门店价、本店库存与本店上下架 */
    GoodsVO detail(String merchantNo, String goodsNo, String storeNo);

    /** 在编或待审的修订内容；没有草稿或内容读不出时返回 null（按无草稿让商家从线上版重新编辑） */
    MerchantGoodsService.SaveCommand draft(String merchantNo, String goodsNo);
}

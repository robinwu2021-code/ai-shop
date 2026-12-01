package ai.neargo.shop.product.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.product.dto.GoodsVO;

/** 商家商品列表（{@code GET /biz/goods}）：站在当前门店看，五个页签加缺货筛。 */
public interface MerchantGoodsListService {

    /**
     * @param status ON_SALE / OFF_SALE / PENDING / REJECTED / DRAFT / OUT_OF_STOCK；空为全部
     * @param storeNo 当前门店（可空）：在售/已下架按本店判，全部页签排除本店未上架的已过审商品，只列本店的货
     */
    PageData<GoodsVO> list(String merchantNo, String categoryNo, String keyword, String status, String storeNo,
                           long page, long size);
}

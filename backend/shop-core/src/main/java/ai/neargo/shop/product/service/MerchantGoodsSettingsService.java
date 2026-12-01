package ai.neargo.shop.product.service;

import ai.neargo.shop.product.dto.GoodsVO;
import java.util.List;

/** 商家对一件商品的单项设置：付款方式、生鲜预售截单（不触发重审）。 */
public interface MerchantGoodsSettingsService {

    /** 恒含 ONLINE，按取值域固定顺序 */
    List<String> payModes(String merchantNo, String goodsNo);

    List<String> setPayModes(String merchantNo, String goodsNo, List<String> payModes);

    /** 只有生鲜有截单；不动审核状态、不下架 */
    GoodsVO savePresaleCutoff(String merchantNo, String goodsNo, Long cutoffAt, String arrivalDesc);
}

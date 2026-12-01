package ai.neargo.shop.product.service;

import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.dto.PublishPreviewVO;

/** 商家编辑商品：保存、提交审核、草稿发布预览、发布草稿、放弃草稿。 */
public interface MerchantGoodsEditService {

    /** 新建或修改；在售商品的修改存成草稿、线上不动 */
    GoodsVO save(String merchantNo, MerchantGoodsService.SaveCommand cmd);

    /** 只有草稿态会动；重复点击不报错 */
    GoodsVO submitForAudit(String merchantNo, String goodsNo);

    PublishPreviewVO publishPreview(String merchantNo, String goodsNo);

    /** confirmVersion：草稿基于的版本已过期时，确认覆盖要带上当前线上版本号 */
    GoodsVO publishDraft(String merchantNo, String goodsNo, Long confirmVersion);

    GoodsVO discardDraft(String merchantNo, String goodsNo);
}

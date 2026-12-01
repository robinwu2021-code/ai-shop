package ai.neargo.shop.product.service;

import ai.neargo.shop.product.dto.GoodsVO;

/** 平台审核商品：新品 / 修改送审，以及在售商品提交的草稿。 */
public interface OpsGoodsAuditService {

    /** 驳回必须写理由 */
    GoodsVO audit(String goodsNo, boolean approved, String reason);
}

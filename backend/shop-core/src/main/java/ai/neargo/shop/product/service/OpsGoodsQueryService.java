package ai.neargo.shop.product.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.dto.OpsGoodsListVO;
import ai.neargo.shop.product.dto.PublishPreviewVO;

/** 运营端读商品（走运营的数据域，不豁免）：审核队列、列表、详情、待审草稿预览。 */
public interface OpsGoodsQueryService {

    /** 待审：新品 / 修改送审（AUDITING），以及在售商品提交了草稿的 */
    PageData<GoodsVO> auditQueue(long page, long size);

    /** storeNo 给了就按那家店所属主体筛，并带本店在售与本店库存 */
    PageData<OpsGoodsListVO> listForOps(String merchantNo, String categoryNo, String keyword, String status,
                                        String storeNo, long page, long size);

    GoodsVO detailForOps(String goodsNo);

    /** 没有待审草稿返回 null */
    PublishPreviewVO draftPreviewForOps(String goodsNo);
}

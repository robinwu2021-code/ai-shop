package ai.neargo.shop.promotion.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.promotion.dto.OpsPromotionVOs.OpsCouponIssueVO;

/** 运营端看发券记录：平台发给单个人的、商家按人群批量发的都在。领券中心自领和活动奖励不记批次，不在内。 */
public interface OpsCouponIssueService {

    /** 新的在前。带着数据域查：只看某些商家的运营，在这里也只看到那几家 */
    PageData<OpsCouponIssueVO> list(String entityNo, String couponNo, long page, long size);
}

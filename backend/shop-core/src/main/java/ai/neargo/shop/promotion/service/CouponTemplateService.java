package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.dto.CouponVOs.CouponSaveCmd;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponVO;
import java.util.List;

/** 券模板：建、改、停、看（会员营销库 {@code ent_template}）。发放与使用不在这里。 */
public interface CouponTemplateService {

    List<CouponVO> list(String entityNo, boolean includeEnded);

    CouponVO detail(String entityNo, String couponNo);

    /** 建券，或给已有的券发布新一版。已发出的券不受影响。 */
    CouponVO save(String entityNo, CouponSaveCmd cmd, String operatorNo);

    /** @param status ACTIVE 恢复发放 / PAUSED 暂停发放 / ENDED 结束（不可恢复） */
    CouponVO setStatus(String entityNo, String couponNo, String status);
}

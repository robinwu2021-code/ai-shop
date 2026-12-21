package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.dto.CouponVOs.CouponSaveCmd;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponVO;
import java.util.List;
import java.util.Optional;

/**
 * 券模板：建、改、停、看（会员营销库 {@code ent_template}）。发放与使用不在这里。
 *
 * <p>{@code entityNo} 是出券的主体：商家号，或平台券的 {@code PmtActivity.PLATFORM_ENTITY}。出资方随主体走。
 */
public interface CouponTemplateService {

    /** 「店铺券」活动的券号前缀，后面接活动号。`@` 保证不与生成的券号撞上 */
    String CAMPAIGN_PREFIX = "CU@";

    List<CouponVO> list(String entityNo, boolean includeEnded);

    CouponVO detail(String entityNo, String couponNo);

    /** 建券，或给已有的券发布新一版。已发出的券不受影响。 */
    CouponVO save(String entityNo, CouponSaveCmd cmd, String operatorNo);

    /** @param status ACTIVE 恢复发放 / PAUSED 暂停发放 / ENDED 结束（不可恢复） */
    CouponVO setStatus(String entityNo, String couponNo, String status);

    /** 商家自己建的券，含已结束的，新的在前；带着当前的数据域查。{@code entityNo} 为空取所有看得到的商家 */
    List<OwnedCoupon> ofMerchants(String entityNo);

    record OwnedCoupon(String entityNo, CouponVO coupon) {
    }

    /** 一张券的当前内容，不限主体 */
    Optional<CouponVO> find(String couponNo);

    /** 只改预算，0 为不限；不能低于已发出的敞口 */
    CouponVO setBudget(String entityNo, String couponNo, long budgetMinor);

    /** 归档只是从列表里收起来，不影响发放状态 */
    void setArchived(String entityNo, String couponNo, boolean archived);

    /**
     * 「店铺券」活动对应的那张券：没有就按 {@code cmd.couponNo()} 建，有就改成活动现在的内容。已结束的券不再动。
     *
     * @param running 活动在进行中才发放
     */
    void syncCampaign(String entityNo, CouponSaveCmd cmd, boolean running);
}

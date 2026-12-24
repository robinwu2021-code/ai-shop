package ai.neargo.shop.promotion.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponUsageVO;

/** 一家商家的核销记录：券用出去的每一笔。只读。 */
public interface CouponUsageService {

    /**
     * 新的在前。退回的那笔仍在列表里，带退回时刻 —— 拿掉它，商家对不上当天核过几张。
     * 平台券记在平台名下，不出现在商家这里。
     *
     * @param couponNo 只看这一张券；空 = 全部
     * @param storeNo  只看这家店核的；空 = 全部。下单抵扣的没有门店，按店看时不出现
     * @param from     起（含，毫秒）；空 = 不限
     * @param to       止（不含，毫秒）；空 = 不限
     */
    PageData<CouponUsageVO> list(String entityNo, String couponNo, String storeNo, Long from, Long to,
                                 long page, long size);
}
